import test from "node:test";
import assert from "node:assert/strict";
import { COUNTDOWN } from "../src/reduce.js";
import { screening } from "../test-support/world.js";

// The twelfth two-TV pass: a guest with its Wi-Fi off stayed on the host's list for about 65 s. A link that only
// goes silent is noticed after two missed heartbeats (35 s), and the 30 s of a lost link were counted from there.
// It is now shown reconnecting for 10 s from there, and then its place is free.
const rows = ws => ws.last("PEOPLE").members;
const beat = ws => ws.sendFrame("PING", { a: Date.now(), rev: 1 });

test("a guest whose link goes silent shows reconnecting at 35 s, is off the list at 45 s, and keeps its seat", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 15000);
  await beat(h.ws);
  await beat(guest); // its last
  const playing = h.ws.last("STATE");
  for (const s of [15, 30]) {
    w.tick(15000);
    await beat(h.ws);
    assert.deepEqual(rows(h.ws)[1], [2, "Jo", "fileReady", true, true], s + " s: one late heartbeat is not a lost link");
  }
  w.tick(4900);
  await beat(h.ws);
  assert.equal(rows(h.ws).length, 2);
  assert.equal(rows(h.ws)[1][2], "fileReady", "34.9 s");
  w.tick(100);
  await h.ws.object.instance.alarm(); // the room's own alarm, with no frame from anyone
  assert.deepEqual(rows(h.ws)[1], [2, "Jo", "reconnecting", false, true], "35 s after its last heartbeat");
  assert.ok(guest.closed);
  w.tick(9900);
  await beat(h.ws);
  assert.equal(rows(h.ws).length, 2, "44.9 s");
  w.tick(100);
  await h.ws.object.instance.alarm();
  assert.deepEqual(rows(h.ws).map(m => m[0]), [1], "45 s after its last heartbeat, not 65");
  assert.deepEqual(h.ws.last("STATE"), playing, "the host's film ran on");
  // Its seat is kept as for any guest past its 30 s: back by itself when its network is.
  for (let i = 0; i < 2; i++) { w.tick(20000); await beat(h.ws); }
  const back = await w.attach(await w.resume(h, guest));
  assert.equal(back.last("WELCOME").member, 2);
  assert.deepEqual(rows(h.ws)[1], [2, "Jo", "joined", false, true]);
});

test("a silent guest back inside those 10 s is in its held place", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 15000);
  await beat(h.ws);
  await beat(guest);
  for (let i = 0; i < 2; i++) { w.tick(15000); await beat(h.ws); }
  w.tick(5000);
  await beat(h.ws);
  assert.equal(rows(h.ws)[1][2], "reconnecting");
  w.tick(9900);
  const back = await w.attach(await w.resume(h, guest));
  assert.equal(back.last("WELCOME").member, 2);
  w.tick(100);
  await beat(h.ws);
  assert.deepEqual(rows(h.ws).map(m => m[0]), [1, 2]);
});

test("a link that closes, and a silent host, keep their 30 s from when the room knows", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 15000);
  await beat(h.ws);
  await beat(guest);
  // Closed under the guest 14 s after its heartbeat: 30 s from the close.
  w.tick(14000);
  await guest.lose();
  assert.deepEqual(rows(h.ws)[1], [2, "Jo", "reconnecting", false, true]);
  w.tick(1000);
  await beat(h.ws);
  w.tick(15000);
  await beat(h.ws);
  w.tick(13900);
  await h.ws.object.instance.alarm();
  assert.equal(rows(h.ws).length, 2, "29.9 s after the close");
  const back = await w.attach(await w.resume(h, guest));
  assert.equal(back.last("WELCOME").member, 2);
  // The host silent: the guest is shown the handover's 30 s from the moment the room notices.
  await beat(h.ws); // its last
  for (let i = 0; i < 2; i++) { w.tick(15000); await beat(back); }
  w.tick(5000);
  await beat(back);
  assert.equal(rows(back)[0][2], "reconnecting");
  assert.deepEqual([back.last("HOST").previous, back.last("HOST").until], [1, Date.now() + 30000]);
  for (let i = 0; i < 2; i++) { w.tick(15000); await beat(back); }
  assert.deepEqual([back.last("HOST").member, back.last("HOST").term], [2, 2]);
});
