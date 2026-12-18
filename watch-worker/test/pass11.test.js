import test from "node:test";
import assert from "node:assert/strict";
import { COUNTDOWN, reduce, scheduleStart } from "../src/reduce.js";
import { screening, world } from "../test-support/world.js";

// The eleventh two-TV pass: a guest 60 s without Wi-Fi ended on "Couldn't Reconnect" and had to
// join again by code, because its seat went with the 30 s grace. TV 1 is the host.
const rows = ws => ws.last("PEOPLE").members;
// [ms] go by, with the heartbeat of each TV still on its link every 15 s.
async function wait(w, ms, ...tvs) {
  for (let left = ms; left > 0; left -= 15000) {
    w.tick(Math.min(left, 15000));
    if (left >= 15000) for (const tv of tvs) await tv.sendFrame("PING", { a: Date.now(), rev: 1 });
  }
}

test("a guest 60 s without Wi-Fi resumes its own seat, and the film never stopped for it", async t => {
  const { w, h, guest } = await screening(t);
  await wait(w, COUNTDOWN + 20000, h.ws, guest);
  const playing = h.ws.last("STATE");
  await guest.lose();
  assert.deepEqual(rows(h.ws)[1], [2, "Jo", "reconnecting", false, true]);
  await wait(w, 30000, h.ws);
  assert.deepEqual(rows(h.ws).map(m => m[0]), [1], "its place is free after the grace");
  await wait(w, 30000, h.ws);
  const back = await w.attach(await w.resume(h, guest));
  assert.equal(back.last("WELCOME").member, 2);
  assert.equal(back.last("WELCOME").nextId, 3, "its command numbers go on");
  assert.deepEqual(rows(back), [[1, "Alex", "fileReady", true, true], [2, "Jo", "joined", false, true]]);
  assert.deepEqual(rows(h.ws), rows(back));
  assert.deepEqual(h.ws.last("STATE"), playing, "nobody waited: the host's film ran on");
  assert.deepEqual(back.last("STATE"), playing);
  // Back in the film as after a short drop: its copy checked again, then catching up on its own.
  await back.sendFrame("STATUS", { id: 3, g: 1, rev: playing.rev, phase: "checking", rtt: 40 });
  await back.sendFrame("STATUS", { id: 4, g: 1, rev: playing.rev, phase: "fileReady", rtt: 40 });
  assert.deepEqual(rows(h.ws)[1], [2, "Jo", "catching", true, true]);
  assert.deepEqual(h.ws.last("STATE"), playing);
  // The old proof is spent, the new one is good the same way.
  assert.equal((await w.resume(h, guest)).reason, "expired");
  await back.lose();
  await wait(w, 45000, h.ws);
  assert.equal((await w.attach(await w.resume(h, back))).last("WELCOME").member, 2);
});

test("a resume on its way in when the grace runs out still lands", async t => {
  const { w, h, guest } = await screening(t);
  await wait(w, COUNTDOWN + 20000, h.ws, guest);
  await guest.lose();
  await wait(w, 15000, h.ws);
  w.tick(14900);
  const grant = await w.resume(h, guest);
  const pending = await w.socket(grant);
  w.tick(200);
  await h.ws.sendFrame("PING", { a: Date.now(), rev: 1 });
  assert.deepEqual(rows(h.ws).map(m => m[0]), [1]);
  await pending.sendFrame("ATTACH", { proof: grant.proof });
  assert.equal(pending.last("WELCOME").member, 2);
  assert.deepEqual(rows(h.ws).map(m => m[0]), [1, 2]);
});

test("the seat is only gone with the room, a goodbye or a removal", async t => {
  // The room ended while the TV was away.
  let { w, h, guest } = await screening(t);
  await guest.lose();
  await wait(w, 60000, h.ws);
  await h.ws.sendFrame("END", { id: 2, g: 1, term: 1 });
  assert.equal((await w.resume(h, guest)).reason, "expired");
  // The last TV in it went too: nobody is left to keep it open.
  ({ w, h, guest } = await screening(t));
  await guest.lose();
  await wait(w, 30000, h.ws);
  await h.ws.lose();
  w.tick(30000);
  assert.equal((await w.resume(h, guest)).reason, "expired");
  // It left by its own Exit.
  ({ w, h, guest } = await screening(t));
  await guest.sendFrame("LEAVE", { id: 3 });
  await wait(w, 60000, h.ws);
  assert.equal((await w.resume(h, guest)).reason, "expired");
  // The host removed it during its grace.
  ({ w, h, guest } = await screening(t));
  await guest.lose();
  await wait(w, 15000, h.ws);
  await h.ws.sendFrame("REMOVE", { id: 2, term: 1, member: 2 });
  assert.deepEqual(rows(h.ws).map(m => m[0]), [1]);
  await wait(w, 45000, h.ws);
  assert.equal((await w.resume(h, guest)).reason, "expired");
});

