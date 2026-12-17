import test from "node:test";
import assert from "node:assert/strict";
import { screening, title, world } from "../test-support/world.js";
import { frame, LIFE, parse } from "../src/wire.js";

const draft = async (id, overrides) => ({ id, g: 1, rev: 1, term: 1, ...await title(), ...overrides });

test("same-movie replacement resets checks, fences stale Ready and keeps command IDs and pending joins", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Sam" });
  const pending = await w.join(h.code);
  await guest.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "fileReady", rtt: 50 });
  await guest.sendFrame("READY", { id: 2, g: 1, rev: 1, value: true });
  assert.equal(guest.last("PEOPLE").members[1][3], true);
  w.tick(1000);
  const replace = await draft(1);
  await h.ws.sendFrame("SET_TITLE", replace);
  assert.deepEqual(guest.frames.slice(-4).map(m => m.type), ["TITLE", "HOST", "PEOPLE", "STATE"]);
  assert.equal(guest.last("TITLE").check, replace.check);
  assert.equal(guest.last("TITLE").g, 2);
  assert.deepEqual(guest.last("PEOPLE").members, [[1, "Alex", "fileReady", true, false],
    [2, "Sam", "joined", false, false]]);
  const people = guest.last("PEOPLE");
  await guest.sendFrame("READY", { id: 3, g: 1, rev: 1, value: true });
  assert.equal(guest.last("ERROR").reason, "stale");
  await guest.sendFrame("STATUS", { id: 4, g: 1, rev: 1, phase: "fileReady", rtt: 40 });
  assert.equal(guest.last("ERROR").reason, "stale");
  await guest.sendFrame("READY", { id: 5, g: 2, rev: 2, value: true });
  assert.equal(guest.last("ERROR").reason, "forbidden");
  assert.deepEqual(guest.last("PEOPLE"), people);
  await h.ws.sendFrame("SET_TITLE", replace);
  assert.equal(h.ws.last("TITLE").g, 2);
  const late = await w.attach(pending, { name: "Jo" });
  assert.deepEqual(late.last("TITLE"), guest.last("TITLE"));
  assert.equal(late.last("WELCOME").until, h.ws.last("WELCOME").until);
  await guest.sendFrame("PING", { a: 1, rev: 1 });
  assert.equal(guest.last("PONG").rev, 2);
  const back = await w.attach(await w.resume(h, guest));
  assert.equal(back.last("WELCOME").nextId, 6);
});

test("guest, wrong movie, stale revision, term, generation, reused check and oversized runtime leave idle intact", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Jo" });
  const original = guest.last("TITLE"), state = guest.last("STATE");
  await guest.sendFrame("SET_TITLE", await draft(1));
  assert.equal(guest.last("ERROR").reason, "forbidden");
  let id = 0;
  for (const [fields, reason] of [[{ movie: "tt7654321" }, "forbidden"], [{ rev: 2 }, "stale"],
    [{ term: 2 }, "stale"], [{ g: 2 }, "stale"], [{ salt: original.salt }, "invalid"],
    [{ check: original.check }, "invalid"], [{ duration: LIFE - 3000 }, "tooLong"]]) {
    w.tick(1000);
    await h.ws.sendFrame("SET_TITLE", await draft(++id, fields));
    assert.equal(h.ws.frames.at(-1).reason, reason);
  }
  await h.ws.sendFrame("SNAPSHOT", { id: ++id, g: 1, rev: 1 });
  assert.deepEqual(h.ws.last("TITLE"), original);
  assert.deepEqual(h.ws.last("STATE"), state);
});

test("projected finish wins before picker command, new movie returns every seat to a fresh lobby", async t => {
  const { w, h, guest } = await screening(t, 12000);
  w.tick(4000);
  await h.ws.sendFrame("SET_TITLE", await draft(2, { rev: 2 }));
  assert.equal(h.ws.last("ERROR").reason, "stale");
  await guest.sendFrame("STATUS", { id: 3, g: 1, rev: 2, phase: "finished", rtt: 10 });
  assert.equal(guest.last("ERROR").reason, "forbidden");
  await h.ws.sendFrame("STATUS", { id: 3, g: 1, rev: 2, phase: "finished", rtt: 10 });
  assert.equal(h.ws.last("ERROR").reason, "invalid");
  w.tick(11000);
  guest.object.restart();
  await h.ws.sendFrame("SET_TITLE", await draft(4, { rev: 2, movie: "tt7654321" }));
  assert.equal(h.ws.last("ERROR").reason, "stale");
  assert.equal(guest.last("STATE").mode, "finished");
  assert.equal(guest.last("STATE").until, Date.now() + 600000);
  const late = await w.attach(await w.join(h.code), { name: "Late" });
  assert.equal(late.last("STATE").mode, "finished");
  await guest.lose();
  const resume = await w.resume(h, guest);
  w.tick(1000);
  await h.ws.sendFrame("SET_TITLE", await draft(5, { rev: 3, movie: "tt7654321" }));
  assert.equal(late.last("TITLE").movie, "tt7654321");
  assert.deepEqual(late.last("STATE"), frame("STATE", { mode: "lobby", g: 2, rev: 4, media: 0, at: 0,
    until: Date.now() + 600000, cause: "title", actor: 1 }));
  assert.deepEqual(late.last("PEOPLE").members[1].slice(2), ["reconnecting", false, false]);
  late.object.restart();
  const back = await w.attach(resume);
  assert.deepEqual(back.last("TITLE"), late.last("TITLE"));
  assert.deepEqual(back.last("PEOPLE").members.map(m => [m[0], m[3], m[4]]),
    [[1, true, false], [2, false, false], [3, false, false]]);
  assert.equal((await w.join(h.code)).type, "OPEN");
  await back.sendFrame("PAUSE", { id: 4, g: 1, rev: 2 });
  assert.equal(back.last("ERROR").reason, "stale");
  assert.equal(back.last("STATE").mode, "lobby");
});

