import test from "node:test";
import assert from "node:assert/strict";
import { COUNTDOWN } from "../src/reduce.js";
import { world } from "../test-support/world.js";

// Replays of the seventh pass, the first with three TVs (twotv/report7.md). Every start was
// together, but one TV's trouble stopped the film for the other two. Here it never does.
const rows = ws => Object.fromEntries(ws.last("PEOPLE").members.map(m => [m[0], m.slice(2)]));
async function three(t) {
  const w = world(t), h = await w.host();
  const tvs = [h.ws];
  for (const name of ["Nova", "Vega"]) {
    const ws = await w.attach(await w.join(h.code), { name });
    await ws.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "fileReady", rtt: 40 });
    await ws.sendFrame("READY", { id: 2, g: 1, rev: 1, value: true });
    tvs.push(ws);
  }
  const id = [1, 2, 2];
  await h.ws.sendFrame("START", { id: 1, g: 1, rev: 1, term: 1, seq: h.ws.last("PEOPLE").seq, exclude: [] });
  // tv is 1, 2 or 3 as in the report. Returns the error reason, if the room refused.
  const send = async (tv, type, fields = {}) => {
    const ws = tvs[tv - 1], before = ws.frames.length;
    await ws.sendFrame(type, { id: ++id[tv - 1], g: 1, rev: ws.last("STATE").rev, ...fields });
    return ws.frames.slice(before).find(f => f.type === "ERROR")?.reason ?? "ok";
  };
  const status = (tv, phase) => send(tv, "STATUS", { phase, rtt: 40 });
  // Time passes with every connected TV's 15 s heartbeat, or the room would call them lost.
  let beat = 0;
  const pass = async ms => {
    for (let step; ms > 0; ms -= step) {
      w.tick(step = Math.min(ms, 15000 - beat));
      if ((beat = (beat + step) % 15000) === 0)
        for (const ws of tvs) if (!ws.closed) await ws.sendFrame("PING", { a: Date.now(), rev: 1 });
    }
  };
  await pass(COUNTDOWN);
  for (const tv of [1, 2, 3]) await status(tv, "watching");
  await pass(600000); // ten minutes in
  return { w, h, tvs, id, send, status, pass, state: () => tvs[0].last("STATE") };
}

// 21:24:22 and 21:27:18. The joiner's first landing took 3.9 s against a 1.0 s allowance, it
// reopened its copy and the other two stood still for 14.5 s and 13.0 s.
test("late join: the two TVs watching are never stopped for the third", async t => {
  const { w, h, tvs, id, send, status, pass, state } = await three(t);
  await tvs[1].sendFrame("LEAVE", { id: 9 });
  const running = state();
  assert.equal(running.mode, "running");
  await pass(60000);
  tvs[1] = await w.attach(await w.join(h.code), { name: "Nova" });
  id[1] = 0;
  assert.equal(await status(2, "fileReady"), "ok");
  assert.equal(await send(2, "READY", { value: true }), "ok");
  assert.deepEqual(rows(tvs[0])[4], ["catching", true, true]);
  // A staging 8 TV reported a recheck here, which froze the room. It still may. Nobody stops.
  await pass(3909);
  assert.equal(await status(2, "checking"), "ok");
  await pass(13253);
  assert.equal(await status(2, "fileReady"), "ok");
  assert.equal(await status(2, "watching"), "ok");
  assert.deepEqual(rows(tvs[2])[4], ["watching", true, true]);
  for (const ws of tvs) assert.deepEqual(ws.last("STATE"), running);
});

// 21:12:10. TV3 was on its Source Unavailable card. Retry paused the other two for 14.5 s.
test("Retry on one TV's card leaves the film running for the others", async t => {
  const { tvs, status, pass, state } = await three(t);
  const running = state();
  assert.equal(await status(3, "loading"), "ok");
  assert.deepEqual(rows(tvs[0])[3], ["loading", false, true]);
  await pass(101000);
  assert.equal(await status(3, "checking"), "ok");
  await pass(10585);
  assert.equal(await status(3, "fileReady"), "ok");
  assert.deepEqual(rows(tvs[0])[3], ["catching", true, true]);
  assert.deepEqual(state(), running);
});

