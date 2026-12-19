import test from "node:test";
import assert from "node:assert/strict";
import { COUNTDOWN, position, reduce, scheduleStart } from "../src/reduce.js";
import { world } from "../test-support/world.js";

// Replays of the tenth two-TV pass (forced buffers and drops). Times are ms after the stalled
// TV's report reached the room. TV 1 is the host.
const T0 = 10000000, WAY = 30, LEAD = 500;
function room(media, members = [1, 2]) {
  const roster = { host: 1, term: 1, members: members.map(member => ({ member, active: true, rtt: 50 })) };
  let timeline = scheduleStart({ state: { mode: "lobby", g: 1, rev: 1 }, duration: 7200000 }, T0 - media - COUNTDOWN, 1);
  const id = {}, seen = [];
  return {
    roster,
    get s() { return timeline.state; },
    get waits() { return timeline.waits; },
    at(ms, actor, type, fields = {}) {
      const command = type && { type, id: id[actor] = (id[actor] ?? 0) + 1, g: 1, rev: timeline.state.rev, term: 1, ...fields };
      const before = timeline.state;
      const out = reduce(timeline, roster, T0 + ms, actor, command);
      timeline = out.timeline;
      if (timeline.state !== before) seen.push(timeline.state.mode + "/" + timeline.state.cause);
      return out.error ?? "ok";
    },
    stall(ms, actor) { return this.at(ms, actor, "STATUS", { phase: "buffering" }); },
    ready(ms, actor) { return this.at(ms, actor, "STATUS", { phase: "buffered" }); },
    position(ms) { return position(timeline, T0 + ms); },
    get start() { return this.s.mode === "running" ? this.s.at - T0 : null; },
    seen,
  };
}

// Stall 2, 9:02:00 PM. The host stood ready from the first 60 ms of the wait. The guest was back
// after 6.34 s, the room restarted half a second on, and that frame reached the host 1.35 s
// after the start: it had sent nothing for six seconds. It was out 9.3 s more, on two landings.
test("stall 2: a TV that stood ready through the wait is asked again before the restart", () => {
  const r = room(81640);
  assert.equal(r.stall(0, 2), "ok");
  const wait = r.s;
  assert.deepEqual([wait.mode, wait.cause, wait.actor, wait.until - T0], ["hold", "buffer", 2, 10000]);
  r.ready(2 * WAY, 1);
  assert.equal(r.ready(6342, 2), "ok");
  // Staging 14 scheduled playback here. The host's answer is 6.3 s old, so the room asks.
  assert.deepEqual(r.s, { ...wait, rev: wait.rev + 1, at: T0 + 6342 }, "still the wait for TV 2, to its first deadline");
  r.ready(6342 + 2 * WAY, 2);
  assert.equal(r.s.mode, "hold");
  // The question is as late at the host as the restart was in the pass.
  r.ready(6342 + LEAD + 1348 + WAY, 1);
  // Now the guest's answer is the old one: one more round, with both links awake.
  assert.equal(r.s.mode, "hold");
  const round = 6342 + LEAD + 1348 + WAY;
  r.ready(round + 2 * WAY, 2);
  r.ready(round + 2 * WAY + 5, 1);
  assert.equal(r.start, round + 2 * WAY + 5 + LEAD);
  assert.equal(r.position(r.start), wait.media, "nobody skipped film");
  assert.deepEqual(r.seen, ["hold/buffer", "hold/buffer", "hold/buffer", "running/continue"]);
  assert.ok(r.s.at <= wait.until);
});

test("answers inside one lead restart at once, and a wait that runs out is not asked again", () => {
  const r = room(50000);
  r.stall(0, 1);
  r.ready(8000, 2);
  r.ready(8000 + 3 * WAY, 1);
  assert.equal(r.start, 8000 + 3 * WAY + LEAD);
  const late = room(50000);
  late.stall(0, 2);
  const until = late.s.until;
  late.ready(2 * WAY, 1);
  late.at(10000 - LEAD, 0);
  assert.deepEqual([late.s.mode, late.s.at], ["running", until], "ten seconds from acceptance, never more");
});

