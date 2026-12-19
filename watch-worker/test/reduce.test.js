import test from "node:test";
import assert from "node:assert/strict";
import { COUNTDOWN, position, reduce, scheduleStart } from "../src/reduce.js";

function fixture(rtt = 50) {
  const members = [1, 2, 3].map(member => ({ member, active: member !== 3, rtt: member === 2 ? rtt : 10 }));
  const roster = { host: 1, term: 4, members };
  let timeline = scheduleStart({ state: { mode: "lobby", g: 7, rev: 1 }, duration: 120000 }, 3000 - COUNTDOWN, 1); // the film starts at 3000
  let id = 0;
  return {
    roster, members, now: 5000,
    get s() { return timeline.state; },
    get wakeAt() { return timeline.wakeAt; },
    restart() { timeline = scheduleStart(timeline, this.now, roster.host); },
    get target() { return position(timeline, this.now); },
    send(actor, type, fields = {}) {
      const command = type && { type, id: ++id, g: 7, rev: this.s.rev, term: 4, ...fields };
      const out = reduce(timeline, roster, this.now, actor, command);
      timeline = out.timeline;
      return out.error ?? (out.duplicate ? "duplicate" : "ok");
    },
    stall(actor = 2) { return this.send(actor, "STATUS", { phase: "buffering" }); },
    ready(actor) { return this.send(actor, "STATUS", { phase: "buffered" }); },
    land(...actors) { for (const actor of actors) this.ready(actor); },
  };
}

test("start, future projection and countdown pause", () => {
  const f = fixture();
  f.now = 2999;
  assert.equal(f.target, 0);
  assert.equal(f.send(2, "PAUSE"), "ok");
  assert.equal(f.s.mode, "lobby");
  assert.equal(f.send(1, "PLAY"), "stale");
  f.now = 9000;
  assert.equal(f.target, 0);
  f.restart();
  const scheduled = f.s;
  f.restart();
  assert.equal(f.s, scheduled);
  assert.equal(f.send(2, "PAUSE", { id: 1, rev: 2 }), "duplicate");
  assert.equal(f.s.mode, "running");
});

test("simultaneous pauses coalesce, first current resume wins and a fresh stale pause still stops it", () => {
  const f = fixture();
  assert.equal(f.send(2, "PAUSE"), "ok");
  const paused = f.s;
  assert.equal(paused.media, 2000);
  assert.equal(f.send(1, "PAUSE", { rev: 2 }), "ok");
  assert.equal(f.s, paused);
  assert.equal(f.send(1, "PLAY"), "ok");
  assert.equal(f.send(2, "PLAY", { rev: paused.rev }), "stale");
  assert.equal(f.send(2, "PAUSE", { rev: paused.rev }), "ok");
  assert.equal(f.s.mode, "paused");
  assert.equal(f.send(2, "PLAY"), "ok");
  assert.equal(f.s.mode, "hold");
  assert.equal(f.target, 2000);
  f.land(1, 2);
  assert.equal(f.s.at, 5500);
  f.now = 5600;
  assert.equal(f.target, 2100);
});

test("Pause anchors on the presser's own frame when it is within 250 ms of the room", () => {
  for (const [media, anchor] of [[1875, 1875], [2250, 2250], [1749, 2000], [2251, 2000], [undefined, 2000]]) {
    const f = fixture();
    assert.equal(f.send(1, "PAUSE", media === undefined ? {} : { media }), "ok");
    assert.equal(f.s.media, anchor);
  }
  const f = fixture();
  f.send(1, "SEEK", { media: 9000 });
  f.send(2, "PAUSE", { media: 8900 });
  assert.equal(f.s.media, 9000);
});

test("resume uses the largest active RTT and caps lead, without waiting for the lobby", () => {
  for (const [rtt, lead] of [[10, 500], [350, 800], [1500, 1500]]) {
    const f = fixture(rtt);
    f.members[2].rtt = 1500;
    f.send(1, "PAUSE");
    f.send(2, "PLAY");
    f.land(1, 2);
    assert.equal(f.s.at, f.now + lead);
  }
});

test("waiting seats, stale movies, future revisions, guest jumps and old terms cannot move playback", () => {
  const f = fixture();
  const original = f.s;
  assert.equal(f.send(3, "PAUSE"), "forbidden");
  assert.equal(f.send(1, "PAUSE", { g: 6 }), "stale");
  assert.equal(f.send(1, "PAUSE", { rev: 3 }), "stale");
  for (const type of ["SEEK", "SKIP", "CONTINUE"]) {
    assert.equal(f.send(2, type, { media: 9000 }), "forbidden");
    assert.equal(f.send(1, type, { media: 9000, term: 3 }), "stale");
  }
  assert.equal(f.s, original);
});

