import assert from "node:assert/strict";
import test from "node:test";
import { readFileSync } from "node:fs";
import { serialize } from "node:v8";
import { chatText, frame, parse } from "../src/wire.js";
import { screening, world } from "../test-support/world.js";
import { COUNTDOWN } from "../src/reduce.js";

// Stand-in for the separate pairing handler, after authentication and phone id checks.
function paired(h) {
  const phones = new Map();
  const obj = h.ws.object;
  Object.assign(obj.instance.pairs ??= {}, {
    phone: n => phones.get(n),
    end(seat) { phones.get(seat?.number)?.close(); phones.delete(seat?.number); },
  });
  return number => {
    const phone = new WebSocketPair()[0];
    phones.set(number, phone);
    let id = 0;
    phone.input = (type, fields) => obj.instance.run(() => {
      const m = parse(JSON.stringify(frame(type, { id: ++id, ...fields })), "social");
      assert.equal(m.type, type);
      const seat = obj.instance.live.members.find(s => s.number === number);
      return obj.instance.social(phone, seat, m, Date.now());
    });
    return phone;
  };
}

test("strict phone vocabulary, six indices, no TV text, quick replies or forged attribution", () => {
  for (const phase of ["command", "social"]) {
    const input = m => parse(JSON.stringify(frame("REACT", { id: 1, ...m })), phase).type;
    for (let emoji = 0; emoji < 6; emoji++) assert.equal(input({ emoji }), "REACT");
    for (const emoji of [-1, 6, 2.5, true, "1", null, [], {}]) assert.equal(input({ emoji }), "ERROR");
    assert.equal(input({ emoji: 0, member: 1 }), "ERROR");
    assert.equal(input({ type: "QUICK", reply: 1 }), "ERROR");
    assert.equal(input({ type: "CHAT", text: "ok" }), phase === "social" ? "CHAT" : "ERROR");
    for (const text of [false, 2, {}, []]) assert.equal(input({ type: "CHAT", text }), "ERROR");
    assert.equal(input({ type: "PAUSE", g: 1, rev: 1 }), phase === "social" ? "ERROR" : "PAUSE");
  }
});

test("plain text scalar, byte and safety boundaries, including escaped and normalized input", () => {
  const cases = JSON.parse(readFileSync(new URL("../../app/src/test/resources/room-chat.json", import.meta.url)));
  for (const text of cases.allow) assert.equal(chatText(text), text);
  for (const text of cases.block) assert.equal(chatText(text), null);
  assert.equal(chatText("Nice!\r\n"), "Nice!");
  for (const text of ["a".repeat(50), "😂".repeat(40), "שלום ❤️", "a: \"b\" & c <3"])
    assert.equal(chatText("  " + text + " "), text);
  for (const text of ["", "  ", "a".repeat(51), "😂".repeat(40) + "a", "\ud800", "a\nb", "a\tb",
    "\u2028", "a\u202eb", "a\u0000b", "example.org", "ＷＷＷ．example", "http://fixture.invalid",
    "<b>Hi</b>", "token=fixture", "Bearer fixture", "api_key: fixture", "127.0.0.1", "A9".repeat(20)])
    assert.equal(chatText(text), null);
});

test("echo once to participants, across sockets, without changing transport, roster or snapshots", async t => {
  const { w, h, guest } = await screening(t);
  const pair = paired(h), hostPhone = pair(1), phone = pair(2);
  await guest.sendFrame("REACT", { id: 3, emoji: 0 });
  assert.equal(guest.last("ERROR").reason, "forbidden");
  w.tick(COUNTDOWN);
  const waiting = await w.attach(await w.join(h.code), { name: "Jo" });
  const state = guest.last("STATE"), people = guest.last("PEOPLE");
  await waiting.sendFrame("REACT", { id: 1, emoji: 1 });
  assert.equal(waiting.last("ERROR").reason, "forbidden");
  await guest.sendFrame("REACT", { id: 4, emoji: 5 });
  await guest.sendFrame("REACT", { id: 4, emoji: 5 });
  await hostPhone.input("CHAT", { text: "  Nice!  " });
  for (const socket of [h.ws, guest, hostPhone, phone]) {
    assert.deepEqual(socket.last("REACTION"), frame("REACTION", { seq: 1, member: 2, name: "Jo", emoji: 5 }));
    assert.deepEqual(socket.last("MESSAGE"), frame("MESSAGE", { seq: 2, member: 1, name: "Alex", text: "Nice!" }));
    assert.equal(socket.frames.filter(m => m.type === "REACTION").length, 1);
  }
  assert.equal(guest.last("STATE"), state);
  assert.equal(guest.last("PEOPLE"), people);
  assert.equal(waiting.last("REACTION") || waiting.last("MESSAGE"), undefined);
  assert.equal(hostPhone.last("ACK").id, 1);
  await guest.sendFrame("SNAPSHOT", { id: 5, g: 1, rev: 2 });
  assert.equal(guest.frames.filter(m => m.type === "MESSAGE").length, 1);
  for (const data of [guest.saved, h.ws.saved, [...h.ws.object.db], h.ws.object.instance.live])
    assert.doesNotMatch(JSON.stringify(data), /Nice!|emoji|REACTION|MESSAGE/);
});

