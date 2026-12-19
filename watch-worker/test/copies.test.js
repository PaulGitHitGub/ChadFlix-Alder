import test from "node:test";
import assert from "node:assert/strict";
import { title, world } from "../test-support/world.js";
import { parse } from "../src/wire.js";
import { COUNTDOWN } from "../src/reduce.js";

// Level 5: a guest in the lobby tells the host's TV which cuts it can play, so the host can pick the copy most of the
// room can watch. Only a level 5 host hears them, nobody else ever does.
const cuts = [[7200000, 23976, 2], [7260000, 25000, 1]];
const copies = (ws, id, list = cuts, g = 1) => ws.sendFrame("COPIES", { id, g, copies: list });
const heard = ws => ws.frames.filter(m => m.type === "COPIES");
const reason = ws => ws.frames.at(-1).reason;

async function lobbyOf(t, levels) {
  const w = world(t), open = await w.create();
  const host = await w.attach(open, { name: "Alex", ...title(), ...(levels[0] && { level: levels[0] }) });
  const guests = [];
  for (const [i, level] of levels.slice(1).entries())
    guests.push(await w.attach(await w.join(host.last("INVITATION").code), { name: "Jo" + i, ...(level && { level }) }));
  return { w, open, host, guests };
}

test("COPIES carries up to five distinct cuts, each a length, a frame rate and a fit", () => {
  const input = list => parse(JSON.stringify({ v: 1, type: "COPIES", id: 3, g: 1, copies: list }), "command").type;
  assert.equal(input([]), "COPIES");
  assert.equal(input(cuts), "COPIES");
  assert.equal(input([[1, 1, 0], [2, 1, 1], [3, 1, 2], [4, 1, 0], [5, 1, 0]]), "COPIES");
  assert.equal(input([[1, 1, 0], [2, 1, 1], [3, 1, 2], [4, 1, 0], [5, 1, 0], [6, 1, 0]]), "ERROR", "six");
  for (const fit of [3, -1, "2", null, true, 1.5]) assert.equal(input([[7200000, 23976, fit]]), "ERROR");
  for (const bad of [[0, 23976, 2], [21600001, 23976, 2], [7200000, 0, 2], [7200000, 1000001, 2], [7200000, 23976],
    [7200000, 23976, 2, 0], "7200000", null, {}]) assert.equal(input([bad]), "ERROR");
  assert.equal(input([[7200000, 23976, 2], [7200000, 23976, 0]]), "ERROR", "the same cut twice");
  assert.equal(input("nope"), "ERROR");
  const extra = JSON.stringify({ v: 1, type: "COPIES", id: 3, g: 1, copies: cuts, rev: 1 });
  assert.equal(parse(extra, "command").type, "ERROR");
  assert.equal(parse(JSON.stringify({ v: 1, type: "COPIES", id: 3, g: 1 }), "command").type, "ERROR");
});

test("a level 5 guest's cuts reach a level 5 host alone, and never PEOPLE or a snapshot", async t => {
  const { host, guests: [guest, other] } = await lobbyOf(t, [5, 5, 5]);
  const before = other.frames.length;
  await copies(guest, 1);
  assert.equal(guest.last("ACK").id, 1);
  assert.deepEqual(heard(host), [{ v: 1, type: "COPIES", member: 2, g: 1, copies: cuts }]);
  assert.equal(other.frames.length, before, "another guest hears nothing");
  await other.sendFrame("SNAPSHOT", { id: 1, g: 1, rev: 1 });
  await host.sendFrame("SNAPSHOT", { id: 1, g: 1, rev: 1 });
  for (const ws of [host, other]) {
    assert.ok(!JSON.stringify(ws.last("PEOPLE")).includes("7260000"));
    assert.deepEqual(ws.last("PEOPLE").members[1], [2, "Jo0", "joined", false, false]);
  }
  assert.equal(heard(other).length, 0);
});

test("only a level 5 guest may send, and an older host or one in its handover takes none", async t => {
  const { w, host, guests: [old, guest] } = await lobbyOf(t, [5, 4, 5]);
  await copies(old, 1);
  assert.equal(reason(old), "forbidden", "a level 4 seat");
  await copies(host, 1, []);
  assert.equal(reason(host), "forbidden", "the host itself");
  assert.equal(heard(host).length, 0);
  await host.lose();
  await copies(guest, 1);
  assert.equal(reason(guest), "unavailable", "no host during the handover");
  w.tick(1000);
  await copies(guest, 2, cuts.slice(0, 1));
  assert.equal(reason(guest), "unavailable");
});

