import test from "node:test";
import assert from "node:assert/strict";
import { COUNTDOWN, position, reduce, scheduleStart } from "../src/reduce.js";

// Replays of the sixth two-TV pass. Times are ms after the host's key as the TVs logged
// them. One way to the room is taken as 30 ms, so a report lands 30 ms after its callback.
const T0 = 10000000, WAY = 30;
function room(media, host = 1) {
  const members = [1, 2].map(member => ({ member, active: true, rtt: 50 }));
  const roster = { host, term: 1, members };
  // Running since long ago, so the room stands at `media` when the key is pressed.
  let timeline = scheduleStart({ state: { mode: "lobby", g: 1, rev: 1 }, duration: 7200000 }, T0 - media - COUNTDOWN, host);
  const id = { 1: 0, 2: 0 }, seen = [];
  return {
    roster,
    get s() { return timeline.state; },
    at(ms, actor, type, fields = {}) {
      const now = T0 + ms;
      const command = type && { type, id: ++id[actor], g: 1, rev: timeline.state.rev, term: 1, ...fields };
      const before = timeline.state;
      const out = reduce(timeline, roster, now, actor, command);
      timeline = out.timeline;
      if (timeline.state !== before) seen.push({ ms, ...timeline.state });
      return out.error ?? "ok";
    },
    landed(ms, actor) { return this.at(ms + WAY, actor, "STATUS", { phase: "buffered" }); },
    position(ms) { return position(timeline, T0 + ms); },
    // When the room scheduled playback, in ms after the key.
    get start() { return this.s.mode === "running" ? this.s.at - T0 : null; },
    seen,
  };
}

// report6 items 2–4. The early TV landed from its buffer, the room released 0.53 s after the
// slower landing, and the early TV first acted on that release `acted` ms after the key.
for (const [name, host, target, early, slow, acted] of [
  ["A+1 19:16:25.875", 1, 263110, 670, 4318, 6121],
  ["A+5 19:17:11.126", 1, 318299, 664, 3950, 5878],
  ["A+6 19:17:23.635", 1, 336209, 682, 4140, 5534],
  ["B+3 19:34:41.544", 2, 179765, 1170, 2943, 5656],
]) test(name + ": the TV that landed first is asked again and the start waits for its answer", () => {
  const first = host === 1 ? 1 : 2, last = 3 - first; // TV1 landed first in all four
  const r = room(target - 9350, host);
  assert.equal(r.at(560, host, "SEEK", { media: target }), "ok");
  const hold = r.s;
  assert.equal(r.landed(early, first), "ok");
  assert.equal(r.landed(slow, last), "ok");
  // Staging 7 scheduled playback here, slow + 30 + 500 ms: 4.85 s in A+1, where the slower
  // TV's playing callback is logged at 4.850 s. The early report was counted, not lost.
  assert.deepEqual(r.s, { ...hold, rev: hold.rev + 1, at: T0 + slow + WAY, cause: "continue" });
  // The slower TV answers in one round trip. The early TV's frame is as late as in the pass.
  assert.equal(r.landed(slow + 2 * WAY, last), "ok");
  assert.equal(r.s.mode, "hold");
  assert.equal(r.landed(acted, first), "ok");
  // That answer is fresh but the other one is now stale, so one more quick round.
  assert.equal(r.s.mode, "hold");
  assert.equal(r.s.until, hold.until);
  const round = acted + WAY;
  assert.equal(r.landed(round + WAY, last), "ok");
  assert.equal(r.landed(round + WAY + 5, first), "ok");
  assert.equal(r.s.mode, "running");
  assert.equal(r.start, round + 2 * WAY + 5 + 500);
  assert.equal(r.position(r.start), target);
  assert.ok(r.start > acted, "nobody is scheduled before the early TV has the room again");
  assert.deepEqual(r.seen.map(s => s.mode), ["hold", "hold", "hold", "running"]);
});

test("landings inside one lead start at once, a lone or expired report is not asked again", () => {
  const r = room(100000);
  r.at(0, 1, "SEEK", { media: 110000 });
  r.landed(60, 1);
  r.landed(530, 2);
  assert.equal(r.start, 560 + 500);
  const s = room(100000);
  s.roster.members[1].active = false;
  s.at(0, 1, "SEEK", { media: 110000 });
  s.landed(4000, 1);
  assert.equal(s.start, 4030 + 500);
  const late = room(100000);
  late.at(0, 1, "SEEK", { media: 110000 });
  late.landed(100, 1);
  late.landed(14600, 2); // less than one lead before the cap: start, don't open a round that can only expire
  assert.equal(late.start, 14630 + 500);
});

// review-int11 (Neon): with 550–700 ms of jitter on one link every answer is stale by the time
// the other arrives, and the hold bounced until its deadline although both TVs had landed.
test("a jittery link gets two fresh-answer rounds, then the start is scheduled", () => {
  const r = room(100000);
  r.at(0, 1, "SEEK", { media: 110000 });
  r.landed(60, 1);
  r.landed(3500, 2);
  for (const ms of [4150, 4800]) {
    assert.equal(r.s.mode, "hold");
    r.landed(ms - 620, 1);
    r.landed(ms, 2);
  }
  assert.equal(r.s.mode, "running");
  assert.equal(r.start, 4830 + 500);
  assert.deepEqual(r.seen.map(s => s.mode), ["hold", "hold", "hold", "running"]);
});