test("shared reaction window survives sleep and resume, old TV and unverified seat cannot relay", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN);
  const phone = paired(h)(2);
  await phone.input("REACT", { emoji: 0 });
  h.ws.object.restart();
  w.tick(999);
  await guest.sendFrame("REACT", { id: 3, emoji: 1 });
  assert.equal(guest.last("ERROR").retryMs, 1);
  w.tick(1);
  await guest.sendFrame("REACT", { id: 4, emoji: 1 });
  assert.equal(h.ws.last("REACTION").seq, 2);
  const replacement = await w.attach(await w.resume(h, guest));
  await guest.sendFrame("REACT", { id: 5, emoji: 2 });
  await replacement.sendFrame("REACT", { id: 5, emoji: 2 });
  assert.equal(replacement.last("ERROR").reason, "forbidden");
  await replacement.sendFrame("STATUS", { id: 6, g: 1, rev: replacement.last("STATE").rev, phase: "fileReady", rtt: 1 });
  await replacement.sendFrame("REACT", { id: 7, emoji: 2 });
  assert.equal(replacement.last("ERROR").reason, "throttled");
  assert.equal(h.ws.last("REACTION").seq, 2);
});

test("five chats per ten seconds, six events per second per room, pause and leave stay independent", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN);
  const pair = paired(h), a = pair(1), b = pair(2);
  for (let i = 0; i < 5; i++) await a.input("CHAT", { text: "Ok" });
  await b.input("CHAT", { text: "Fine" });
  await guest.sendFrame("REACT", { id: 3, emoji: 5 });
  assert.equal(guest.last("ERROR").retryMs, 1000);
  await guest.sendFrame("PAUSE", { id: 4, g: 1, rev: 2 });
  assert.equal(h.ws.last("STATE").mode, "paused");
  w.tick(1000);
  await guest.sendFrame("REACT", { id: 5, emoji: 5 });
  assert.equal(a.last("REACTION").seq, 7);
  await a.input("CHAT", { text: "Ok" });
  assert.equal(a.last("ERROR").retryMs, 9000);
  w.tick(9000);
  await a.input("CHAT", { text: "Yes" });
  assert.equal(guest.last("MESSAGE").seq, 8);
  await guest.sendFrame("LEAVE", { id: 6 });
  assert.equal(guest.last("CLOSED").reason, "left");
});

test("refused drafts use the chat window without unpairing, abusive frame floods only drop the phone", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN);
  const pair = paired(h), stale = pair(2), phone = pair(2);
  await stale.input("CHAT", { text: "No" });
  assert.equal(stale.last("ERROR").reason, "forbidden");
  for (let i = 1; i <= 5; i++) {
    await phone.input("CHAT", { text: "bad\ntext" });
    assert.deepEqual(phone.last("ERROR"), frame("ERROR", { id: i, reason: "badText", retryMs: 0 }));
  }
  await phone.input("CHAT", { text: "Hello" });
  assert.equal(phone.last("ERROR").retryMs, 10000);
  w.tick(10000);
  // A page loaded before the limit fell to 50 (it allowed 70): the reply says the message is too long, not that it has a link.
  await phone.input("CHAT", { text: "a".repeat(60) });
  assert.deepEqual(phone.last("ERROR"), frame("ERROR", { id: 7, reason: "tooLong", retryMs: 0 }));
  await phone.input("CHAT", { text: "😂".repeat(41) });
  assert.equal(phone.last("ERROR").reason, "tooLong", "over 160 bytes");
  assert.ok(!phone.closed);
  assert.equal(h.ws.last("MESSAGE"), undefined);
  w.tick(10000);
  await phone.input("CHAT", { text: "Hi" });
  assert.equal(h.ws.last("MESSAGE").text, "Hi");
  for (let i = 0; i < 8; i++) await phone.input("REACT", { emoji: 3 });
  assert.ok(phone.closed && !guest.closed);
  w.tick(1000);
  await guest.sendFrame("REACT", { id: 3, emoji: 3 });
  assert.equal(h.ws.last("REACTION").seq, 3);
});

for (const path of ["duplicate", "lobby", "room full"]) {
  test("per-connection limit stops reaction flood even for " + path, async t => {
    const { w, h, guest } = await screening(t);
    w.tick(COUNTDOWN);
    const tv = path === "lobby" ? await w.attach(await w.join(h.code), { name: "Sam" }) : guest;
    if (path === "room full") {
      const pair = paired(h), a = pair(1), b = pair(2);
      for (let i = 0; i < 5; i++) await a.input("CHAT", { text: "Ok" });
      await b.input("CHAT", { text: "Hi" });
    }
    for (let i = 0; i < 7; i++) {
      await tv.sendFrame("REACT", { id: path === "duplicate" ? 2 : i + 3, emoji: 0 });
      if (i < 6) assert.ok(!tv.closed);
      if (i === 0 && path === "lobby") assert.equal(tv.last("ERROR").reason, "forbidden");
      if (i === 0 && path === "duplicate") assert.equal(tv.last("ACK").id, 2);
    }
    assert.ok(tv.closed && !h.ws.closed);
    assert.equal(tv.last("ERROR").reason, "throttled");
    assert.equal(h.ws.last("REACTION"), undefined);
  });
}