test("a full room has no place for a returning seat until one is free", async t => {
  const w = world(t), h = await w.host();
  const tvs = [];
  for (const name of ["B", "C", "D", "E", "F"]) tvs.push(await w.attach(await w.join(h.code), { name }));
  await tvs[0].lose();
  await wait(w, 30000, h.ws, ...tvs.slice(1));
  assert.deepEqual(rows(h.ws).map(m => m[0]), [1, 3, 4, 5, 6]);
  const seventh = await w.attach(await w.join(h.code), { name: "G" });
  assert.equal(seventh.last("WELCOME").member, 7);
  const refused = await w.attach(await w.resume(h, tvs[0]));
  assert.equal(refused.last("ERROR").reason, "full");
  assert.equal(refused.last("WELCOME"), undefined);
  await seventh.sendFrame("LEAVE", { id: 1 });
  const back = await w.attach(await w.resume(h, tvs[0]));
  assert.equal(back.last("WELCOME").member, 2);
  assert.deepEqual(rows(h.ws).map(m => m[0]), [1, 2, 3, 4, 5, 6], "in join order");
});

test("a film that ended or started again while a TV was away has it outside", async t => {
  // Ended: the returning TV is on Movie Finished with the others, in no film.
  let { w, h, guest } = await screening(t, 120000);
  await wait(w, COUNTDOWN + 20000, h.ws, guest);
  await guest.lose();
  await wait(w, 120000, h.ws);
  assert.equal(h.ws.last("STATE").mode, "finished");
  let back = await w.attach(await w.resume(h, guest));
  assert.deepEqual(rows(back)[1], [2, "Jo", "joined", false, false]);
  // Cancelled and started again without it: it arrives outside the new start and stops nobody.
  ({ w, h, guest } = await screening(t));
  w.tick(2000);
  await guest.lose();
  assert.equal(h.ws.last("STATE").mode, "lobby", "a TV in the start that drops cancels it");
  await wait(w, 30000, h.ws);
  const third = await w.attach(await w.join(h.code), { name: "Sam" });
  await third.sendFrame("STATUS", { id: 1, g: 1, rev: h.ws.last("STATE").rev, phase: "fileReady", rtt: 40 });
  await third.sendFrame("READY", { id: 2, g: 1, rev: h.ws.last("STATE").rev, value: true });
  await h.ws.sendFrame("START", { id: 2, g: 1, rev: h.ws.last("STATE").rev, term: 1, seq: h.ws.last("PEOPLE").seq, exclude: [] });
  const started = h.ws.last("STATE");
  assert.equal(started.cause, "start");
  w.tick(5000);
  back = await w.attach(await w.resume(h, guest));
  assert.deepEqual(rows(back)[1], [2, "Jo", "joined", false, false]);
  assert.deepEqual(h.ws.last("STATE"), started);
});

// Row 19: the host, alone, with its bytes stopped for 20 s. Its TV reopened 10.05 s into the
// wait, 50 ms before this second wait reached it. The TV now gives the room's word two seconds.
test("a lone TV's buffering wait that runs out is followed at once by a wait for its landing", () => {
  const T0 = 10000000;
  const roster = { host: 1, term: 1, members: [{ member: 1, active: true, rtt: 50 }] };
  let t = scheduleStart({ state: { mode: "lobby", g: 1, rev: 1 }, duration: 7200000 }, T0 - 600000 - COUNTDOWN, 1);
  const at = (ms, fields) => {
    t = reduce(t, roster, T0 + ms, 1, fields && { type: "STATUS", g: 1, rev: t.state.rev, ...fields }).timeline;
    return t.state;
  };
  const stalled = at(0, { id: 1, phase: "buffering" });
  assert.deepEqual([stalled.mode, stalled.cause, stalled.until - T0], ["hold", "buffer", 10000]);
  assert.equal(at(9999), stalled);
  const landing = at(10000); // the room's own alarm, with nobody ready
  assert.deepEqual([landing.mode, landing.cause, landing.rev, landing.media, landing.until - T0],
    ["hold", "continue", stalled.rev + 1, stalled.media, 25000]);
  const playing = at(21500, { id: 2, phase: "buffered" }); // the bytes are back
  assert.deepEqual([playing.mode, playing.media, playing.at - T0], ["running", stalled.media, 22000]);
  assert.deepEqual(t.waits[1], [], "alone, no wait is counted");
});
