import test from "node:test";
import assert from "node:assert/strict";
import { screening, world } from "../test-support/world.js";
import { COUNTDOWN } from "../src/reduce.js";

const rows = ws => ws.last("PEOPLE").members;
const add = async (w, h) => w.attach(await w.join(h.code), { name: "Jo" });
const status = (ws, id, phase, rev = ws.last("STATE").rev) =>
  ws.sendFrame("STATUS", { id, phase, g: 1, rev, rtt: 20 });
const ready = (ws, id, value = true, rev = ws.last("STATE").rev) =>
  ws.sendFrame("READY", { id, value, g: 1, rev });
const start = (ws, id, exclude = [], seq = ws.last("PEOPLE").seq) =>
  ws.sendFrame("START", { id, g: 1, rev: ws.last("STATE").rev, term: 1, seq, exclude });

test("host preparation counts, guest verification alone does not, withdrawal fences a pending Start", async t => {
  const w = world(t), h = await w.host(), host = h.ws;
  await start(host, 1);
  assert.equal(host.frames.at(-1).reason, "stale");
  const guest = await add(w, h);
  await ready(guest, 1);
  assert.equal(guest.frames.at(-1).reason, "forbidden");
  await status(guest, 2, "fileReady");
  assert.deepEqual(rows(host).map(m => m[3]), [true, false]);
  await start(host, 2);
  assert.equal(host.frames.at(-1).reason, "stale");
  w.tick(1000);
  await ready(guest, 3);
  assert.equal(host.last("STATE").mode, "lobby");
  const seq = host.last("PEOPLE").seq;
  await ready(guest, 4, false);
  assert.deepEqual(rows(host)[1].slice(2), ["fileReady", false, false]);
  await start(host, 3, [], seq);
  assert.equal(host.frames.at(-1).reason, "stale");
  await status(host, 4, "loading");
  await start(host, 5, [1, 2]);
  assert.equal(host.frames.at(-1).reason, "stale");
  await status(host, 6, "fileReady");
  assert.equal(rows(host)[0][3], true);
});

test("only the confirmed exact waiting set can start, including a held seat", async t => {
  const w = world(t), h = await w.host(), host = h.ws;
  const first = await add(w, h), second = await add(w, h), third = await add(w, h);
  await status(first, 1, "fileReady");
  await ready(first, 2);
  await status(second, 1, "loading");
  const seq = host.last("PEOPLE").seq;
  await third.lose();
  let id = 0;
  await start(host, ++id, [3, 4], seq);
  assert.equal(host.frames.at(-1).reason, "stale");
  for (const exclude of [[], [3], [3, 5], [2, 3, 4], [1, 3, 4]]) {
    w.tick(1000);
    await start(host, ++id, exclude);
    assert.equal(host.frames.at(-1).reason, "stale");
    assert.equal(host.last("STATE").mode, "lobby");
  }
  await start(host, ++id, [4, 3]);
  assert.deepEqual(rows(host).map(m => m[4]), [true, true, false, false]);
  assert.equal(host.last("STATE").at, Date.now() + COUNTDOWN);
  w.tick(COUNTDOWN);
  host.object.restart();
  const back = await w.attach(await w.resume(h, third));
  await status(back, 1, "fileReady");
  assert.deepEqual(rows(host)[3].slice(2), ["fileReady", false, false]);
  await ready(back, 2);
  assert.deepEqual(rows(host)[3].slice(2), ["catching", true, true]);
});

test("sole waiting guest can prepare without disrupting start, then join without stalling the movie", async t => {
  const w = world(t), h = await w.host(), guest = await add(w, h);
  await start(h.ws, 1, [2]);
  const anchor = h.ws.last("STATE");
  assert.equal(anchor.mode, "running");
  await status(guest, 1, "loading");
  await status(guest, 2, "fileReady");
  assert.deepEqual(rows(guest)[1].slice(2), ["fileReady", false, false]);
  w.tick(COUNTDOWN + 5000);
  await guest.sendFrame("PAUSE", { id: 3, g: 1, rev: 2 });
  assert.equal(guest.frames.at(-1).reason, "forbidden");
  await status(guest, 4, "watching");
  assert.equal(guest.frames.at(-1).reason, "forbidden");
  await ready(guest, 5);
  assert.deepEqual(rows(h.ws)[1].slice(2), ["catching", true, true]);
  await status(guest, 6, "buffering");
  assert.equal(guest.frames.at(-1).reason, "stale");
  assert.deepEqual(h.ws.last("STATE"), anchor);
  await status(guest, 7, "watching");
  assert.equal(rows(h.ws)[1][2], "watching");
});