test("a seek beats a second seek but a pause cancels its barrier in either order", () => {
  const f = fixture();
  assert.equal(f.send(1, "SEEK", { media: 7000 }), "ok");
  assert.equal(f.s.mode, "hold");
  assert.equal(f.send(1, "SEEK", { media: 8000, rev: 2 }), "stale");
  assert.equal(f.send(2, "PAUSE", { rev: 2 }), "ok");
  f.now += 20000;
  f.send();
  assert.equal(f.s.mode, "paused");
  assert.equal(f.target, 7000);
  assert.equal(f.send(1, "SEEK", { media: 8000, rev: 3 }), "stale");
  assert.equal(f.send(1, "SEEK", { media: -50 }), "ok");
  assert.equal(f.target, 0);
  assert.equal(f.send(1, "SEEK", { media: 120000 }), "ok");
  assert.equal(f.s.mode, "paused");
  assert.equal(f.target, 119000);
});

test("skip validates a forward endpoint and waits for fresh reports from the original participants", () => {
  const f = fixture();
  for (const media of [2000, 3000.5, 120000]) assert.equal(f.send(1, "SKIP", { media }), "invalid");
  assert.equal(f.send(1, "SKIP", { media: 9000 }), "ok");
  assert.equal(f.send(2, "STATUS", { phase: "buffered", rev: 2 }), "stale");
  f.members[2].active = true;
  assert.equal(f.ready(3), "ok");
  f.ready(1);
  assert.equal(f.s.mode, "hold");
  f.ready(2);
  assert.equal(f.s.mode, "running");
  assert.equal(f.target, 9000);
});

test("stall deadline never slides and applies before a command, and a TV gets three waits in five minutes", () => {
  const f = fixture();
  assert.equal(f.stall(), "ok");
  const rev = f.s.rev;
  f.ready(1);
  f.now = 14499;
  assert.equal(f.stall(2), "ok");
  assert.equal(f.s.until, 15000);
  assert.equal(f.target, 2000);
  f.now++;
  assert.equal(f.send(1, "CONTINUE", { rev }), "stale");
  assert.equal(f.s.at, 15000);
  assert.equal(f.s.mode, "running");
  // The room stood still for TV 2 once. TV 1's own waits are untouched by that.
  for (const now of [16000, 30000, 44000]) {
    f.now = now;
    assert.equal(f.stall(1), "ok");
    assert.equal(f.s.until, now + 10000);
    f.ready(1);
    f.ready(2);
    assert.equal(f.s.mode, "running");
  }
  f.now = 58000;
  assert.equal(f.stall(1), "stale", "a fourth inside five minutes: this TV catches up alone");
  assert.equal(f.stall(2), "ok", "another TV still has its own");
});

test("a late alarm never skips film and a renewed stall retracts readiness", () => {
  const f = fixture();
  f.stall();
  f.ready(1);
  f.now = 17000;
  f.send();
  assert.equal(f.s.at, 17000);
  assert.equal(f.target, 2000);
  const g = fixture();
  g.stall();
  g.ready(1);
  g.now++;
  g.stall(1);
  g.now = 15000;
  g.send();
  // Nobody was ready in time and nobody pressed Pause: the room waits on for a landing and
  // plays on by itself with the first TV back.
  assert.deepEqual([g.s.mode, g.s.cause, g.s.media, g.s.until], ["hold", "continue", 2000, 30000]);
  g.ready(2);
  assert.equal(g.s.mode, "hold");
  g.now = 18000;
  g.ready(1);
  // TV 2 answered three seconds ago, so it is asked once more before the start.
  assert.equal(g.s.mode, "hold");
  g.land(1, 2);
  assert.deepEqual([g.s.mode, g.s.at, g.s.media], ["running", 18500, 2000]);
});

test("Pause then Play during a buffering wait becomes one landing hold for every TV", () => {
  const f = fixture();
  f.stall();
  f.now = 6000;
  f.send(2, "PAUSE");
  f.now = 6200;
  assert.equal(f.send(2, "PLAY"), "ok");
  assert.equal(f.s.cause, "play");
  assert.equal(f.s.until, 21200);
  assert.equal(f.send(1, "CONTINUE"), "stale");
  f.ready(1);
  assert.equal(f.s.mode, "hold");
  f.now = 6400;
  f.ready(2);
  assert.equal(f.s.at, 6900);
  assert.equal(f.target, 2000);
});

