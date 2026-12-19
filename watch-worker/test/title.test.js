import test from "node:test";
import assert from "node:assert/strict";
import { screening, title, world } from "../test-support/world.js";
import { frame, LIFE, parse } from "../src/wire.js";
import { COUNTDOWN } from "../src/reduce.js";

const draft = (id, overrides) => ({ id, g: 1, rev: 1, term: 1, ...title(), ...overrides });

test("only the host can replace the same lobby movie and every guest must check again", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Sam" });
  const pending = await w.join(h.code);
  await guest.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "checking", rtt: 50 });
  const original = guest.last("TITLE"), state = guest.last("STATE");
  await h.ws.sendFrame("SET_TITLE", draft(1, { movie: "tt7654321" }));
  assert.equal(h.ws.last("ERROR").reason, "stale");
  assert.deepEqual(guest.last("TITLE"), original);
  assert.deepEqual(guest.last("STATE"), state);
  await guest.sendFrame("STATUS", { id: 2, g: 1, rev: 1, phase: "fileReady", rtt: 50 });
  await guest.sendFrame("READY", { id: 3, g: 1, rev: 1, value: true });
  assert.ok(guest.last("PEOPLE").members[1][3]);
  await h.ws.sendFrame("SET_TITLE", draft(2, { duration: 80000, fpsMilli: 25000 }));
  const next = { ...original, g: 2, duration: 80000, fpsMilli: 25000 };
  assert.deepEqual(guest.last("TITLE"), next);
  assert.deepEqual(guest.last("PEOPLE").members[1], [2, "Sam", "joined", false, false]);
  await guest.sendFrame("READY", { id: 4, g: 1, rev: 1, value: true });
  assert.equal(guest.last("ERROR").reason, "stale");
  await guest.sendFrame("LEAVE", { id: 5 });
  assert.deepEqual(h.ws.last("PEOPLE").members, [[1, "Alex", "fileReady", true, false]]);
  const late = await w.attach(pending, { name: "Jo" });
  assert.deepEqual(late.last("TITLE"), next);
  assert.equal(late.last("WELCOME").until, h.ws.last("WELCOME").until);
});

test("guest and stale revision, term or generation leave idle intact", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Jo" });
  const original = guest.last("TITLE"), state = guest.last("STATE");
  await guest.sendFrame("SET_TITLE", draft(1));
  assert.equal(guest.last("ERROR").reason, "forbidden");
  let id = 0;
  for (const [fields, reason] of [[{ rev: 2 }, "stale"],
    [{ term: 2 }, "stale"], [{ g: 2 }, "stale"]]) {
    w.tick(1000);
    await h.ws.sendFrame("SET_TITLE", draft(++id, fields));
    assert.equal(h.ws.frames.at(-1).reason, reason);
  }
  await h.ws.sendFrame("SNAPSHOT", { id: ++id, g: 1, rev: 1 });
  assert.deepEqual(h.ws.last("TITLE"), original);
  assert.deepEqual(h.ws.last("STATE"), state);
});