for (const during of [false, true]) test("guest file failure " + (during ? "during" : "before") + " a jump releases the host", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN);
  if (!during) await status(guest, 3, "loading");
  await h.ws.sendFrame("SEEK", { id: 2, g: 1, rev: 2, term: 1, media: 5000 });
  await status(h.ws, 3, "buffered");
  if (during) {
    assert.equal(h.ws.last("STATE").mode, "hold");
    await status(guest, 3, "loading");
  }
  assert.deepEqual(rows(h.ws)[1].slice(2), ["loading", false, true]);
  assert.equal(h.ws.last("STATE").mode, "running");
  assert.equal(h.ws.last("STATE").at, Date.now() + 500);
});

test("a source check mid-film stops nobody, during a host jump it is waited for with both landings", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 10343);
  const running = guest.last("STATE");
  await status(h.ws, 2, "checking");
  assert.deepEqual(guest.last("STATE"), running);
  assert.deepEqual(rows(guest)[0].slice(2), ["checking", false, true]);
  await status(h.ws, 3, "fileReady");
  assert.deepEqual(guest.last("STATE"), running);
  assert.deepEqual(rows(guest)[0].slice(2), ["catching", true, true]);
  await h.ws.sendFrame("SEEK", { id: 4, g: 1, rev: 2, term: 1, media: 10343 });
  const anchor = guest.last("STATE");
  assert.equal(anchor.mode, "hold");
  assert.equal(anchor.until, Date.now() + 15000);
  await status(h.ws, 5, "checking");
  await status(guest, 3, "buffered");
  assert.deepEqual(guest.last("STATE"), anchor);
  w.tick(9806);
  guest.object.restart();
  await status(h.ws, 6, "fileReady");
  assert.deepEqual(guest.last("STATE"), anchor);
  await status(h.ws, 7, "buffered");
  // The guest landed 9.8 s ago. It must answer again before the start is scheduled.
  assert.deepEqual(guest.last("STATE"), { ...anchor, rev: anchor.rev + 1, at: Date.now(), cause: "continue" });
  await status(guest, 4, "buffered");
  await status(h.ws, 8, "buffered");
  assert.equal(guest.last("STATE").mode, "running");
  assert.equal(guest.last("STATE").media, 10343);
  assert.equal(h.ws.last("STATE").at, Date.now() + 500);
  assert.deepEqual(guest.last("STATE"), h.ws.last("STATE"));
});

test("Pause, a coalesced host seek and immediate Play fit the same second", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN);
  await h.ws.sendFrame("PAUSE", { id: 2, g: 1, rev: 2 });
  await h.ws.sendFrame("SEEK", { id: 3, g: 1, rev: 3, term: 1, media: 12345 });
  await h.ws.sendFrame("PLAY", { id: 4, g: 1, rev: 4 });
  assert.equal(guest.last("STATE").mode, "hold");
  await status(h.ws, 5, "buffered");
  assert.equal(guest.last("STATE").mode, "hold");
  await status(guest, 3, "buffered");
  assert.deepEqual(h.ws.last("STATE"), guest.last("STATE"));
  assert.equal(guest.last("STATE").media, 12345);
  assert.equal(guest.last("STATE").at, Date.now() + 500);
});