// 21:01:19, 21:10:34 and 21:11:07. A file error reopened the copy (9.3, 11.1 and 6.1 s) and
// the room waited 12.4, 12.1 and 7.7 s. This TV now stays out of every wait until it is back.
test("automatic reopen: the room plays on, and a host jump meanwhile does not wait for it", async t => {
  const { tvs, send, status, pass, state } = await three(t);
  const running = state();
  assert.equal(await status(3, "loading"), "ok");
  assert.deepEqual(state(), running);
  await pass(2000);
  assert.equal(await send(1, "SEEK", { term: 1, media: 300000 }), "ok");
  assert.equal(state().mode, "hold");
  assert.equal(await status(1, "buffered"), "ok");
  await pass(200);
  assert.equal(await status(2, "buffered"), "ok");
  assert.equal(state().mode, "running", "started with the two that landed");
  assert.equal(state().at, Date.now() + 500);
  const jumped = state();
  await pass(7300);
  assert.equal(await status(3, "fileReady"), "ok");
  assert.equal(await status(3, "watching"), "ok");
  assert.deepEqual(rows(tvs[0])[3], ["watching", true, true]);
  assert.deepEqual(state(), jumped);
});

// 21:20:41. TV2 ran dry and asked for the buffering wait, TV3 failed 70 ms later, the room
// restarted with the host alone after 9.6 s and TV2 sat on Catching Up for 47 s. TV2 now stays
// in the wait it asked for, and reopens its copy when that runs out with its decoder still empty.
test("the split: the wait runs its ten seconds, then both TVs reopen and come back on their own", async t => {
  const { tvs, status, pass, state } = await three(t);
  assert.equal(await status(2, "buffering"), "ok");
  const wait = state();
  assert.deepEqual([wait.mode, wait.cause, wait.actor, wait.until], ["hold", "buffer", 2, Date.now() + 10000]);
  await pass(45);
  assert.equal(await status(1, "buffered"), "ok");
  await pass(25);
  assert.equal(await status(3, "loading"), "ok");
  assert.equal(state().mode, "hold", "still waiting for the TV that stalled");
  // The host is ready, so the room goes on one start lead before the ten seconds are up.
  await pass(9430);
  await tvs[0].object.instance.alarm();
  const resumed = state();
  assert.deepEqual([resumed.mode, resumed.cause, resumed.at, resumed.media],
    ["running", "continue", Date.now() + 500, wait.media]);
  await pass(500);
  assert.equal(await status(2, "loading"), "ok");
  assert.deepEqual(state(), resumed);
  await pass(12000);
  assert.equal(await status(2, "fileReady"), "ok");
  assert.equal(await status(3, "fileReady"), "ok");
  assert.deepEqual(rows(tvs[0]), { 1: ["watching", true, true], 2: ["catching", true, true], 3: ["catching", true, true] });
  assert.equal(await status(2, "watching"), "ok");
  assert.equal(await status(3, "watching"), "ok");
  assert.deepEqual(state(), resumed, "nobody was stopped again");
});

// 21:25:12. The redeploy dropped all three links. That is the one return that still freezes.
test("redeploy: the first TV back holds the place and all three restart together", async t => {
  const { w, h, tvs, status, state } = await three(t);
  const before = state();
  for (const ws of tvs) ws.close();
  tvs[0].object.restart();
  w.tick(2000);
  for (const tv of [3, 1, 2]) {
    tvs[tv - 1] = await w.attach(await w.resume(h, tvs[tv - 1]));
    w.tick(100);
  }
  const hold = state();
  assert.deepEqual([hold.mode, hold.cause, hold.media], ["hold", "continue", before.media + Date.now() - 300 - before.at]);
  for (const tv of [1, 2, 3]) assert.equal(await status(tv, "fileReady"), "ok");
  for (const tv of [1, 2, 3]) assert.equal(await status(tv, "buffered"), "ok");
  assert.equal(state().mode, "running");
  assert.equal(state().at, Date.now() + 500);
  assert.equal(state().media, hold.media);
});