test("the host's Continue goes at once, whatever the answers' age", () => {
  const r = room(50000, [1, 2, 3]);
  r.stall(0, 2);
  r.ready(2 * WAY, 1);
  r.ready(2 * WAY, 3);
  assert.equal(r.at(5000, 1, "CONTINUE"), "ok");
  assert.equal(r.start, 5000 + LEAD);
});

// Drop 7, 9:27:07 PM. The host was alone in the film. Its copy stalled, the room held (rev 33),
// the copy then failed and was reopened: with its only TV rechecking, the buffering wait had
// nobody left in it and ended in a pause nobody had pressed. The film sat there for 54 s.
test("drop 7: a lone TV that rechecks its copy during its own wait plays on by itself", () => {
  const r = room(1030203, [1]);
  assert.equal(r.stall(0, 1), "ok");
  const wait = r.s;
  r.roster.members = [{ member: 1, checking: true }];
  r.roster.rebind = 1;
  r.at(1557, 0);
  delete r.roster.rebind;
  assert.deepEqual([r.s.mode, r.s.cause, r.s.media, r.s.until - T0], ["hold", "continue", wait.media, 16557],
    "the room keeps the place for its landing");
  // The reopened copy was ready 7.4 s after the recheck and opened where the room holds.
  r.roster.members = [{ member: 1, active: true, catching: true, rtt: 50 }];
  r.at(8900, 0);
  assert.equal(r.s.mode, "hold");
  assert.equal(r.ready(8994, 1), "ok");
  assert.equal(r.start, 8994 + LEAD);
  assert.equal(r.position(r.start), wait.media);
  assert.deepEqual(r.seen, ["hold/buffer", "hold/continue", "running/continue"]);
});

test("a lone TV whose stall outlasts the wait is waited for, and the film goes on without it only after that", () => {
  const r = room(50000, [1]);
  r.stall(0, 1);
  r.at(10000, 0);
  assert.deepEqual([r.s.mode, r.s.cause, r.s.until - T0], ["hold", "continue", 25000]);
  assert.equal(r.ready(12000, 1), "ok");
  assert.deepEqual([r.start, r.position(12500)], [12500, 50000], "back after 12 s: nothing missed, no key");
  const gone = room(50000, [1]);
  gone.stall(0, 1);
  gone.at(10000, 0);
  gone.at(25000, 0);
  assert.deepEqual([gone.s.mode, gone.start], ["running", 25500]);
  assert.deepEqual(gone.waits, { 1: [] }, "it kept nobody waiting");
});

// The drop after drop 7: a reopen with a wait before it (the second inside the steady window,
// sourceRetry try=2 waitMs=1000) says "loading" first, and a loading TV is in no wait at all.
// The room is then empty and parks itself. Only a running room took a lone TV's recheck, so
// the park stood until somebody pressed Play.
const loading = member => ({ member });
const rechecking = member => ({ member, checking: true });
const landing = member => ({ member, active: true, catching: true, rtt: 50 });
test("a lone TV that says loading during its own wait is waited for again when it rechecks", () => {
  const r = room(1030203, [1]);
  r.stall(0, 1);
  const wait = r.s;
  r.roster.members = [loading(1)];
  r.at(1600, 0);
  assert.deepEqual([r.s.mode, r.s.cause, r.s.actor, r.s.media], ["paused", "pause", 0, wait.media],
    "nobody is in the film: the room keeps its place");
  r.roster.members = [rechecking(1)];
  r.roster.rebind = 1;
  r.at(2600, 0);
  delete r.roster.rebind;
  assert.deepEqual([r.s.mode, r.s.cause, r.s.actor, r.s.media, r.s.until - T0], ["hold", "continue", 1, wait.media, 17600]);
  r.roster.members = [landing(1)];
  r.at(10000, 0);
  assert.equal(r.ready(10100, 1), "ok");
  assert.equal(r.start, 10100 + LEAD);
  assert.equal(r.position(r.start), wait.media, "no film missed, no key pressed");
  assert.deepEqual(r.seen, ["hold/buffer", "paused/pause", "hold/continue", "running/continue"]);
});