test("a level 4 host takes no cuts: it would drop its seat for the frame", async t => {
  const { host, guests: [guest] } = await lobbyOf(t, [4, 5]);
  await copies(guest, 1);
  assert.equal(reason(guest), "unavailable");
  assert.equal(heard(host).length, 0);
});

test("only in the lobby and for the film now: a countdown, a film or an old generation is stale", async t => {
  const { w, host, guests: [guest] } = await lobbyOf(t, [5, 5]);
  await copies(guest, 1, cuts, 2);
  assert.equal(reason(guest), "stale", "a generation that is not here yet");
  await guest.sendFrame("STATUS", { id: 2, g: 1, rev: 1, phase: "fileReady", rtt: 40 });
  await guest.sendFrame("READY", { id: 3, g: 1, rev: 1, value: true });
  await host.sendFrame("START", { id: 1, g: 1, rev: 1, term: 1, seq: host.last("PEOPLE").seq, exclude: [] });
  w.tick(1000);
  await copies(guest, 4);
  assert.equal(reason(guest), "stale", "the countdown");
  w.tick(COUNTDOWN + 1000);
  await copies(guest, 5);
  assert.equal(reason(guest), "stale", "the film");
  assert.equal(heard(host).length, 0);
});

test("one a second and four a film for each guest, and a new film starts over with none kept", async t => {
  const { w, host, guests: [guest] } = await lobbyOf(t, [5, 5]);
  await copies(guest, 1);
  await copies(guest, 2);
  assert.equal(reason(guest), "throttled", "one a second");
  for (let id = 3; id <= 5; id++) {
    w.tick(1000);
    await copies(guest, id);
    assert.equal(guest.last("ACK").id, id);
  }
  w.tick(1000);
  await copies(guest, 6);
  assert.equal(reason(guest), "throttled", "four for this film");
  assert.equal(heard(host).length, 4);

  // The host takes another copy: the cuts heard for the old one are gone, and the guest may report again.
  await host.sendFrame("SET_TITLE", { id: 1, g: 1, rev: 1, term: 1, ...title(), duration: 7260000, fpsMilli: 25000 });
  assert.equal(host.last("TITLE").g, 2);
  const seat = host.object.instance.live.members.find(m => m.number === 2);
  assert.equal(seat.copies, undefined);
  w.tick(1000);
  await copies(guest, 7, cuts, 1);
  assert.equal(reason(guest), "stale");
  w.tick(1000);
  await copies(guest, 8, cuts, 2);
  assert.equal(guest.last("ACK").id, 8);
  assert.deepEqual(heard(host).at(-1), { v: 1, type: "COPIES", member: 2, g: 2, copies: cuts });
});

test("a returning host and a guest made host hear the cuts again, kept across the room's sleep", async t => {
  const { w, open, host, guests: [first, second] } = await lobbyOf(t, [5, 5, 5]);
  await copies(first, 1);
  await copies(second, 1, cuts.slice(1));
  host.object.restart();
  const back = await w.attach(await w.resume(open, host), { level: 5 });
  assert.deepEqual(heard(back).map(m => m.member), [2, 3], "the host's own return");
  const last = back.frames.findLastIndex(m => m.type === "STATE");
  assert.ok(back.frames.findIndex(m => m.type === "COPIES") > last, "after HOST, PEOPLE and STATE");

  await back.sendFrame("LEAVE", { id: 1 });
  w.tick(30000);
  await first.object.instance.alarm();
  assert.equal(first.last("HOST").member, 2);
  assert.deepEqual(heard(first), [{ v: 1, type: "COPIES", member: 3, g: 1, copies: cuts.slice(1) }],
    "the new host hears the others, not its own");
});

test("a level 4 TV made host hears no cuts, and a guest that leaves takes its cuts along", async t => {
  const { w, host, guests: [older, guest] } = await lobbyOf(t, [5, 4, 5]);
  await copies(guest, 1);
  await guest.sendFrame("LEAVE", { id: 2 });
  assert.equal(host.object.instance.live.members.some(m => m.copies), false);
  const again = await w.attach(await w.join(host.last("INVITATION").code), { name: "Sam", level: 5 });
  await copies(again, 1);
  await host.sendFrame("LEAVE", { id: 1 });
  w.tick(30000);
  await older.object.instance.alarm();
  assert.equal(older.last("HOST").member, 2);
  assert.equal(heard(older).length, 0, "it would drop its seat for the frame");
  w.tick(1000);
  await copies(again, 2);
  assert.equal(reason(again), "unavailable");
});