test("hostless projected end keeps the same idle deadline through election and stale picker rejection", async t => {
  const { w, h, guest } = await screening(t, 10000);
  w.tick(3000);
  await h.ws.lose();
  const end = guest.last("STATE").until;
  w.tick(30000);
  await guest.sendFrame("SET_TITLE", await draft(3, { rev: 3, movie: "tt7654321" }));
  assert.equal(guest.last("HOST").term, 2);
  assert.equal(guest.last("ERROR").reason, "stale");
  assert.equal(guest.last("STATE").mode, "finished");
  assert.equal(guest.last("STATE").until, end + 600000);
  await guest.sendFrame("SET_TITLE", await draft(4, { rev: 3, term: 2, movie: "tt7654321" }));
  assert.equal(guest.last("STATE").actor, 2);
  assert.equal(guest.last("STATE").g, 2);
  assert.equal(guest.last("STATE").mode, "lobby");
});

test("generation change keeps six-seat cap through eviction and revokes old host drafts on restoration", async t => {
  const w = world(t), h = await w.host();
  const guests = [];
  for (let i = 0; i < 5; i++) guests.push(await w.attach(await w.join(h.code), { name: "Sam" }));
  const old = await draft(1);
  await h.ws.lose();
  const back = await w.attach(await w.resume(h, h.ws));
  await back.sendFrame("SET_TITLE", old);
  assert.equal(back.last("ERROR").reason, "stale");
  await back.sendFrame("SET_TITLE", await draft(2, { term: 2 }));
  back.object.restart();
  assert.equal((await w.join(h.code)).reason, "full");
  assert.equal(guests[4].last("PEOPLE").members.length, 6);
  assert.equal(guests[4].last("TITLE").g, 2);
  await guests[0].sendFrame("LEAVE", { id: 1 });
  const fresh = await w.attach(await w.join(h.code), { name: "New" });
  assert.equal(fresh.last("WELCOME").member, 7);
  assert.equal(fresh.last("TITLE").g, 2);
});

test("strict wire requires boolean consent, unique seat numbers and valid title fields", async () => {
  const command = (type, fields) => parse(JSON.stringify(frame(type, fields)), "command");
  const fields = await draft(1);
  for (const bad of [{ check: "a" }, { salt: "x" }, { duration: 0 }, { movie: "series" }, { extra: 1 }])
    assert.equal(command("SET_TITLE", { ...fields, ...bad }).reason, "invalid");
  assert.equal(command("READY", { id: 1, g: 1, rev: 1, value: false }).type, "READY");
  assert.equal(command("READY", { id: 1, g: 1, rev: 1, value: 1 }).reason, "invalid");
  for (const exclude of [[2, 2], [0], [2.5], ["2"], [true], [[2]], [1, 2, 3, 4, 5, 6]])
    assert.equal(command("START", { id: 1, g: 1, rev: 1, seq: 1, term: 1, exclude }).reason, "invalid");
});

test("countdown cancels on withdrawal, stale roster cannot restart and duplicate preparation does not cancel", async t => {
  const { h, guest, w } = await screening(t);
  const seq = h.ws.last("PEOPLE").seq;
  await guest.sendFrame("STATUS", { id: 3, g: 1, rev: 2, phase: "fileReady", rtt: 100 });
  assert.equal(h.ws.last("PEOPLE").seq, seq);
  w.tick(2000);
  await guest.sendFrame("READY", { id: 4, g: 1, rev: 1, value: false });
  assert.equal(h.ws.last("STATE").mode, "lobby");
  await guest.sendFrame("READY", { id: 5, g: 1, rev: 3, value: true });
  await h.ws.sendFrame("START", { id: 2, g: 1, rev: 3, term: 1, seq, exclude: [] });
  assert.equal(h.ws.last("ERROR").reason, "stale");
  await h.ws.sendFrame("START", { id: 3, g: 1, rev: 3, term: 1, seq: h.ws.last("PEOPLE").seq, exclude: [] });
  w.tick(3001);
  await guest.sendFrame("READY", { id: 6, g: 1, rev: 3, value: false });
  assert.equal(h.ws.last("STATE").mode, "paused");
  assert.equal(h.ws.last("STATE").media, 1);
  await h.ws.sendFrame("SET_TITLE", await draft(4, { rev: 5 }));
  assert.equal(h.ws.last("ERROR").reason, "stale");
  assert.equal(guest.last("TITLE").g, 1);
});

