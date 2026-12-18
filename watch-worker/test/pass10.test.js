import test from "node:test";
import assert from "node:assert/strict";
import { COUNTDOWN, position, reduce, scheduleStart } from "../src/reduce.js";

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
  assert.deepEqual(gone.waits, { 1: [T0, T0 + 25000] }, "the missed landing is a wait too");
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

test("a TV that leaves takes its waits with it", () => {
  const r = room(50000);
  r.stall(0, 2);
  r.roster.members = [{ member: 1, active: true, rtt: 50 }];
  r.at(100, 0);
  assert.deepEqual(r.waits, { 1: [] });
});
