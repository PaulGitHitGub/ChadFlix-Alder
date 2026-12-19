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
  assert.equal((await w.resume(h, tvs[0])).reason, "full", "told before it opens a socket, and its proof is not spent");
  await seventh.sendFrame("LEAVE", { id: 1 });
  const back = await w.attach(await w.resume(h, tvs[0]));
  assert.equal(back.last("WELCOME").member, 2);
  assert.deepEqual(rows(h.ws).map(m => m[0]), [1, 2, 3, 4, 5, 6], "in join order");
});

// What the host did to the film while the guest was away is simply where the guest comes back to.
test("a guest back after the host has seeked, paused and played lands where the film is now, and stops nobody", async t => {
  const { w, h, guest } = await screening(t);
  await wait(w, COUNTDOWN + 20000, h.ws, guest);
  await guest.lose();
  await wait(w, 30000, h.ws);
  let id = 1;
  const host = (type, fields) => h.ws.sendFrame(type, { id: ++id, g: 1, rev: h.ws.last("STATE").rev, ...fields });
  await host("SEEK", { term: 1, media: 900000 });
  await host("STATUS", { phase: "buffered", rtt: 40 });
  assert.deepEqual([h.ws.last("STATE").mode, h.ws.last("STATE").media], ["running", 900000], "alone, the host's seek waits for nobody");
  w.tick(10000);
  await host("PAUSE", {});
  const paused = h.ws.last("STATE");
  assert.deepEqual([paused.mode, paused.media >= 909000], ["paused", true]);
  w.tick(10000);
  await h.ws.sendFrame("PING", { a: Date.now(), rev: 1 });
  let back = await w.attach(await w.resume(h, guest));
  assert.deepEqual(back.last("STATE"), paused, "back under the pause");
  assert.deepEqual(h.ws.last("STATE"), paused);
  await back.lose();
  await wait(w, 30000, h.ws);
  await host("PLAY", {});
  await host("STATUS", { phase: "buffered", rtt: 40 });
  const playing = h.ws.last("STATE");
  assert.deepEqual([playing.mode, playing.media], ["running", paused.media]);
  await wait(w, 15000, h.ws);
  back = await w.attach(await w.resume(h, back));
  assert.deepEqual(back.last("STATE"), playing, "the film as it runs now, not as the guest left it");
  await back.sendFrame("STATUS", { id: 3, g: 1, rev: playing.rev, phase: "checking", rtt: 40 });
  await back.sendFrame("STATUS", { id: 4, g: 1, rev: playing.rev, phase: "fileReady", rtt: 40 });
  assert.deepEqual(rows(h.ws)[1], [2, "Jo", "catching", true, true]);
  assert.deepEqual(h.ws.last("STATE"), playing, "nobody waited");
});

// A guest back in the middle of a landing (a seek, Play, or the landing after a wait) is in that landing, as a
// guest back inside the grace always was: the others wait for it to that landing's own 15 s and no longer.
test("a guest back in the middle of a seek lands with it, inside that seek's own 15 seconds", async t => {
  for (const ready of [true, false]) {
    const { w, h, guest } = await screening(t);
    await wait(w, COUNTDOWN + 20000, h.ws, guest);
    await guest.lose();
    await wait(w, 45000, h.ws);
    let id = 1;
    const state = () => h.ws.last("STATE");
    const host = (type, fields) => h.ws.sendFrame(type, { id: ++id, g: 1, rev: state().rev, ...fields });
    await host("SEEK", { term: 1, media: 900000 });
    const seek = state();
    assert.deepEqual([seek.mode, seek.cause, seek.until], ["hold", "seek", Date.now() + 15000]);
    w.tick(1000);
    const back = await w.attach(await w.resume(h, guest));
    assert.deepEqual(back.last("STATE"), seek);
    await host("STATUS", { phase: "buffered", rtt: 40 });
    assert.deepEqual(state(), seek, "the guest owes this landing too");
    if (ready) {
      w.tick(1000);
      await back.sendFrame("STATUS", { id: 3, g: 1, rev: seek.rev, phase: "checking", rtt: 40 });
      await back.sendFrame("STATUS", { id: 4, g: 1, rev: seek.rev, phase: "fileReady", rtt: 40 });
      w.tick(1000);
      await back.sendFrame("STATUS", { id: 5, g: 1, rev: seek.rev, phase: "buffered", rtt: 40 });
      // The host's answer is two seconds old: both are asked once more, to the same deadline.
      assert.deepEqual([state().mode, state().rev, state().until], ["hold", seek.rev + 1, seek.until]);
      await host("STATUS", { phase: "buffered", rtt: 40 });
      await back.sendFrame("STATUS", { id: 6, g: 1, rev: state().rev, phase: "buffered", rtt: 40 });
      assert.deepEqual([state().mode, state().media, state().at], ["running", 900000, Date.now() + 500], "3 s after the seek");
      assert.deepEqual(back.last("STATE"), state());
    } else {
      w.tick(13900);
      await h.ws.object.instance.alarm();
      assert.deepEqual(state(), seek);
      w.tick(100);
      await h.ws.object.instance.alarm();
      assert.deepEqual([state().mode, state().media, state().at], ["running", 900000, seek.until + 500],
        "a guest that is not ready in time is not waited for past the seek's own deadline");
    }
  }
});

test("a guest back in the middle of a buffering wait is not waited for", async t => {
  const { w, h, guest } = await screening(t);
  await wait(w, COUNTDOWN + 20000, h.ws, guest);
  await h.ws.sendFrame("STATUS", { id: 2, g: 1, rev: h.ws.last("STATE").rev, phase: "watching", rtt: 40 });
  await guest.lose();
  await wait(w, 45000, h.ws);
  await h.ws.sendFrame("STATUS", { id: 3, g: 1, rev: h.ws.last("STATE").rev, phase: "buffering", rtt: 40 });
  const stalled = h.ws.last("STATE");
  assert.deepEqual([stalled.mode, stalled.cause], ["hold", "buffer"]);
  w.tick(2000);
  const back = await w.attach(await w.resume(h, guest));
  await back.sendFrame("STATUS", { id: 3, g: 1, rev: stalled.rev, phase: "checking", rtt: 40 });
  assert.deepEqual(h.ws.last("STATE"), stalled);
  w.tick(1000);
  await h.ws.sendFrame("STATUS", { id: 4, g: 1, rev: stalled.rev, phase: "buffered", rtt: 40 });
  assert.deepEqual([h.ws.last("STATE").mode, h.ws.last("STATE").at], ["running", Date.now() + 500],
    "the host's bytes are back: the film goes on with the guest still checking its copy");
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