test("new lobby must fit the countdown, and time spent waiting is checked again on Start", async t => {
  const w = world(t), open = await w.create();
  const rejected = await w.attach(open, { name: "Jo", ...await title(LIFE) });
  assert.equal(rejected.last("ERROR").reason, "tooLong");
  assert.equal(rejected.last("WELCOME"), undefined);
  const h = await w.host(undefined, LIFE - 4000);
  const guest = await w.attach(await w.join(h.code), { name: "Jo" });
  await guest.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "fileReady", rtt: 40 });
  await guest.sendFrame("READY", { id: 2, g: 1, rev: 1, value: true });
  w.tick(1001);
  await h.ws.sendFrame("START", { id: 1, g: 1, rev: 1, term: 1, seq: h.ws.last("PEOPLE").seq, exclude: [] });
  assert.equal(h.ws.last("ERROR").reason, "tooLong");
  assert.equal(guest.last("STATE").mode, "lobby");
});

test("a paused movie has no lobby idle timeout, finished selection does and passive guests cannot extend it", async t => {
  const { h, guest, w } = await screening(t, 5000);
  w.tick(4000);
  await guest.sendFrame("PAUSE", { id: 3, g: 1, rev: 2 });
  assert.equal(h.ws.last("STATE").until, 0);
  async function keepAlive() {
    for (let i = 0; i < 20; i++) {
      w.tick(30000);
      for (const ws of [guest, h.ws]) await ws.sendFrame("PING", { a: i, rev: 3 });
    }
  }
  await keepAlive();
  await guest.sendFrame("PLAY", { id: 4, g: 1, rev: 3 });
  assert.equal(h.ws.last("STATE").mode, "running");
  w.tick(4500);
  await guest.object.instance.alarm();
  assert.equal(h.ws.last("STATE").mode, "finished");
  await keepAlive();
  assert.equal(h.ws.last("CLOSED").reason, "idle");
});

test("host lost during selection, successor and between-film joiner start and finish a second movie", async t => {
  const { w, h, guest } = await screening(t, 5000);
  const hardEnd = h.ws.last("WELCOME").until;
  const code = h.code;
  w.tick(8000);
  await guest.object.instance.alarm();
  const idle = guest.last("STATE").until;
  const late = await w.attach(await w.join(code), { name: "Late" });
  assert.equal(late.last("STATE").mode, "finished");
  await h.ws.lose();
  w.tick(15000);
  for (const ws of [guest, late]) await ws.sendFrame("PING", { a: 1, rev: 3 });
  w.tick(15000);
  await late.object.instance.alarm();
  assert.equal(late.last("HOST").member, 2);
  assert.equal(late.last("STATE").until, idle);
  await guest.sendFrame("SET_TITLE", await draft(3, { term: 2, rev: 3, duration: LIFE - 3000 }));
  assert.equal(guest.last("ERROR").reason, "tooLong");
  assert.equal(late.last("STATE").until, idle);
  await guest.sendFrame("SET_TITLE", await draft(4, { term: 2, rev: 3, duration: 5000, movie: "tt7654321" }));
  assert.equal(late.last("STATE").until, Date.now() + 600000);
  assert.equal(late.last("STATE").until, idle + 30000);
  assert.deepEqual(late.last("PEOPLE").members.map(m => m.slice(2)),
    [["fileReady", true, false], ["joined", false, false]]);
  const next = { g: 2, rev: 4 };
  await late.sendFrame("READY", { ...next, id: 1, value: true });
  assert.equal(late.last("ERROR").reason, "forbidden");
  await late.sendFrame("STATUS", { ...next, id: 2, phase: "fileReady", rtt: 20 });
  assert.equal(late.last("PEOPLE").members[1][3], false);
  await late.sendFrame("READY", { ...next, id: 3, value: true });
  w.tick(1000);
  await guest.sendFrame("START", { ...next, term: 2, id: 5, seq: guest.last("PEOPLE").seq, exclude: [] });
  assert.equal(late.last("STATE").until, Date.now() + 8000);
  late.object.restart();
  w.tick(8100);
  const third = await w.attach(await w.join(code), { name: "Third" });
  assert.equal(third.last("WELCOME").until, hardEnd);
  assert.equal(third.last("STATE").mode, "finished");
  assert.equal(third.last("STATE").until, Date.now() + 599900);
});