test("projected finish wins before picker command, new movie returns every seat to a fresh lobby", async t => {
  const { w, h, guest } = await screening(t, 12000);
  w.tick(COUNTDOWN + 1000);
  await h.ws.sendFrame("SET_TITLE", draft(2, { rev: 2 }));
  assert.equal(h.ws.last("ERROR").reason, "stale");
  await guest.sendFrame("STATUS", { id: 3, g: 1, rev: 2, phase: "finished", rtt: 10 });
  assert.equal(guest.last("ERROR").reason, "forbidden");
  await h.ws.sendFrame("STATUS", { id: 3, g: 1, rev: 2, phase: "finished", rtt: 10 });
  assert.equal(h.ws.last("ERROR").reason, "invalid");
  w.tick(11000);
  guest.object.restart();
  await h.ws.sendFrame("SET_TITLE", draft(4, { rev: 2, movie: "tt7654321" }));
  assert.equal(h.ws.last("ERROR").reason, "stale");
  assert.equal(guest.last("STATE").mode, "finished");
  assert.equal(guest.last("STATE").until, Date.now() + 600000);
  const late = await w.attach(await w.join(h.code), { name: "Late" });
  assert.equal(late.last("STATE").mode, "finished");
  await guest.lose();
  const resume = await w.resume(h, guest);
  w.tick(1000);
  await h.ws.sendFrame("SET_TITLE", draft(5, { rev: 3, duration: LIFE }));
  assert.equal(h.ws.last("ERROR").reason, "tooLong");
  await h.ws.sendFrame("SET_TITLE", draft(6, { rev: 3, movie: "tt7654321", fpsMilli: 25000 }));
  assert.equal(late.last("TITLE").fpsMilli, 25000);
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
  w.tick(COUNTDOWN);
  await guest.sendFrame("PING", { a: Date.now(), rev: 2 }); // the heartbeat, after the longer countdown
  await h.ws.lose();
  const end = guest.last("STATE").until;
  w.tick(30000);
  await guest.sendFrame("SET_TITLE", draft(3, { rev: 3, movie: "tt7654321" }));
  assert.equal(guest.last("HOST").term, 2);
  assert.equal(guest.last("ERROR").reason, "stale");
  assert.equal(guest.last("STATE").mode, "finished");
  assert.equal(guest.last("STATE").until, end + 600000);
  await guest.sendFrame("SET_TITLE", draft(4, { rev: 3, term: 2, movie: "tt7654321" }));
  assert.equal(guest.last("STATE").actor, 2);
  assert.equal(guest.last("STATE").g, 2);
  assert.equal(guest.last("STATE").mode, "lobby");
});

test("lobby keeps six-seat cap through eviction and revokes old host drafts on restoration", async t => {
  const w = world(t), h = await w.host();
  const guests = [];
  for (let i = 0; i < 5; i++) guests.push(await w.attach(await w.join(h.code), { name: "Sam" }));
  const old = draft(1);
  await h.ws.lose();
  const back = await w.attach(await w.resume(h, h.ws));
  await back.sendFrame("SET_TITLE", old);
  assert.equal(back.last("ERROR").reason, "stale");
  await back.sendFrame("SET_TITLE", draft(2, { term: 2, movie: "tt7654321" }));
  assert.equal(back.last("ERROR").reason, "stale");
  back.object.restart();
  assert.equal((await w.join(h.code)).reason, "full");
  assert.equal(guests[4].last("PEOPLE").members.length, 6);
  assert.equal(guests[4].last("TITLE").g, 1);
  await guests[0].sendFrame("LEAVE", { id: 1 });
  const fresh = await w.attach(await w.join(h.code), { name: "New" });
  assert.equal(fresh.last("WELCOME").member, 7);
  assert.equal(fresh.last("TITLE").g, 1);
});

test("strict wire requires boolean consent, unique seat numbers and valid title fields", async () => {
  const command = (type, fields) => parse(JSON.stringify(frame(type, fields)), "command");
  const fields = draft(1);
  for (const bad of [{ fpsMilli: 0 }, { fpsMilli: 1000001 }, { check: "a" }, { salt: "x" }, { duration: 0 }, { movie: "series" }, { extra: 1 }])
    assert.equal(command("SET_TITLE", { ...fields, ...bad }).reason, "invalid");
  const status = { id: 1, g: 1, rev: 1, phase: "checking", rtt: 50 };
  for (const bad of [{ phase: "unavailable" }, { fpsMilli: 25000 }, { duration: 3600000 }, { filename: "fixture" }])
    assert.equal(command("STATUS", { ...status, ...bad }).reason, "invalid");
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
  w.tick(COUNTDOWN + 1);
  await guest.sendFrame("READY", { id: 6, g: 1, rev: 3, value: false });
  assert.equal(h.ws.last("STATE").mode, "paused");
  assert.equal(h.ws.last("STATE").media, 1);
  await h.ws.sendFrame("SET_TITLE", draft(4, { rev: 5 }));
  assert.equal(h.ws.last("ERROR").reason, "stale");
  assert.equal(guest.last("TITLE").g, 1);
});