test("an included catching guest gets the same bounded landing window", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN);
  await status(guest, 3, "catching");
  assert.deepEqual(rows(h.ws)[1].slice(2), ["catching", true, true]);
  await h.ws.sendFrame("SEEK", { id: 2, g: 1, rev: 2, term: 1, media: 5000 });
  assert.equal(h.ws.last("STATE").mode, "hold");
  await status(h.ws, 3, "buffered");
  assert.equal(h.ws.last("STATE").mode, "hold");
  w.tick(15000);
  await h.ws.object.instance.alarm();
  assert.equal(h.ws.last("STATE").mode, "running");
  assert.ok(h.ws.last("STATE").at - Date.now() <= 1500);
  await status(guest, 4, "watching");
  assert.deepEqual(rows(h.ws)[1].slice(2), ["watching", true, true]);
});

test("late arrival at cutoff needs a current Ready and catches up at the paused position", async t => {
  const { w, h } = await screening(t);
  w.tick(COUNTDOWN);
  const late = await add(w, h);
  await status(late, 1, "fileReady");
  w.tick(4567);
  await h.ws.sendFrame("PAUSE", { id: 2, g: 1, rev: 2 });
  await ready(late, 2, true, 2);
  assert.equal(late.frames.at(-1).reason, "stale");
  assert.equal(rows(late)[2][4], false);
  await ready(late, 3);
  assert.deepEqual(rows(h.ws)[2].slice(2), ["catching", true, true]);
  assert.equal(late.last("STATE").mode, "paused");
  assert.equal(late.last("STATE").media, 4567);
});

for (const change of ["disconnect", "leave", "remove", "file loss", "Not Ready", "host cancel"]) {
  test("one millisecond before start cancels on " + change + " and clears inclusion", async t => {
    const { w, h, guest } = await screening(t);
    w.tick(COUNTDOWN - 1);
    switch (change) {
      case "disconnect": await guest.lose(); break;
      case "leave": await guest.sendFrame("LEAVE", { id: 3 }); break;
      case "remove": await h.ws.sendFrame("REMOVE", { id: 2, term: 1, member: 2 }); break;
      case "file loss": await status(guest, 3, "loading", 1); break;
      case "Not Ready": await ready(guest, 3, false, 1); break;
      case "host cancel": await h.ws.sendFrame("CANCEL_START", { id: 2, g: 1, rev: 2, term: 1 }); break;
    }
    const s = h.ws.last("STATE");
    assert.equal(s.mode, "lobby");
    assert.equal(s.cause, "cancelStart");
    assert.equal(s.at, 0);
    assert.ok(rows(h.ws).every(m => !m[4]));
    w.tick(3000);
    if (change === "disconnect") {
      const back = await w.attach(await w.resume(h, guest));
      await status(back, 3, "fileReady");
      assert.deepEqual(rows(back)[1].slice(2), ["fileReady", false, false]);
      await start(h.ws, 2);
      assert.equal(h.ws.frames.at(-1).reason, "stale");
      await ready(back, 4);
      assert.equal(rows(back)[1][3], true);
    }
    if (change === "leave" || change === "remove") {
      await start(h.ws, 3, [2]);
      assert.equal(h.ws.frames.at(-1).reason, "stale");
    }
    const until = change === "disconnect" ? Date.now() + 600000 : s.until;
    assert.deepEqual(h.ws.last("STATE"), { ...s, until });
  });
}

test("a TV arriving during the countdown leaves the start alone and joins the film late", async t => {
  const { w, h, guest } = await screening(t);
  const start = h.ws.last("STATE");
  w.tick(5000);
  const late = await add(w, h);
  assert.deepEqual(h.ws.last("STATE"), start, "the countdown goes on");
  assert.deepEqual(late.last("STATE"), start);
  assert.deepEqual(rows(h.ws).map(m => m[4]), [true, true, false]);
  await status(late, 1, "checking", 1);
  await status(late, 2, "fileReady", 1);
  assert.deepEqual(h.ws.last("STATE"), start, "nor does its file check stop it");
  assert.deepEqual(rows(h.ws)[2].slice(2), ["fileReady", false, false]);
  w.tick(COUNTDOWN - 5000 + 2000);
  await ready(late, 3);
  assert.deepEqual(rows(h.ws)[2].slice(2), ["catching", true, true]);
  assert.deepEqual(h.ws.last("STATE"), start, "and it catches up without stopping anyone");
  await status(late, 4, "watching");
  assert.equal(rows(guest)[2][2], "watching");
});