test("four bunched remote presses and repeated phone-first races never detach a TV", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN);
  const phone = paired(h)(1);
  for (let id = 2; id <= 5; id++) await h.ws.sendFrame("REACT", { id, emoji: 0 });
  assert.equal(guest.last("REACTION").seq, 1);
  assert.equal(h.ws.frames.filter(m => m.reason === "throttled").length, 3);
  for (let id = 6; id <= 10; id++) {
    w.tick(1000);
    await phone.input("REACT", { emoji: 1 });
    await h.ws.sendFrame("REACT", { id, emoji: 2 });
    assert.equal(h.ws.last("ERROR").id, id);
    assert.equal(guest.last("REACTION").emoji, 1);
  }
  assert.ok(!h.ws.closed && !phone.closed);
  assert.equal(guest.last("HOST").member, 1);
});

test("relay while buffering and stop both kinds at projected finish", async t => {
  const { w, h, guest } = await screening(t, 5000);
  w.tick(COUNTDOWN);
  const phone = paired(h)(1);
  await guest.sendFrame("STATUS", { id: 3, g: 1, rev: 2, phase: "buffering", rtt: 40 });
  assert.equal(h.ws.last("STATE").mode, "hold");
  await guest.sendFrame("REACT", { id: 4, emoji: 2 });
  await phone.input("CHAT", { text: "wait.what" });
  assert.equal(phone.last("REACTION").seq, 1);
  assert.equal(guest.last("MESSAGE").seq, 2);
  await h.ws.sendFrame("STATUS", { id: 2, g: 1, rev: 3, phase: "buffered", rtt: 40 });
  await h.ws.sendFrame("CONTINUE", { id: 3, g: 1, rev: 3, term: 1 });
  const state = h.ws.last("STATE");
  assert.equal(state.mode, "running");
  w.tick(state.until - Date.now());
  await guest.sendFrame("REACT", { id: 5, emoji: 1 });
  await phone.input("CHAT", { text: "Over" });
  assert.equal(h.ws.last("STATE").mode, "finished");
  assert.equal(guest.last("ERROR").reason, "forbidden");
  assert.equal(phone.last("ERROR").reason, "forbidden");
  assert.equal(phone.last("REACTION").seq, 1);
  assert.equal(guest.last("MESSAGE").seq, 2);
});

test("four reactions leave two chat slots, six seats retain no content through total loss or recovery", async t => {
  const w = world(t), h = await w.host(), seats = [h.ws];
  for (let n = 1; n < 6; n++) {
    const tv = await w.attach(await w.join(h.code), { name: "😀".repeat(16) });
    await tv.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "fileReady", rtt: 20 });
    await tv.sendFrame("READY", { id: 2, g: 1, rev: 1, value: true });
    seats.push(tv);
  }
  await h.ws.sendFrame("START", { id: 1, g: 1, rev: 1, term: 1, seq: h.ws.last("PEOPLE").seq, exclude: [] });
  w.tick(COUNTDOWN);
  const pair = paired(h), phones = seats.map((_, i) => pair(i + 1));
  const text = "😂".repeat(40);
  for (const tv of seats) await tv.sendFrame("REACT", { id: 3, emoji: 2 });
  assert.equal(seats[4].last("ERROR").retryMs, 1000);
  assert.equal(seats[5].last("ERROR").retryMs, 1000);
  for (const phone of phones.slice(4)) await phone.input("CHAT", { text });
  assert.equal(h.ws.last("MESSAGE").seq, 6);
  w.tick(10000);
  for (let i = 0; i < 5; i++) {
    for (const p of phones) await p.input("CHAT", { text });
    w.tick(1000);
  }
  for (const ws of [...seats, ...phones]) assert.equal(ws.last("MESSAGE").seq, 36);
  const bytes = Math.max(...seats.map(ws => serialize(ws.saved).length));
  t.diagnostic("Six-TV social attachment Node v8 bytes " + bytes);
  assert.ok(bytes < 16384);
  assert.ok(!JSON.stringify(h.ws.saved).includes(text));
  for (const tv of seats) await tv.lose();
  assert.ok(!JSON.stringify([...h.ws.object.db]).includes(text));
  h.ws.object.restart();
  const back = await w.attach(await w.resume(h, h.ws));
  assert.ok(back.last("WELCOME"));
  assert.equal(back.last("MESSAGE") || back.last("REACTION"), undefined);
});