test("fresh host seek and skip replace a wait, resetting reports but retaining the TV's waits", () => {
  const f = fixture();
  f.stall();
  for (const [type, media] of [["SEEK", 7000], ["SEEK", 9000], ["SKIP", 11000]]) {
    f.ready(1);
    f.now += 800;
    assert.equal(f.send(1, type, { media }), "ok");
    assert.equal(f.s.until, f.now + 15000);
    assert.equal(f.target, media);
    assert.equal(f.wakeAt, f.s.until);
  }
  f.ready(2);
  assert.equal(f.s.mode, "hold");
  f.ready(1);
  for (const answer of ["ok", "ok", "stale"]) {
    f.now += 1000;
    assert.equal(f.stall(), answer);
    f.land(1, 2);
  }
});

test("paused scrub stays paused until Play, then both land before scheduled resume", () => {
  const f = fixture();
  f.send(1, "PAUSE");
  for (let i = 1; i <= 12; i++) {
    f.send(1, "SEEK", { media: 75000 - i * 5000 });
    assert.equal(f.s.mode, "paused");
  }
  f.send(1, "PLAY");
  assert.equal(f.s.mode, "hold");
  assert.equal(f.s.until, 20000);
  f.ready(1);
  f.now += 3600;
  assert.equal(f.s.mode, "hold");
  const first = f.s;
  f.ready(2);
  // The first landing is 3.6 s old. Both must answer again before the start is scheduled.
  assert.deepEqual(f.s, { ...first, rev: first.rev + 1, at: f.now, cause: "continue" });
  f.land(2, 1);
  assert.equal(f.s.mode, "running");
  assert.equal(f.s.at, 9100);
  assert.equal(f.target, 15000);
});

test("seek releases on departure and a superseded landing cannot release the next target", () => {
  const f = fixture();
  f.send(1, "SEEK", { media: 9000 });
  const rev = f.s.rev;
  f.send(1, "SEEK", { media: 20000 });
  assert.equal(f.send(2, "STATUS", { phase: "buffered", rev }), "stale");
  f.ready(1);
  assert.equal(f.s.mode, "hold");
  f.members[1].active = false;
  f.send();
  assert.equal(f.s.mode, "running");
  assert.equal(f.target, 20000);
});

test("two quick jumps cannot shorten a rewind, Play cannot bypass or restart its deadline", () => {
  const f = fixture();
  for (const media of [9000, 20000, 10000]) {
    f.send(1, "SEEK", { media });
    const hold = f.s;
    assert.equal(f.wakeAt, f.now + 15000);
    f.ready(1);
    f.now += media === 10000 ? 12421 : 1200;
    assert.equal(f.send(1, "PLAY"), "ok");
    assert.equal(f.s, hold);
    f.ready(2);
    assert.equal(f.s.until, hold.until);
    assert.equal(f.send(1, "PLAY"), "ok");
    f.land(1, 2);
    assert.equal(f.s.at, f.now + 500);
    assert.equal(f.target, media);
    f.now = f.s.at + 1000;
  }
});

test("a replacement resets both reports and expires even with no landings", () => {
  const f = fixture();
  f.send(1, "SEEK", { media: 9000 });
  f.ready(1);
  f.now += 1000;
  f.send(1, "SEEK", { media: 12000 });
  f.now += 14999;
  f.send();
  assert.equal(f.s.mode, "hold");
  f.now++;
  f.send();
  assert.equal(f.s.mode, "running");
  assert.equal(f.s.at, f.now + 500);
  assert.equal(f.target, 12000);
});

test("a last-millisecond landing keeps the next real buffering hold available", () => {
  const f = fixture(350);
  f.send(1, "SEEK", { media: 9000 });
  f.ready(1);
  f.now = f.wakeAt - 1;
  f.ready(2);
  assert.equal(f.s.at, f.now + 800);
  f.now = f.s.at + 1500;
  assert.equal(f.stall(), "ok");
  assert.equal(f.s.cause, "buffer");
});

test("seek timeout reserves resume lead and suppresses an immediate second wait", () => {
  const f = fixture(350);
  f.send(1, "SEEK", { media: 9000 });
  f.ready(1);
  assert.equal(f.wakeAt, 20000);
  f.now = f.wakeAt;
  f.send();
  assert.equal(f.s.at, 20800);
  // The landing TV 2 missed was one of its three waits.
  for (const answer of ["ok", "ok", "stale"]) {
    f.now += 1100;
    assert.equal(f.stall(), answer);
    f.land(1, 2);
  }
  assert.equal(f.stall(1), "ok", "TV 1 missed nothing");
});

test("a catching viewer retains pause and play but cannot stall or delay the group", () => {
  const f = fixture();
  f.members[1].catching = true;
  assert.equal(f.stall(), "stale");
  assert.equal(f.send(2, "PAUSE"), "ok");
  assert.equal(f.send(2, "PLAY"), "ok");
  f.land(1, 2);
  f.now += 1000;
  assert.equal(f.stall(1), "ok");
  f.ready(1);
  assert.equal(f.s.mode, "running");
});

