import test from "node:test";
import assert from "node:assert/strict";
import { world } from "../test-support/world.js";

test("loss reserves the seat and one deadline, restoration at 29,999 ms fences the old term", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Jo" });
  const deadline = Date.now() + 30000;
  await h.ws.lose();
  assert.deepEqual(guest.last("HOST"), { v: 1, type: "HOST", term: 1, member: 0, previous: 1, until: deadline });
  assert.equal(guest.last("PEOPLE").members[0][2], "reconnecting");
  await guest.sendFrame("END", { id: 1, g: 1, term: 1 });
  assert.equal(guest.last("ERROR").reason, "forbidden");
  w.tick(29999);
  await h.ws.object.instance.webSocketClose(h.ws);
  assert.equal(guest.last("HOST").until, deadline);
  const back = await w.attach(await w.resume(h, h.ws));
  assert.equal(back.last("HOST").member, 1);
  assert.equal(guest.last("HOST").term, 2);
  assert.equal(guest.last("HOST").until, 0);
  w.tick(1);
  await back.object.instance.alarm();
  await back.sendFrame("END", { id: 1, g: 1, term: 1 });
  assert.equal(back.last("ERROR").reason, "stale");
  await back.sendFrame("END", { id: 2, g: 1, term: 2 });
  assert.equal(guest.last("CLOSED").reason, "ended");
});

test("leave frees capacity and revokes outstanding resume immediately, even if the former host rejoins", async t => {
  const w = world(t), h = await w.host(), guests = [];
  for (let i = 0; i < 5; i++) guests.push(await w.attach(await w.join(h.code), { name: "Sam" }));
  const grant = await w.resume(h, h.ws);
  await h.ws.sendFrame("LEAVE", { id: 1 });
  assert.equal(h.ws.last("CLOSED").reason, "left");
  assert.equal((await w.attach(grant)).last("ERROR").reason, "expired");
  assert.equal((await w.resume(h, h.ws)).reason, "expired");
  const former = await w.attach(await w.join(h.code), { name: "Alex" });
  assert.equal(former.last("WELCOME").member, 7);
  assert.equal(former.last("HOST").member, 0);
  assert.equal((await w.join(h.code)).reason, "full");
  w.tick(30000);
  await former.sendFrame("END", { id: 1, g: 1, term: 2 });
  assert.equal(former.last("ERROR").reason, "forbidden");
  assert.equal(former.last("HOST").member, 2);
  assert.equal(former.last("HOST").previous, 1);
  assert.equal(former.last("PEOPLE").members.length, 6);
});

test("eviction, guest reconnect order and pending host grant cannot change the winner at 30 s", async t => {
  const w = world(t), h = await w.host();
  const first = await w.attach(await w.join(h.code), { name: "Sam" });
  const other = await w.attach(await w.join(h.code), { name: "Jo" });
  await h.ws.lose();
  await first.lose();
  w.tick(29000);
  const back = await w.attach(await w.resume(h, first));
  const grant = await w.resume(h, h.ws);
  const pending = await w.socket(h.route);
  h.ws.object.restart();
  w.tick(1000);
  await pending.sendFrame("ATTACH", { proof: grant.proof });
  assert.equal(pending.last("ERROR").reason, "expired");
  assert.deepEqual(other.last("HOST"), { v: 1, type: "HOST", term: 2, member: 2, previous: 1, until: 0 });
  assert.deepEqual(other.last("PEOPLE").members.map(m => m[0]), [2, 3]);
  assert.equal(other.last("STATE").actor, 1);
  await back.sendFrame("INVITE", { action: "new", id: 1, term: 1 });
  assert.equal(back.last("ERROR").reason, "stale");
  assert.equal((await w.join(h.code)).type, "OPEN");
  await back.sendFrame("END", { id: 2, g: 1, term: 2 });
  assert.equal(other.last("CLOSED").reason, "ended");
});

test("an older guest still disconnected at election keeps their seat without displacing the winner", async t => {
  const w = world(t), h = await w.host();
  const first = await w.attach(await w.join(h.code), { name: "Sam" });
  const other = await w.attach(await w.join(h.code), { name: "Jo" });
  await h.ws.lose();
  w.tick(15000);
  await first.lose();
  w.tick(15000);
  await other.object.instance.alarm();
  assert.equal(other.last("HOST").member, 3);
  const back = await w.attach(await w.resume(h, first));
  assert.equal(back.last("HOST").member, 3);
  assert.equal(back.last("WELCOME").member, 2);
  await other.lose();
  await back.lose();
  assert.equal((await w.join(h.code)).reason, "expired");
});