test("a copy that fails again in the landing wait parks the room, and the next recheck is waited for", () => {
  const r = room(50000, [1]);
  r.stall(0, 1);
  r.roster.members = [rechecking(1)];
  r.roster.rebind = 1;
  r.at(1600, 0);
  assert.deepEqual([r.s.mode, r.s.cause], ["hold", "continue"]);
  r.roster.members = [loading(1)]; // that open failed: the next try is in 2 s
  delete r.roster.rebind;
  r.at(6000, 0);
  assert.deepEqual([r.s.mode, r.s.actor], ["paused", 0]);
  r.at(60000, 0);
  assert.equal(r.s.mode, "paused", "it stays parked for as long as the tries take");
  r.roster.members = [rechecking(1)];
  r.roster.rebind = 1;
  r.at(61000, 0);
  assert.deepEqual([r.s.mode, r.s.cause, r.s.media, r.s.until - T0], ["hold", "continue", 50000, 76000]);
});

test("a parked room restarts for the first TV back, however it comes back", () => {
  // Its link dropped inside its own wait. The seat is held, and nobody is in the film.
  const lost = room(50000, [1]);
  lost.stall(0, 1);
  lost.roster.members = [{ member: 1, missing: true }];
  lost.at(3000, 0);
  assert.deepEqual([lost.s.mode, lost.s.actor], ["paused", 0]);
  lost.roster.members = [rechecking(1)];
  lost.roster.rebind = 1;
  lost.at(9000, 0);
  assert.deepEqual([lost.s.mode, lost.s.cause, lost.s.actor], ["hold", "continue", 1]);
  // Two TVs, both out. TV 2's return was counted before (no rebind), then TV 1 rechecks.
  const both = room(50000);
  both.stall(0, 2);
  both.roster.members = [loading(1), loading(2)];
  both.at(2000, 0);
  assert.deepEqual([both.s.mode, both.s.actor], ["paused", 0]);
  both.roster.members = [loading(1), landing(2)];
  both.at(9000, 0);
  assert.deepEqual([both.s.mode, both.s.cause, both.s.actor, both.s.media], ["hold", "continue", 2, 50000]);
  both.roster.members = [rechecking(1), landing(2)];
  both.roster.rebind = 1;
  both.at(9500, 0);
  delete both.roster.rebind;
  assert.equal(both.ready(9600, 2), "ok");
  assert.equal(both.s.mode, "hold", "the one landing covers both");
  both.roster.members = [landing(1), landing(2)];
  both.ready(12000, 1); // TV 2's answer is 2.4 s old by now: one more round
  both.ready(12000 + WAY, 2);
  both.ready(12000 + WAY + 5, 1);
  assert.equal(both.start, 12000 + WAY + 5 + LEAD);
});

test("a pause somebody pressed is never restarted by a TV coming back", () => {
  const r = room(50000);
  assert.equal(r.at(0, 2, "PAUSE"), "ok");
  const paused = r.s;
  assert.deepEqual([paused.mode, paused.actor], ["paused", 2]);
  r.roster.members = [loading(1), loading(2)];
  r.at(1000, 0);
  r.roster.members = [rechecking(1), loading(2)];
  r.roster.rebind = 1;
  r.at(2000, 0);
  r.roster.members = [landing(1), landing(2)];
  delete r.roster.rebind;
  r.at(9000, 0);
  assert.equal(r.s, paused);
});