test("host continue with nobody buffered pauses by host, resume lead rejects stalls but permits seek", () => {
  const f = fixture();
  f.stall();
  assert.equal(f.send(1, "CONTINUE"), "ok");
  assert.equal(f.s.mode, "paused");
  assert.equal(f.s.actor, 1);
  f.now = 66000;
  f.send(2, "PLAY");
  f.land(1, 2);
  assert.equal(f.stall(), "stale");
  assert.equal(f.send(1, "SEEK", { media: 9000 }), "ok");
  assert.equal(f.s.mode, "hold");
  assert.equal(f.target, 9000);
});

test("only the current host can release early, and replay cannot restore the old hold", () => {
  const f = fixture();
  f.stall();
  f.ready(1);
  assert.equal(f.send(2, "CONTINUE"), "forbidden");
  assert.equal(f.send(2, "PLAY"), "stale");
  assert.equal(f.s.mode, "hold");
  assert.equal(f.send(1, "CONTINUE"), "ok");
  assert.equal(f.s.mode, "running");
  assert.equal(f.stall(), "stale");
  f.now += 1000;
  assert.equal(f.send(2, "STATUS", { id: 1, phase: "buffering" }), "duplicate");
});

for (const actor of [1, 2]) {
  test("Play by member " + actor + " after an interrupted seek still waits for both landings", () => {
    const f = fixture();
    f.send(1, "SEEK", { media: 9000 });
    f.send(2, "PAUSE");
    f.now = 8000;
    assert.equal(f.send(actor, "PLAY"), "ok");
    assert.equal(f.s.mode, "hold");
    f.ready(1);
    assert.equal(f.send(1, "CONTINUE"), "stale");
    f.ready(2);
    assert.equal(f.s.at, 8500);
  });
}

test("only the deadline can release past a missing viewer on a seek", () => {
  const f = fixture();
  f.send(1, "SEEK", { media: 9000 });
  f.ready(1);
  f.now = 8000;
  assert.equal(f.send(1, "CONTINUE"), "stale");
  f.now = 20000;
  f.send();
  assert.equal(f.s.at, 20500);
  f.now = 21000;
  assert.equal(f.stall(), "ok");
});

test("vacant host preserves deadline, no ready member means a landing wait even after a late alarm", () => {
  const f = fixture();
  f.stall();
  f.roster.host = 0;
  f.members[0].active = false;
  f.now += 9000;
  f.send();
  assert.equal(f.s.until, 15000);
  assert.equal(f.send(2, "CONTINUE"), "forbidden");
  f.now += 2000;
  f.send();
  assert.deepEqual([f.s.mode, f.s.cause, f.s.until], ["hold", "continue", f.now + 15000]);
  f.ready(2);
  assert.equal(f.s.mode, "running");
  assert.equal(f.send(2, "SEEK", { media: 5000 }), "forbidden");
  f.now += 2000;
  assert.equal(f.target, 3500);
  assert.equal(f.send(2, "PAUSE"), "ok");
});

test("departure shrinks a hold without counting departed readiness", () => {
  const f = fixture();
  f.stall();
  f.ready(1);
  f.members[1].active = false;
  f.send();
  assert.equal(f.s.mode, "running");
  const g = fixture();
  g.stall();
  g.ready(1);
  g.members[0].active = false;
  g.now += 10000;
  g.send();
  assert.deepEqual([g.s.mode, g.s.cause], ["hold", "continue"], "the stalled TV is the only one left: the room waits for it");
  g.members[1].active = false;
  g.send();
  assert.deepEqual([g.s.mode, g.s.actor], ["paused", 0], "nobody is in the film");
});

test("command IDs are per member, duplicate pause after play cannot reapply", () => {
  const f = fixture();
  f.send(1, "PAUSE", { id: 10 });
  assert.equal(f.send(2, "PLAY", { id: 10 }), "ok");
  const current = f.s;
  assert.equal(f.send(1, "PAUSE", { id: 10, rev: 2 }), "duplicate");
  assert.equal(f.s, current);
});

test("projected end wins without a host, only host can finish within one second", () => {
  const f = fixture();
  assert.equal(f.send(1, "STATUS", { phase: "finished" }), "invalid");
  f.now = 122000;
  assert.equal(f.send(2, "STATUS", { phase: "finished" }), "forbidden");
  assert.equal(f.send(1, "STATUS", { phase: "finished" }), "ok");
  assert.equal(f.s.mode, "finished");
  const g = fixture();
  g.roster.host = 0;
  g.now = 124000;
  assert.equal(g.target, 120000);
  assert.equal(g.send(2, "PAUSE"), "stale");
  assert.equal(g.s.mode, "finished");
});