test("a guest the host started without is refused Ready during the countdown and joins the film late", async t => {
  const w = world(t), h = await w.host(), guest = await add(w, h);
  await status(guest, 1, "fileReady");
  await start(h.ws, 1, [2]);
  const anchor = h.ws.last("STATE");
  w.tick(2000);
  await ready(guest, 2);
  assert.equal(guest.frames.at(-1).reason, "forbidden");
  assert.deepEqual(h.ws.last("STATE"), anchor, "the countdown goes on");
  assert.deepEqual(rows(h.ws)[1].slice(2), ["fileReady", false, false]);
  w.tick(COUNTDOWN);
  await ready(guest, 3);
  assert.deepEqual(rows(h.ws)[1].slice(2), ["catching", true, true]);
  assert.deepEqual(h.ws.last("STATE"), anchor);
});

// Review of fix 15: a guest opened the invite 5 s into the countdown, pressed Back, and the
// countdown snapped back to the lobby for the host and the other guest.
for (const change of ["leave", "disconnect", "remove", "the end of its grace"]) {
  for (const how of ["arrived during the countdown", "was left out of the start"]) {
    if (change === "the end of its grace" && how === "arrived during the countdown") continue; // 30 s outlast 10
    test("a TV that " + how + " changes nobody's start by " + change, async t => {
      const w = world(t), h = await w.host(), guest = await add(w, h);
      await status(guest, 1, "fileReady");
      await ready(guest, 2);
      let other;
      if (how === "was left out of the start") {
        other = await add(w, h);
        if (change === "the end of its grace") {
          await other.lose();
          w.tick(21000); // its 30 s run out 9 s into the countdown
        }
        await start(h.ws, 1, [3]);
        w.tick(1000);
      } else {
        await start(h.ws, 1);
        w.tick(1000);
        other = await add(w, h);
      }
      const anchor = h.ws.last("STATE");
      assert.equal(anchor.cause, "start");
      assert.deepEqual(rows(h.ws).map(m => m[4]), [true, true, false]);
      switch (change) { // every one of these cancelled the start of the two TVs in it
        case "leave": await other.sendFrame("LEAVE", { id: 1 }); break;
        case "disconnect": await other.lose(); break;
        case "remove": await h.ws.sendFrame("REMOVE", { id: 2, term: 1, member: 3 }); break;
        case "the end of its grace":
          w.tick(8500);
          await h.ws.object.instance.alarm();
          w.tick(-8500);
      }
      assert.equal(rows(h.ws).length, change === "disconnect" ? 3 : 2);
      w.tick(COUNTDOWN - 1001);
      assert.deepEqual(h.ws.last("STATE"), anchor, "the countdown goes on");
      w.tick(1);
      await status(guest, 3, "watching");
      assert.deepEqual(h.ws.last("STATE"), anchor);
      assert.deepEqual(rows(h.ws).slice(0, 2).map(m => m.slice(2)), [["fileReady", true, true], ["watching", true, true]]);
    });
  }
}

test("waiting fileReady in flight across Start permits late Ready without another report", async t => {
  const w = world(t), h = await w.host(), guest = await add(w, h);
  await status(guest, 1, "checking");
  await start(h.ws, 1, [2]);
  await status(guest, 2, "fileReady", 1);
  assert.deepEqual(rows(h.ws)[1].slice(2), ["fileReady", false, false]);
  w.tick(COUNTDOWN + 100);
  await ready(guest, 3);
  assert.deepEqual(rows(h.ws)[1].slice(2), ["catching", true, true]);
  assert.equal(h.ws.last("STATE").rev, 2);
});

test("Cancel at the exact anchor is stale and cannot pause playback", async t => {
  const { w, h } = await screening(t);
  w.tick(COUNTDOWN);
  await h.ws.sendFrame("CANCEL_START", { id: 2, g: 1, rev: 2, term: 1 });
  assert.equal(h.ws.frames.at(-1).reason, "stale");
  assert.equal(h.ws.last("STATE").mode, "running");
  assert.equal(h.ws.last("STATE").at, Date.now());
});