test("a TV that never answers the second round is left behind only at the original cap", () => {
  const r = room(100000);
  r.at(0, 1, "SEEK", { media: 110000 });
  const until = r.s.until;
  r.landed(60, 1);
  r.landed(4000, 2);
  r.landed(4060, 2);
  r.at(14999, 0);
  assert.equal(r.s.mode, "hold");
  const out = reduce({ state: r.s, duration: 7200000, lastId: {}, wakeAt: until,
    barrier: [{ member: 1, ready: false }, { member: 2, ready: true, at: T0 + 4090 }] }, r.roster, until);
  assert.deepEqual(out.late, [1]);
  assert.equal(out.timeline.state.at, until + 500);
  assert.deepEqual(out.timeline.waits, { 1: [until], 2: [] });
});

// report6 item 5, B Play 3 and 5: the host started 0.49 s after the key, the guest 2.149 s
// and 2.167 s after it with no seek. The guest's frame is taken to be that late.
for (const [name, anchor, guestActed] of [["BR3 19:33:18.304", 250053, 2149], ["BR5 19:33:42.295", 259717, 2167]])
  test(name + ": plain Play is scheduled only after the late guest has answered", () => {
    // The host paused 6.8 s earlier on its own frame. Its report reached the room 125 ms on.
    const r = room(anchor + 6800);
    assert.equal(r.at(-6800 + 125, 1, "PAUSE", { media: anchor }), "ok");
    assert.equal(r.s.media, anchor);
    assert.equal(r.at(WAY, 1, "PLAY"), "ok");
    assert.equal(r.s.mode, "hold");
    assert.equal(r.landed(2 * WAY, 1), "ok");
    assert.equal(r.s.mode, "hold"); // staging 7 had the host playing from 0.49 s
    assert.equal(r.landed(guestActed, 2), "ok");
    assert.equal(r.s.mode, "hold");
    r.landed(guestActed + 2 * WAY, 1);
    r.landed(guestActed + 2 * WAY + 3, 2);
    assert.equal(r.start, guestActed + 3 * WAY + 3 + 500);
    assert.equal(r.position(r.start), r.s.media);
  });

test("aligned plain Play costs one round trip more than the lead", () => {
  const r = room(100000);
  r.at(0, 2, "PAUSE", { media: 99950 });
  assert.equal(r.s.media, 99950);
  r.at(5000, 2, "PLAY");
  r.landed(5000 + WAY, 2);
  r.landed(5000 + WAY + 8, 1);
  assert.equal(r.start, 5000 + 2 * WAY + 8 + 500);
});

// report6 item 1, A Play 3 at 19:13:18.542: Pause had sent the host on a 7.0 s landing, Play
// came 4.845 s into it, the guest started alone 0.497 s later and the host ended on a card.
test("AP3 then AR3: Play while a TV is still landing waits for that landing", () => {
  const r = room(215437 - 125);
  assert.equal(r.at(125, 1, "PAUSE", { media: 215312 }), "ok");
  assert.equal(r.s.media, 215312, "the host's own frame is the anchor, so the host has nothing to seek to");
  assert.equal(r.at(4845 + WAY, 1, "PLAY"), "ok");
  assert.equal(r.landed(4845 + 2 * WAY, 2), "ok");
  r.at(4845 + 497, 0);
  assert.equal(r.s.mode, "hold", "the guest is not started alone");
  // Had a TV still been landing as the host was in the pass, its report comes at 7.003 s.
  assert.equal(r.landed(7003, 1), "ok");
  assert.equal(r.s.mode, "hold");
  r.landed(7003 + 2 * WAY, 2);
  r.landed(7003 + 2 * WAY, 1);
  assert.equal(r.start, 7003 + 3 * WAY + 500);
  assert.equal(r.position(r.start), 215312);
});

test("a return or recheck freezes the room only when nobody else is in the film", () => {
  const r = room(100000);
  r.roster.rebind = 2;
  const running = r.s;
  r.at(0, 0);
  assert.equal(r.s, running, "the other TV plays on");
  // After a deployment both links are gone. The first TV back holds the place for the other.
  r.roster.members = [{ member: 1, missing: true }, { member: 2, checking: true }];
  r.at(1000, 0);
  assert.equal(r.s.mode, "hold");
  assert.equal(r.s.media, r.position(1000));
  delete r.roster.rebind;
  r.at(16000, 0); // neither landed in time
  assert.equal(r.s.mode, "running");
  // With nobody else in the film there is nobody to keep waiting: it holds the place every time.
  r.roster.rebind = 2;
  r.at(21000, 0);
  assert.deepEqual([r.s.mode, r.s.media], ["hold", r.position(21000)]);
});