test("new lobby must fit the countdown, and time spent waiting is checked again on Start", async t => {
  const w = world(t), open = await w.create();
  const rejected = await w.attach(open, { name: "Jo", ...title(LIFE) });
  assert.equal(rejected.last("ERROR").reason, "tooLong");
  assert.equal(rejected.last("WELCOME"), undefined);
  const h = await w.host(undefined, LIFE - COUNTDOWN - 1000);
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
  w.tick(COUNTDOWN + 1000);
  for (const ws of [guest, h.ws]) await ws.sendFrame("PING", { a: Date.now(), rev: 2 }); // the heartbeat, after the longer countdown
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
  for (const [ws, id] of [[guest, 5], [h.ws, 2]])
    await ws.sendFrame("STATUS", { id, g: 1, rev: 4, phase: "buffered", rtt: 20 });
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
  w.tick(COUNTDOWN + 5000);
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
  assert.equal(late.last("STATE").until, Date.now() + COUNTDOWN + 5000);
  late.object.restart();
  w.tick(COUNTDOWN + 5100);
  const third = await w.attach(await w.join(code), { name: "Third" });
  assert.equal(third.last("WELCOME").until, hardEnd);
  assert.equal(third.last("STATE").mode, "finished");
  assert.equal(third.last("STATE").until, Date.now() + 599900);
});

// The lobby's own Audio & Subtitles is gone: a guest's film starts in the host's languages.
async function lobbyOf(t, levels) {
  const w = world(t), open = await w.create();
  const host = await w.attach(open, { name: "Alex", ...title(), ...(levels[0] && { level: levels[0] }) });
  const guests = [];
  for (const [i, level] of levels.slice(1).entries()) {
    const guest = await w.attach(await w.join(host.last("INVITATION").code), { name: "Jo" + i, ...(level && { level }) });
    await guest.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "fileReady", rtt: 40 });
    await guest.sendFrame("READY", { id: 2, g: 1, rev: 1, value: true });
    guests.push(guest);
  }
  const start = (id, fields = {}) => host.sendFrame("START", { id, g: 1, rev: host.last("STATE").rev, term: 1,
    seq: host.last("PEOPLE").seq, exclude: [], ...fields });
  return { w, open, host, guests, start };
}
const languages = ws => (({ audio, subs }) => ({ audio, subs }))(ws.last("STATE"));
const none = { audio: undefined, subs: undefined };

test("the host's languages at Start reach each TV that takes them, and no older TV", async t => {
  const { host, guests: [fresh, old], start } = await lobbyOf(t, [3, 3, 0]);
  assert.deepEqual(languages(fresh), none);
  await start(1, { audio: "ja", subs: "" });
  assert.equal(host.last("ACK").id, 1);
  for (const ws of [host, fresh]) assert.deepEqual(languages(ws), { audio: "ja", subs: "" });
  assert.equal(fresh.last("STATE").cause, "start");
  assert.deepEqual(Object.keys(old.last("STATE")).sort(), ["actor", "at", "cause", "g", "media", "mode", "rev", "type", "until", "v"]);
});

test("a late joiner, a pause and a reconnect all hear the languages the film started in", async t => {
  const { w, open, host, guests: [guest], start } = await lobbyOf(t, [3, 3]);
  await start(1, { audio: "pt-BR", subs: "en:foreign" });
  w.tick(COUNTDOWN + 1000);
  await guest.sendFrame("PAUSE", { id: 3, g: 1, rev: 2 });
  assert.equal(guest.last("STATE").mode, "paused");
  assert.deepEqual(languages(guest), { audio: "pt-BR", subs: "en:foreign" });
  const late = await w.attach(await w.join(host.last("INVITATION").code), { name: "Sam", level: 3 });
  assert.deepEqual(languages(late), { audio: "pt-BR", subs: "en:foreign" });
  const older = await w.attach(await w.join(host.last("INVITATION").code), { name: "Kim" });
  assert.deepEqual(languages(older), none);
  // The same seat back on a TV that says nothing of its level (it cannot be older, but it is not assumed newer).
  const back = await w.attach(await w.resume(open, guest));
  assert.deepEqual(languages(back), none);
  const again = await w.attach(await w.resume(open, back), { level: 3 });
  assert.deepEqual(languages(again), { audio: "pt-BR", subs: "en:foreign" });
});

