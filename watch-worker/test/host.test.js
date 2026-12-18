import test from "node:test";
import assert from "node:assert/strict";
import { screening, world } from "../test-support/world.js";
import { COUNTDOWN } from "../src/reduce.js";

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
  assert.equal((await w.socket(grant)).reason, "expired");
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
  const pending = await w.socket(grant);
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
  w.tick(30000);
  assert.equal((await w.join(h.code)).reason, "expired");
});

test("a lone host can resume before 30 s, voluntary last exit is terminal", async t => {
  const w = world(t), h = await w.host();
  await h.ws.lose();
  assert.equal(h.ws.object.ctx.storage.getAlarm(), Date.now() + 30000);
  w.tick(10000);
  h.ws.object.restart();
  w.tick(19999);
  const back = await w.attach(await w.resume(h, h.ws));
  assert.equal(back.object.db.get("entry").live.grace, 0);
  assert.equal(back.last("HOST").member, 1);
  assert.equal(back.last("HOST").term, 2);
  assert.deepEqual(back.last("TITLE"), h.ws.last("TITLE"));
  await back.sendFrame("LEAVE", { id: 1 });
  assert.equal(back.last("CLOSED").reason, "left");
  assert.equal((await w.join(h.code)).reason, "expired");
});

test("shared drop holds the running room, guest may return first without restarting grace", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  const anchor = guest.last("STATE"), deadline = Date.now() + 30000;
  await h.ws.lose();
  await guest.lose();
  const saved = guest.object.db.get("entry");
  assert.equal(saved.live.members.length, 2);
  assert.ok(saved.live.members.every(m => m.lost === deadline));
  for (const ws of [h.ws, guest]) assert.ok(!JSON.stringify(saved).includes(ws.last("WELCOME").resume));
  guest.object.restart();
  w.tick(20000);
  const first = await w.attach(await w.resume(h, guest));
  assert.equal(first.object.db.get("entry").live.grace, deadline);
  assert.equal(first.last("HOST").until, deadline);
  const hold = first.last("STATE");
  assert.equal(hold.mode, "hold");
  assert.equal(hold.media, Date.now() - anchor.at);
  assert.equal(hold.until, Date.now() + 15000);
  assert.equal(first.last("PEOPLE").members[1][3], false);
  w.tick(9999);
  const host = await w.attach(await w.resume(h, h.ws));
  assert.equal(first.last("HOST").member, 1);
  assert.deepEqual(host.last("STATE"), hold);
});

test("unloaded hold expires at the deadline without a connected successor", async t => {
  const w = world(t), h = await w.host();
  await h.ws.lose();
  h.ws.object.restart();
  w.tick(30000);
  assert.equal((await w.resume(h, h.ws)).reason, "expired");
  assert.equal(h.ws.object.db.size, 0);
  const next = await w.host(), guest = await w.attach(await w.join(next.code), { name: "Jo" });
  await next.ws.lose();
  w.tick(5000);
  await guest.lose();
  guest.object.restart();
  w.tick(25000);
  await guest.object.instance.alarm();
  assert.equal(guest.object.db.size, 0);
  assert.equal((await w.resume(next, guest)).reason, "expired");
  assert.equal((await w.join(next.code)).reason, "expired");
});

test("loss during countdown cancels, after cutoff election preserves the running anchor", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN - 1);
  await h.ws.lose();
  assert.equal(guest.last("STATE").cause, "cancelStart");
  assert.equal(guest.last("STATE").at, 0);
  assert.equal(guest.last("STATE").rev, 3);
  assert.ok(guest.last("PEOPLE").members.every(row => !row[4]));
  const back = await w.attach(await w.resume(h, h.ws));
  await back.sendFrame("STATUS", { id: 2, g: 1, rev: 3, phase: "fileReady", rtt: 40 });
  await back.sendFrame("START", { id: 3, g: 1, rev: 3, term: 2, seq: back.last("PEOPLE").seq, exclude: [] });
  const running = guest.last("STATE");
  assert.equal(running.mode, "running");
  w.tick(COUNTDOWN);
  await guest.sendFrame("PING", { a: 1, rev: 4 });
  await back.lose();
  w.tick(30000);
  guest.object.restart();
  await guest.object.instance.alarm();
  assert.equal(guest.last("HOST").term, 3);
  assert.deepEqual(guest.last("STATE"), running);
});

test("participant can pause and resume in grace, paused election rejects old-term seeks", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  await guest.sendFrame("PING", { a: 1, rev: 2 }); // a heartbeat after the countdown keeps the guest heard
  await h.ws.sendFrame("LEAVE", { id: 2 });
  await guest.sendFrame("PAUSE", { id: 3, g: 1, rev: 2 });
  assert.equal(guest.last("STATE").media, 1000);
  await guest.sendFrame("PLAY", { id: 4, g: 1, rev: 3 });
  assert.equal(guest.last("STATE").mode, "hold");
  await guest.sendFrame("STATUS", { id: 5, g: 1, rev: 4, phase: "buffered", rtt: 20 });
  assert.equal(guest.last("STATE").mode, "running");
  w.tick(1000);
  await guest.sendFrame("SEEK", { id: 6, g: 1, rev: 5, term: 1, media: 9000 });
  assert.equal(guest.last("ERROR").reason, "forbidden");
  await guest.sendFrame("PAUSE", { id: 7, g: 1, rev: 5 });
  const paused = guest.last("STATE");
  assert.equal(paused.mode, "paused");
  w.tick(29000);
  await guest.sendFrame("SEEK", { id: 8, g: 1, rev: 6, term: 1, media: 9000 });
  assert.equal(guest.last("ERROR").reason, "stale");
  assert.deepEqual(guest.last("STATE"), paused);
  await guest.sendFrame("SEEK", { id: 9, g: 1, rev: 6, term: 2, media: 9000 });
  assert.equal(guest.last("STATE").media, 9000);
  assert.equal(guest.last("STATE").mode, "paused");
});