test("excluded guest rechecking during countdown does not cancel or gain inclusion", async t => {
  const w = world(t), h = await w.host(), guest = await add(w, h);
  await status(guest, 1, "fileReady");
  await start(h.ws, 1, [2]);
  const anchor = h.ws.last("STATE");
  w.tick(1000);
  await status(guest, 2, "checking");
  assert.deepEqual(h.ws.last("STATE"), anchor);
  assert.deepEqual(rows(h.ws)[1].slice(2), ["checking", false, false]);
  await status(guest, 3, "fileReady", 3);
  assert.equal(guest.frames.at(-1).reason, "stale");
  await ready(guest, 4);
  assert.equal(guest.frames.at(-1).reason, "forbidden");
});


test("only the missing seat becomes Catching Up on the alarm, even after object sleep", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  await h.ws.sendFrame("SEEK", { id: 2, g: 1, rev: 2, term: 1, media: 8500 });
  await status(guest, 3, "buffered");
  h.ws.object.restart();
  w.tick(14999);
  await h.ws.object.instance.alarm();
  assert.equal(guest.last("STATE").mode, "hold");
  w.tick(1);
  await h.ws.object.instance.alarm();
  assert.equal(guest.last("STATE").at, Date.now() + 500);
  assert.deepEqual(rows(guest).map(m => m[2]), ["catching", "fileReady"]);
  assert.deepEqual(guest.last("STATE"), h.ws.last("STATE"));
});

for (const loss of ["disconnect", "leave"]) test(loss + " during recheck releases the other landed TV", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  await h.ws.sendFrame("SEEK", { id: 2, g: 1, rev: 2, term: 1, media: 8500 });
  await status(guest, 3, "checking");
  await status(h.ws, 3, "buffered");
  assert.equal(h.ws.last("STATE").mode, "hold");
  if (loss === "disconnect") await guest.lose();
  else await guest.sendFrame("LEAVE", { id: 4 });
  assert.equal(h.ws.last("STATE").at, Date.now() + 500);
  assert.equal(h.ws.last("STATE").mode, "running");
});

test("a paused guest rebind waits for Play and a fresh landing", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  await h.ws.sendFrame("PAUSE", { id: 2, g: 1, rev: 2 });
  const back = await w.attach(await w.resume(h, guest));
  assert.equal(back.last("STATE").mode, "paused");
  await h.ws.sendFrame("PLAY", { id: 3, g: 1, rev: 3 });
  await status(h.ws, 4, "buffered");
  await status(back, 3, "fileReady");
  assert.equal(back.last("STATE").mode, "hold");
  await status(back, 4, "buffered");
  assert.equal(h.ws.last("STATE").mode, "running");
  assert.equal(h.ws.last("STATE").at, Date.now() + 500);
});

test("two settled targets in the same second cannot throttle the host's Play", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  await h.ws.sendFrame("PAUSE", { id: 2, g: 1, rev: 2 });
  await h.ws.sendFrame("SEEK", { id: 3, g: 1, rev: 3, term: 1, media: 15000 });
  w.tick(600);
  await h.ws.sendFrame("SEEK", { id: 4, g: 1, rev: 4, term: 1, media: 5000 });
  await h.ws.sendFrame("PLAY", { id: 5, g: 1, rev: 5 });
  assert.deepEqual(guest.frames.filter(f => f.type === "STATE").slice(-2).map(f => [f.mode, f.media]),
    [["paused", 5000], ["hold", 5000]]);
  await status(h.ws, 6, "buffered");
  w.tick(12421);
  const hold = guest.last("STATE");
  assert.equal(hold.mode, "hold");
  await status(guest, 3, "buffered");
  assert.deepEqual(guest.last("STATE"), { ...hold, rev: hold.rev + 1, at: Date.now(), cause: "continue", actor: 1 });
  await status(h.ws, 7, "buffered");
  await status(guest, 4, "buffered");
  assert.equal(guest.last("STATE").at, Date.now() + 500);
  assert.deepEqual(h.ws.last("STATE"), guest.last("STATE"));
});