// Pass 14: the host changed to Italian audio with subtitles off mid-film, and a guest that rejoined started in the
// film's start languages. The host's TRACKS (level 4) is what a TV joining from then on starts in.
test("a late or returning TV hears the host's languages now, and the TVs already watching hear nothing", async t => {
  const { w, open, host, guests: [guest], start } = await lobbyOf(t, [4, 4]);
  await start(1, { audio: "en", subs: "en" });
  w.tick(COUNTDOWN + 1000);
  const frames = guest.frames.length;
  await host.sendFrame("TRACKS", { id: 2, g: 1, term: 1, audio: "it", subs: "" });
  assert.equal(host.last("ACK").id, 2);
  assert.equal(guest.frames.length, frames, "nobody's player changes for them");
  const late = await w.attach(await w.join(host.last("INVITATION").code), { name: "Sam", level: 3 });
  assert.deepEqual(languages(late), { audio: "it", subs: "" });
  const back = await w.attach(await w.resume(open, guest), { level: 4 });
  assert.deepEqual(languages(back), { audio: "it", subs: "" });
  await back.sendFrame("PAUSE", { id: 3, g: 1, rev: back.last("STATE").rev });
  assert.deepEqual(languages(host), { audio: "it", subs: "" });
});

test("only the host sends its languages, only during a film, and a new film starts over", async t => {
  const { w, host, guests: [guest], start } = await lobbyOf(t, [4, 4]);
  await host.sendFrame("TRACKS", { id: 1, g: 1, term: 1, audio: "it", subs: "" });
  assert.equal(host.last("ERROR").reason, "stale", "not in the lobby");
  await start(2, { audio: "en", subs: "en" });
  w.tick(COUNTDOWN + 1000);
  await guest.sendFrame("TRACKS", { id: 3, g: 1, term: 1, audio: "it", subs: "" });
  assert.equal(guest.last("ERROR").reason, "forbidden");
  await host.sendFrame("TRACKS", { id: 3, g: 1, term: 2, audio: "it", subs: "" });
  assert.equal(host.last("ERROR").reason, "stale", "an old term");
  await host.sendFrame("TRACKS", { id: 4, g: 2, term: 1, audio: "it", subs: "" });
  assert.equal(host.last("ERROR").reason, "stale", "another film");
  await guest.sendFrame("PAUSE", { id: 4, g: 1, rev: guest.last("STATE").rev });
  assert.deepEqual(languages(guest), { audio: "en", subs: "en" });
});

test("a host that sends no languages, a cancelled start and a new film carry none", async t => {
  const { w, host, guests: [guest], start } = await lobbyOf(t, [3, 3]);
  await start(1, { audio: "fr", subs: "fr" });
  assert.deepEqual(languages(guest), { audio: "fr", subs: "fr" });
  await host.sendFrame("CANCEL_START", { id: 2, g: 1, rev: 2, term: 1 });
  assert.equal(guest.last("STATE").mode, "lobby");
  assert.deepEqual(languages(guest), none);
  w.tick(1000);
  await start(3); // a host TV from before the fields
  assert.equal(guest.last("STATE").cause, "start");
  assert.deepEqual(languages(guest), none);
});

test("the film's languages go when it ends", async t => {
  const w = world(t), open = await w.create();
  const host = await w.attach(open, { name: "Alex", ...title(5000), level: 3 });
  const guest = await w.attach(await w.join(host.last("INVITATION").code), { name: "Jo", level: 3 });
  await guest.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "fileReady", rtt: 40 });
  await guest.sendFrame("READY", { id: 2, g: 1, rev: 1, value: true });
  await host.sendFrame("START", { id: 1, g: 1, rev: 1, term: 1, seq: host.last("PEOPLE").seq, exclude: [], audio: "de", subs: "" });
  assert.deepEqual(languages(guest), { audio: "de", subs: "" });
  w.tick(COUNTDOWN + 5001);
  await host.object.instance.alarm();
  assert.equal(guest.last("STATE").mode, "finished");
  assert.deepEqual(languages(guest), none);
});