test("vacancy keeps a seek deadline and schedules even if the remaining TV is late", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  await h.ws.sendFrame("SEEK", { id: 2, g: 1, rev: 2, term: 1, media: 9000 });
  const hold = guest.last("STATE");
  assert.equal(hold.mode, "hold");
  w.tick(900);
  await h.ws.lose();
  assert.deepEqual(guest.last("STATE"), hold);
  guest.object.restart();
  w.tick(14100);
  await guest.object.instance.alarm();
  assert.equal(guest.last("STATE").mode, "running");
  assert.ok(guest.last("STATE").at > Date.now());
  assert.equal(guest.last("STATE").media, 9000);
  assert.equal(guest.last("HOST").member, 0);
});

test("waiting successor cannot take transport authority from an active participant", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN);
  await guest.sendFrame("PING", { a: 1, rev: 2 }); // a heartbeat after the countdown keeps the guest heard
  const active = await w.attach(await w.join(h.code), { name: "Late" });
  await active.sendFrame("STATUS", { id: 1, g: 1, rev: 2, phase: "fileReady", rtt: 10 });
  await active.sendFrame("READY", { id: 2, g: 1, rev: 2, value: true });
  await guest.sendFrame("STATUS", { id: 3, g: 1, rev: 2, phase: "loading", rtt: 0 });
  await h.ws.lose();
  w.tick(30000);
  await guest.sendFrame("SEEK", { id: 4, g: 1, rev: 2, term: 2, media: 8000 });
  assert.equal(guest.last("HOST").member, 2);
  assert.equal(guest.last("ERROR").reason, "forbidden");
  await active.sendFrame("PAUSE", { id: 3, g: 1, rev: 2 });
  assert.equal(guest.last("STATE").mode, "paused");
});

test("election during a stall retains the deadline and only the new term can Continue", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN);
  await guest.sendFrame("PING", { a: 1, rev: 2 }); // a heartbeat after the countdown keeps the guest heard
  const late = await w.attach(await w.join(h.code), { name: "Late" });
  await late.sendFrame("STATUS", { id: 1, g: 1, rev: 2, phase: "fileReady", rtt: 40 });
  await late.sendFrame("READY", { id: 2, g: 1, rev: 2, value: true });
  await late.sendFrame("STATUS", { id: 3, g: 1, rev: 2, phase: "watching", rtt: 40 });
  await h.ws.lose();
  w.tick(25000);
  await late.sendFrame("STATUS", { id: 4, g: 1, rev: 2, phase: "buffering", rtt: 40 });
  await guest.sendFrame("STATUS", { id: 3, g: 1, rev: 3, phase: "buffered", rtt: 40 });
  const hold = guest.last("STATE");
  assert.equal(hold.mode, "hold");
  w.tick(5000);
  await guest.sendFrame("CONTINUE", { id: 4, g: 1, rev: 3, term: 1 });
  assert.equal(guest.last("ERROR").reason, "stale");
  assert.deepEqual(late.last("STATE"), hold);
  await guest.sendFrame("CONTINUE", { id: 5, g: 1, rev: 3, term: 2 });
  assert.equal(late.last("STATE").cause, "continue");
  assert.equal(late.last("STATE").actor, 2);
  assert.equal(late.last("STATE").at, Date.now() + 500);
});

test("host live replacement changes term without moving anchor and requires recheck before pause", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  const back = await w.attach(await w.resume(h, h.ws));
  assert.equal(h.ws.last("CLOSED").reason, "replaced");
  assert.equal(back.last("HOST").term, 2);
  // The guest is not stopped for the host's return.
  assert.equal(guest.last("STATE").mode, "running");
  assert.equal(guest.last("STATE").rev, 2);
  await back.sendFrame("PAUSE", { id: 2, g: 1, rev: 2 });
  assert.equal(back.last("ERROR").reason, "forbidden");
  await back.sendFrame("STATUS", { id: 3, g: 1, rev: 2, phase: "fileReady", rtt: 10 });
  assert.equal(guest.last("PEOPLE").members[0][2], "catching");
  await back.sendFrame("PAUSE", { id: 4, g: 1, rev: 2 });
  assert.equal(guest.last("STATE").mode, "paused");
  assert.equal(guest.last("STATE").media, 1000);
});

test("late withdrawal cannot pause a movie, and voluntary exit wins even with a reused id", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 3000);
  await guest.sendFrame("READY", { id: 3, g: 1, rev: 2, value: false });
  assert.equal(guest.last("ERROR").reason, "stale");
  assert.equal(h.ws.last("STATE").mode, "running");
  await h.ws.sendFrame("LEAVE", { id: 1 });
  assert.equal(h.ws.last("CLOSED").reason, "left");
  assert.equal(guest.last("HOST").until, Date.now() + 30000);
  assert.equal(guest.last("PEOPLE").members.length, 1);
});