// The same second drop against the whole room service. The guest is in the room but not in the
// film, so the host is the only TV watching, as in the pass.
test("the second drop, end to end: stall, loading, recheck, landing, and the film plays", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Nova" });
  let id = 0;
  const state = () => h.ws.last("STATE");
  const send = async (type, fields = {}) => {
    const before = h.ws.frames.length;
    await h.ws.sendFrame(type, { id: ++id, g: 1, rev: state().rev, ...fields });
    return h.ws.frames.slice(before).find(f => f.type === "ERROR")?.reason ?? "ok";
  };
  const status = phase => send("STATUS", { phase, rtt: 40 });
  assert.equal(await send("START", { term: 1, seq: h.ws.last("PEOPLE").seq, exclude: [2] }), "ok");
  w.tick(COUNTDOWN);
  assert.equal(await status("watching"), "ok");
  w.tick(8000);
  for (const recheck of [true, false]) {
    for (const ws of [h.ws, guest]) await ws.sendFrame("PING", { a: Date.now(), rev: 1 }); // or the room calls them lost
    assert.equal(await status("buffering"), "ok");
    const wait = state();
    assert.deepEqual([wait.mode, wait.cause], ["hold", "buffer"]);
    w.tick(1600);
    assert.equal(await status("loading"), "ok");
    assert.deepEqual([state().mode, state().cause, state().actor, state().media], ["paused", "pause", 0, wait.media]);
    w.tick(1000);
    // A TV reopening alone says checking. The room must not depend on it.
    if (recheck) {
      assert.equal(await status("checking"), "ok");
      assert.deepEqual([state().mode, state().cause, state().until], ["hold", "continue", Date.now() + 15000]);
      w.tick(5000);
    }
    assert.equal(await status("fileReady"), "ok");
    assert.deepEqual([state().mode, state().cause, state().media], ["hold", "continue", wait.media]);
    w.tick(100);
    assert.equal(await status("buffered"), "ok");
    assert.deepEqual([state().mode, state().cause, state().at, state().media],
      ["running", "continue", Date.now() + 500, wait.media]);
    w.tick(500);
    assert.equal(await status("watching"), "ok");
    w.tick(4000);
  }
});

// Stalls 3 and 5, 9:02:34 and 9:03:57 PM: 34 and 43 s after a wait the room gave none, the host
// showed nothing and the guest was out 7.4 and 28.5 s alone. A TV now has three waits in five
// minutes of its own, so one bad minute is covered and a bad link stops the others less often
// than once a minute did.
test("stalls 3 and 5: the second and third stall inside a minute get their wait, the fourth does not", () => {
  const r = room(79580);
  for (const ms of [0, 34080, 74000]) {
    assert.equal(r.stall(ms, 2), "ok");
    assert.deepEqual([r.s.mode, r.s.cause, r.s.until - T0], ["hold", "buffer", ms + 10000]);
    r.ready(ms + 4000, 1);
    r.ready(ms + 4000 + WAY, 2);
    assert.equal(r.start, ms + 4000 + WAY + LEAD);
  }
  const running = r.s;
  assert.equal(r.stall(120000, 2), "stale");
  assert.equal(r.s, running, "the others play on");
  assert.equal(r.stall(121000, 1), "ok", "the host's own first stall is waited for");
  r.ready(122000, 2);
  r.ready(122000 + WAY, 1);
  assert.equal(r.stall(299999, 2), "stale");
  assert.equal(r.stall(300000, 2), "ok", "five minutes after its first");
});

// The count is there so one link cannot keep stopping the others. A TV alone in the film stops
// nobody: refused, it would only lose the film it could not load.
test("a TV alone in the film is waited for at every stall, and none of them is counted", () => {
  const r = room(50000, [1]);
  for (const ms of [0, 20000, 40000, 60000, 80000]) {
    assert.equal(r.stall(ms, 1), "ok");
    r.ready(ms + 4000, 1);
    assert.equal(r.start, ms + 4000 + LEAD);
  }
  assert.deepEqual(r.waits, { 1: [] });
  // A friend comes into the film: from here its stalls stop somebody.
  r.roster.members.push({ member: 2, active: true, rtt: 50 });
  for (const ms of [100000, 120000, 140000]) {
    assert.equal(r.stall(ms, 1), "ok");
    r.ready(ms + 4000, 2);
    r.ready(ms + 4000 + WAY, 1);
  }
  assert.equal(r.stall(160000, 1), "stale");
});

test("a TV that leaves takes its waits with it", () => {
  const r = room(50000);
  r.stall(0, 2);
  r.roster.members = [{ member: 1, active: true, rtt: 50 }];
  r.at(100, 0);
  assert.deepEqual(r.waits, { 1: [] });
});
