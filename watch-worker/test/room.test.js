import test from "node:test";
import { serialize } from "node:v8";
import assert from "node:assert/strict";
import worker from "../src/index.js";
import { digest, frame, nonce, parse } from "../src/wire.js";
import { directory } from "../src/directory.js";
import { title, world } from "../test-support/world.js";
import { COUNTDOWN } from "../src/reduce.js";

test("four ASCII digits, no membership before ATTACH, exactly one last seat", async t => {
  const w = world(t), h = await w.host();
  assert.match(h.code, /^[0-9]{4}$/);
  for (const code of [1234, "123", "12345", "123 ", "1-23", "１２３４", "A123", "12345678"])
    assert.equal((await w.join(code)).reason, "invalid");
  for (let i = 0; i < 4; i++) await w.attach(await w.join(h.code), { name: "Sam" });
  const opens = await Promise.all([w.join(h.code), w.join(h.code)]);
  assert.equal(h.ws.last("PEOPLE").members.length, 5);
  const guests = await Promise.all(opens.map(o => w.attach(o, { name: "Jo" })));
  assert.equal(guests.filter(g => g.last("WELCOME")).length, 1);
  const failed = guests.find(g => g.closed);
  assert.equal(failed.last("ERROR").reason, "full");
  assert.equal(failed.frames.length, 1);
  assert.equal(h.ws.last("PEOPLE").members.length, 6);
  assert.equal((await w.join(h.code)).reason, "full");
  const guest = guests.find(g => !g.closed);
  assert.deepEqual(guest.frames.map(m => m.type), ["WELCOME", "TITLE", "HOST", "PEOPLE", "STATE"]);
  assert.deepEqual(guest.last("PEOPLE").members.at(-1).slice(2), ["joined", false, false]);
  assert.deepEqual(guest.last("TITLE"), frame("TITLE", { g: 1, ...title() }));
});

test("bound single-use grants, a new code voids unspent opens and leaves the earlier code good", async t => {
  const w = world(t), h = await w.host(), old = h.code;
  const grant = await w.join(old);
  const other = await w.host("other");
  const wrong = await w.socket({ ...grant, route: other.route });
  assert.equal(wrong.reason, "expired");
  const guest = await w.attach(grant, { name: "B" });
  assert.equal((await w.socket(grant)).reason, "expired");
  const pending = await w.join(old);
  const rotate = { id: 1, term: 1, action: "new" };
  await guest.sendFrame("INVITE", rotate);
  assert.equal(guest.last("ERROR").reason, "forbidden");
  await h.ws.sendFrame("INVITE", rotate);
  const replacement = h.code;
  assert.notEqual(replacement, old);
  await h.ws.sendFrame("INVITE", rotate);
  assert.equal(h.code, replacement);
  assert.equal((await w.join(old)).type, "OPEN");
  assert.equal((await w.socket(pending)).reason, "expired");
  assert.equal((await w.join(h.code)).type, "OPEN");
  assert.equal(guest.last("INVITATION"), undefined);
  assert.ok(!guest.closed);
});

test("rejoin retains member and command counter, rotates resume and fences the old socket", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "B" });
  await guest.sendFrame("SNAPSHOT", { id: 12, g: 1, rev: 1 });
  const oldResume = await w.resume(h, guest);
  const replacement = await w.attach(await w.resume(h, guest));
  assert.ok(guest.closed);
  assert.equal(replacement.last("WELCOME").member, 2);
  assert.equal(replacement.last("WELCOME").nextId, 13);
  assert.equal((await w.resume(h, guest)).reason, "expired");
  assert.equal((await w.socket(oldResume)).reason, "expired");
  await guest.sendFrame("LEAVE", { id: 13 });
  assert.equal(h.ws.last("PEOPLE").members.length, 2);
  await replacement.lose();
  assert.equal(h.ws.last("PEOPLE").members[1][2], "reconnecting");
  w.tick(29999);
  await h.ws.sendFrame("PING", { a: 29999, rev: 1 });
  const back = await w.attach(await w.resume(h, replacement));
  assert.deepEqual(back.last("PEOPLE").members[1], [2, "B", "joined", false, false]);
  await back.lose();
  w.tick(30000);
  await h.ws.sendFrame("PING", { a: 59999, rev: 1 });
  assert.equal(h.ws.last("PEOPLE").members.length, 1);
  // Its place is free after the grace, its seat is kept while the room lives (pass 11).
  assert.equal((await w.attach(await w.resume(h, back))).last("WELCOME").member, 2);
  assert.equal(h.ws.last("PEOPLE").members.length, 2);
});

test("removal revokes a pending resume, replaces the code and frees the seat", async t => {
  const w = world(t), h = await w.host(), code = h.code;
  const guest = await w.attach(await w.join(code), { name: "B" });
  const pending = await w.resume(h, guest);
  const resumeSocket = await w.socket(pending);
  const oldJoin = await w.join(code);
  const joinSocket = await w.socket(oldJoin);
  await h.ws.sendFrame("REMOVE", { id: 1, term: 1, member: 2 });
  assert.equal(guest.last("CLOSED").reason, "removed");
  for (const ws of [resumeSocket, joinSocket]) {
    assert.ok(ws.closed);
    assert.equal(ws.last("ERROR").reason, "expired");
  }
  assert.equal((await w.socket(pending)).reason, "expired");
  assert.equal((await w.socket(oldJoin)).reason, "expired");
  assert.notEqual(h.code, code);
  assert.equal(h.ws.last("PEOPLE").members.length, 1);
  const valid = await w.join(h.code);
  for (let i = 0; i < 12; i++)
    assert.equal((await w.socket({ route: h.route, slot: nonce() })).reason, "expired");
  assert.equal(h.ws.object.ctx.getWebSockets().length, 1);
  assert.equal((await w.attach(valid, { name: "New" })).last("WELCOME").member, 3);
});

test("one pending socket per unspent grant survives eviction and requires its own private proof", async t => {
  const w = world(t), h = await w.host();
  const legacy = await w.request("socket", { headers: { Upgrade: "websocket", "Sec-WebSocket-Protocol": "wt1, " + h.route } });
  assert.equal((await legacy.json()).reason, "version");
  const first = await w.join(h.code), second = await w.join(h.code);
  const ws = await w.socket(first);
  h.ws.object.restart();
  assert.equal((await w.socket(first)).reason, "busy");
  await ws.sendFrame("ATTACH", { proof: second.proof, name: "Jo" });
  assert.equal(ws.last("ERROR").reason, "expired");
  assert.equal((await w.socket(first)).reason, "expired");
  const guest = await w.attach(second, { name: "Jo" });
  assert.equal(guest.last("WELCOME").member, 2);
});

test("ten pending joins leave a separate resume grant and socket for every seat", async t => {
  const w = world(t), h = await w.host();
  const seats = [h.ws];
  for (let i = 1; i < 5; i++) seats.push(await w.attach(await w.join(h.code), { name: "Jo" }));
  const joins = [];
  for (let i = 0; i < 10; i++) {
    const open = await w.join(h.code);
    joins.push({ open, ws: await w.socket(open) });
  }
  assert.equal((await w.join(h.code)).reason, "busy");
  await seats[1].lose();
  const stale = await w.socket(await w.resume(h, seats[0]));
  const resumes = await Promise.all(seats.map(ws => w.resume(h, ws)));
  assert.equal(stale.last("ERROR").reason, "expired");
  const sockets = await Promise.all(resumes.map(open => w.socket(open)));
  const sixth = joins.pop();
  await sixth.ws.sendFrame("ATTACH", { proof: sixth.open.proof, name: "Alex" });
  const last = await w.resume(h, sixth.ws);
  resumes.push(last);
  sockets.push(await w.socket(last));
  for (const [i, ws] of sockets.entries()) {
    await ws.sendFrame("ATTACH", { proof: resumes[i].proof });
    assert.equal(ws.last("WELCOME").member, i + 1);
  }
  assert.equal(sockets[0].last("PEOPLE").members.length, 6);
});

test("invalid rates, private check fields, IDs and names cannot create a seat or invite", async t => {
  for (const invalid of [{ check: "a".repeat(42) }, { check: "z".repeat(43) }, { salt: "A".repeat(21) },
    { fpsMilli: 0 }, { fpsMilli: 1000001 }, { fpsMilli: "23976" }, { fpsMilli: 23.976 },
    { duration: -1 }, { movie: "tt123" }, { name: "Host" }, { name: "a\u202eb" }, { name: "界".repeat(22) }]) {
    const m = frame("ATTACH", { proof: nonce(), ...title(), name: "Test", ...invalid });
    assert.equal(parse(JSON.stringify(m), "attach").type, "ERROR");
  }
  const w = world(t);
  const ws = await w.attach(await w.create(), { name: "Alex", ...title(), check: "short" });
  assert.deepEqual(ws.frames.map(m => m.type), ["ERROR"]);
  assert.ok(ws.closed);
});

test("reject duplicate keys, extra fields, binary, oversized, bad UTF-8, bad version and browser requests", async t => {
  const w = world(t);
  for (const data of ['{"v":1,"type":"CREATE","v":1}', '{"v":1,"type":"CREATE","\\u0076":1}',
    '{"v":1,"type":"CREATE","extra":1}', " ".repeat(2049), frame("JOIN", { code: "OOO00000" })]) {
    assert.equal((await w.post(data)).reason, "invalid");
  }
  assert.equal(parse(new ArrayBuffer(8), "attach").reason, "invalid");
  assert.equal((await w.post({ type: "CREATE", v: 2 })).reason, "version");
  const bad = await w.request("open", { method: "POST", headers: { "Content-Type": "application/json" }, body: new Uint8Array([255]) });
  assert.equal((await bad.json()).reason, "invalid");
  const browser = await w.request("socket", { headers: { Origin: "https://test.invalid" } });
  assert.equal((await browser.json()).reason, "forbidden");
  assert.equal((await w.socket({ route: nonce(), slot: nonce() })).reason, "expired");
  assert.equal(w.env.ROOM.objects.size, 0);
});

test("per-address limits, actor limits, edge backstop and rolling expiry", async t => {
  const w = world(t);
  for (let i = 0; i < 5; i++) assert.equal((await w.join("0251")).reason, "expired");
  assert.equal((await w.join("0251")).reason, "throttled");
  w.tick(60000);
  assert.equal((await w.join("0251")).reason, "expired");
  const h = await w.host();
  for (let id = 1; id <= 3; id++) await h.ws.sendFrame("INVITE", { id, action: "new", term: 1 });
  assert.equal(h.ws.last("ERROR").reason, "throttled");
  for (let a = 1; a <= 6; a++) await h.ws.sendFrame("PING", { a, rev: 1 });
  assert.equal(h.ws.last("PONG").a, 5);
  assert.equal(h.ws.last("ERROR").reason, "throttled");
  for (let i = 0; i < 2; i++) {
    assert.equal((await w.create()).type, "OPEN");
    w.tick(10000);
  }
  assert.equal((await w.create()).reason, "throttled");
  w.tick(3600000);
  assert.equal((await w.create()).type, "OPEN");
  w.env.EDGE.limit = () => ({ success: false });
  assert.equal((await w.create()).reason, "throttled");
});

test("two live rooms per address including reservations, even after the hourly counter resets", async t => {
  const w = world(t), host = await w.host("2001:db8::1");
  const opens = await Promise.all([w.create("2001:db8::2"), w.create("2001:db8::3")]);
  assert.equal(opens.filter(o => o.reason === "busy").length, 1);
  await w.attach(opens.find(o => o.type === "OPEN"), { name: "Jo", ...title() });
  w.tick(3600000);
  w.env.DIRECTORY.objects.get("v1").restart();
  assert.equal((await w.create("2001:db8::4")).retryMs, 5 * 3600000);
  assert.equal((await w.create("2001:db8:0:1::1")).type, "OPEN");
  await host.ws.object.instance.alarm();
  assert.equal((await w.create("2001:db8::4")).type, "OPEN");
});

test("IPv6 aliases share their /64 for both edge and directory limits", async t => {
  const w = world(t), keys = [];
  w.env.EDGE.limit = ({ key }) => { keys.push(key); return { success: true }; };
  for (const addr of ["2001:DB8::1", "2001:0db8:0000:0000:abcd:ef01:2345:6789", "2001:db8::192.0.2.1"]) {
    assert.equal((await w.create(addr)).type, "OPEN");
    w.tick(10000);
  }
  assert.equal((await w.create("2001:db8::abcd:0:1:2")).reason, "throttled");
  for (let i = 0; i < 5; i++) assert.equal((await w.join("0251", "2001:db8::" + i)).reason, "expired");
  assert.equal((await w.join("0251", "2001:db8:0:0:1::")).reason, "throttled");
  assert.equal(new Set(keys).size, 1);
  assert.equal((await w.create("2001:db8:0:1::1")).type, "OPEN");
  assert.equal((await w.create("192.0.2.1")).type, "OPEN");
  assert.equal((await w.create("192.0.2.2")).type, "OPEN");
  assert.equal(new Set(keys).size, 4);
});

test("fresh digests per reservation and JOIN budget survive restart and expire on rolling deadlines", async t => {
  const w = world(t), ip = "192.0.2.10";
  w.tick(86400000 - 11000);
  await w.create(ip);
  w.tick(10000);
  for (let i = 0; i < 2; i++) await w.create(ip);
  for (let i = 0; i < 5; i++) await w.join("0251", ip);
  const dir = w.env.DIRECTORY.objects.get("v1");
  const attempts = () => dir.db.get("directory").attempts;
  assert.equal(new Set(attempts().map(a => a.hash)).size, 3);
  assert.equal(new Set(attempts().map(a => a.salt)).size, 3);
  assert.equal(Object.keys(dir.db.get("joins")).length, 1);
  const stored = JSON.stringify([...dir.db]);
  assert.ok(!stored.includes(ip) && !stored.includes(await digest(ip)));
  dir.restart();
  w.tick(1000);
  assert.equal((await w.create(ip)).retryMs, 3589000);
  assert.equal((await w.join("0251", ip)).reason, "throttled");
  w.tick(59000);
  await dir.instance.alarm();
  assert.equal(attempts().length, 3);
  w.tick(3540000);
  await dir.instance.alarm();
  assert.equal(attempts().length, 0);
  assert.ok(dir.db.has("joins"));
  w.tick(5 * 3600000 + 60000); // six hours after the one-minute block
  await dir.instance.alarm();
  assert.ok(!dir.db.has("joins"));
});

test("room recovers after eviction, no plaintext credentials in storage, no chat history", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "😀".repeat(16) });
  await guest.lose();
  const open = await w.resume(h, guest);
  const durable = JSON.stringify([...h.ws.object.db, ...w.env.DIRECTORY.objects.get("v1").db]);
  for (const value of [JSON.stringify(h.code), h.ws.last("WELCOME").resume, open.proof])
    assert.ok(!durable.includes(value));
  h.ws.object.restart();
  w.env.DIRECTORY.objects.get("v1").restart();
  const back = await w.attach(open);
  assert.equal(back.last("WELCOME").member, 2);
  assert.equal(back.last("TITLE").movie, "tt1234567");
  await back.sendFrame("CHAT", { id: 1, text: "unused fixture" });
  assert.ok(back.closed);
  assert.ok(!JSON.stringify(h.ws.saved).includes("unused fixture"));
  assert.ok(!JSON.stringify([...h.ws.object.db]).includes("unused fixture"));
});

test("a socket inconsistent with the stored seat fails closed", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Jo" });
  guest.saved.member = 1;
  h.ws.object.restart();
  await h.ws.sendFrame("PING", { a: 0, rev: 1 });
  assert.ok(h.ws.closed && guest.closed);
  assert.equal((await w.join(h.code)).reason, "expired");
});

test("attach and grant deadlines, repeated alarms, heartbeat expiry and empty closure", async t => {
  const w = world(t), h = await w.host();
  const open = await w.join(h.code);
  const ws = await w.socket(open);
  assert.equal(ws.frames.length, 0);
  w.tick(5000);
  await ws.object.instance.alarm();
  await ws.object.instance.alarm();
  assert.equal(ws.last("ERROR").reason, "timeout");
  assert.equal(h.ws.last("PEOPLE").members.length, 1);
  w.tick(5000);
  assert.equal((await w.socket(open)).reason, "expired");
  await h.ws.sendFrame("PING", { a: 10, rev: 1 });
  w.tick(35000);
  await h.ws.object.instance.alarm();
  assert.ok(h.ws.closed);
  assert.equal(h.ws.last("CLOSED"), undefined);
  assert.equal((await w.resume(h, h.ws)).type, "OPEN");
  w.tick(30000);
  await h.ws.object.instance.alarm();
  assert.equal((await w.socket(open)).reason, "expired");
  assert.equal(h.ws.object.db.size, 0);
});

test("ten simultaneous rooms, busy eleventh, live invites survive stop switch and capacity", async t => {
  const w = world(t);
  const rooms = await Promise.all(Array.from({ length: 10 }, (_, i) => w.host("addr" + i)));
  assert.equal(new Set(rooms.map(h => h.code)).size, 10);
  assert.equal((await w.create("extra")).reason, "busy");
  for (const h of rooms) assert.equal((await w.join(h.code)).type, "OPEN");
  await rooms[0].ws.sendFrame("END", { id: 1, term: 1, g: 1 });
  w.env.ALLOW_CREATES = "false";
  assert.equal((await w.create("extra")).reason, "busy");
  assert.equal((await w.join(rooms[1].code)).type, "OPEN");
  w.env.ALLOW_CREATES = "true";
  assert.equal((await w.create("extra")).type, "OPEN");
  w.tick(10000);
  assert.equal((await w.create("extra")).type, "OPEN");
});

test("elapsed plus completed hours, reserved headroom and midnight rollover split active rooms", async t => {
  const w = world(t);
  const hour = 3600000;
  w.tick(21 * hour);
  const rooms = await Promise.all(Array.from({ length: 9 }, (_, i) => w.host("addr" + i)));
  w.tick(2.5 * hour);
  await directory(w.env, "close", { route: rooms[0].route });
  assert.equal((await w.create("extra")).reason, "busy");
  w.tick(hour);
  w.env.DIRECTORY.objects.get("v1").restart();
  w.env.RESERVED_MINUTES = "1110";
  assert.equal((await w.create("extra")).reason, "busy");
  w.env.RESERVED_MINUTES = "0";
  assert.equal((await w.create("extra")).type, "OPEN");
});

test("held seats count toward six and a host can resume while its exclusive lease is vacant", async t => {
  const w = world(t), h = await w.host();
  const guests = [];
  for (let i = 0; i < 5; i++) guests.push(await w.attach(await w.join(h.code), { name: "Pat" }));
  await h.ws.lose();
  assert.equal(guests[0].last("HOST").member, 0);
  assert.equal((await w.join(h.code)).reason, "full");
  const back = await w.attach(await w.resume(h, h.ws));
  assert.equal(back.last("HOST").member, 1);
  assert.equal(back.last("PEOPLE").members.length, 6);
  await guests[0].sendFrame("LEAVE", { id: 1 });
  assert.equal((await w.join(h.code)).type, "OPEN");
});

test("silent host is detached while a live guest stays and stale lease expiry wins over resume", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Guest" });
  w.tick(30000);
  await guest.sendFrame("PING", { a: 10, rev: 1 });
  w.tick(5000);
  await h.ws.object.instance.alarm();
  assert.equal(guest.last("HOST").member, 0);
  assert.ok(h.ws.closed);
  w.tick(29000);
  const grant = await w.resume(h, h.ws);
  const pending = await w.socket(grant);
  w.tick(1000);
  await pending.sendFrame("ATTACH", { proof: grant.proof });
  assert.ok(!pending.last("WELCOME"));
  assert.equal(guest.last("CLOSED").reason, "noSuccessor");
});

test("passive joins and heartbeats do not renew an idle lobby, and old alarms cannot revive it", async t => {
  const w = world(t), h = await w.host();
  for (let i = 0; i < 19; i++) {
    w.tick(30000);
    await h.ws.sendFrame("PING", { a: i, rev: 1 });
  }
  const late = await w.attach(await w.join(h.code), { name: "Late" });
  w.tick(30000);
  await h.ws.object.instance.alarm();
  await h.ws.object.instance.alarm();
  assert.equal(late.last("CLOSED").reason, "idle");
  assert.equal((await w.join(h.code)).reason, "expired");
});

test("bounded pending sockets, expired creation, missing room state and reused grants fail closed", async t => {
  const w = world(t);
  const open = await w.create();
  await w.socket(open);
  assert.equal((await w.socket(open)).reason, "busy");
  w.tick(10000);
  assert.equal((await w.socket(open)).reason, "expired");
  const h = await w.host();
  const pending = await w.join(h.code);
  h.ws.close();
  h.ws.object.db.get("entry").live = undefined; // Missing both sockets and durable state.
  h.ws.object.restart();
  assert.equal((await w.socket(pending)).reason, "expired");
  assert.equal((await w.join(h.code)).reason, "expired");
});

test("six long names and probe data fit recovery attachments, no database write per warm probe", async t => {
  const w = world(t), open = await w.create(), name = "😀".repeat(16);
  const host = await w.attach(open, { name, ...title() });
  const seats = [host];
  for (let i = 0; i < 5; i++) seats.push(await w.attach(await w.join(host.last("INVITATION").code), { name }));
  const put = t.mock.method(host.object.ctx.storage, "put");
  for (const ws of seats) {
    for (let a = 0; a < 5; a++) await ws.sendFrame("PING", { a, rev: 1 });
    assert.equal(put.mock.callCount(), seats.indexOf(ws)); // Only the preceding TVs' first SNAPSHOT IDs.
    await ws.sendFrame("SNAPSHOT", { id: 1, g: 1, rev: 1 });
    await ws.sendFrame("SNAPSHOT", { id: 2, g: 1, rev: 1 });
    assert.equal(ws.last("ERROR").reason, "throttled");
  }
  for (const ws of seats.slice(1)) {
    await ws.sendFrame("STATUS", { id: 3, g: 1, rev: 1, phase: "fileReady", rtt: 1500 });
    await ws.sendFrame("READY", { id: 4, g: 1, rev: 1, value: true });
  }
  await host.sendFrame("START", { id: 3, term: 1, g: 1, rev: 1, seq: host.last("PEOPLE").seq, exclude: [] });
  w.tick(COUNTDOWN);
  await host.sendFrame("SEEK", { id: 5, term: 1, g: 1, rev: 2, media: 1234567 });
  for (const ws of seats) {
    for (let id = 6; id <= 9; id++)
      await ws.sendFrame("STATUS", { id, g: 1, rev: 3, phase: "buffering", rtt: 1500 });
    for (let id = 10; id <= 13; id += 3) {
      await ws.sendFrame("READY", { id, g: 1, rev: 3, value: true });
      await ws.sendFrame("END", { id: id + 1, term: 9, g: 1 });
      await ws.sendFrame("PLAY", { id: id + 2, g: 1, rev: 3 });
    }
    await ws.sendFrame("PAUSE", { id: 50, g: 2, rev: 3 });
    await ws.sendFrame("SNAPSHOT", { id: 51, g: 1, rev: 3 });
    assert.equal(ws.last("STATE").mode, "hold");
  }
  for (const m of host.object.db.get("entry").live.members)
    for (const key of ["status", "toggles", "controls", "pauses", "reads", "admin", "probes", "burst", "strikes"])
      assert.ok(!(key in m));
  const bytes = Math.max(...seats.map(ws => serialize(ws.saved).length));
  t.diagnostic("Largest synthetic six-TV mid-movie V8 attachment: " + bytes + " bytes");
  assert.ok(bytes < 16384);
  assert.equal(host.object.db.get("entry").live.timeline.state.mode, "hold");
  host.object.restart();
  await host.sendFrame("END", { id: 52, term: 1, g: 1 });
  assert.ok(seats.every(ws => ws.last("CLOSED").reason === "ended"));
});

test("directory request headroom and six-hour hard expiry are enforced on access", async t => {
  const w = world(t), h = await w.host();
  const store = w.env.DIRECTORY.objects.get("v1").db;
  store.get("directory").requests = 39998;
  assert.equal((await w.create("next")).type, "OPEN");
  assert.equal((await w.create("next")).reason, "busy");
  const grant = await w.join(h.code);
  assert.equal(grant.type, "OPEN");
  w.tick(6 * 3600000);
  assert.equal((await w.socket(grant)).reason, "expired");
  await h.ws.object.instance.alarm();
  assert.equal(h.ws.last("CLOSED").reason, "expired");
});

test("interrupted directory rotation cannot restore old grants or seats", async t => {
  const w = world(t), h = await w.host();
  const open = await w.join(h.code);
  const waiting = await w.socket(open);
  h.ws.object.db.get("entry").rotating = true;
  await directory(w.env, "replace", { route: h.route, version: 1 });
  h.ws.object.restart();
  await waiting.sendFrame("ATTACH", { proof: open.proof, name: "Guest" });
  assert.equal(waiting.last("WELCOME"), undefined);
  assert.ok(h.ws.closed);
  assert.equal((await w.socket(open)).reason, "expired");
});

test("grant role mismatch, stale host term, unauthenticated traffic and server busy paths", async t => {
  const w = world(t), h = await w.host();
  const pending = await w.socket(await w.join(h.code));
  await pending.sendFrame("PING", { a: 1, rev: 1 });
  assert.ok(pending.closed);
  assert.deepEqual(pending.frames.map(m => m.type), ["ERROR"]);
  const open = await w.join(h.code);
  const bad = await w.attach(open, { name: "Guest", ...title() });
  assert.equal(bad.last("ERROR").reason, "forbidden");
  assert.equal((await w.socket(open)).reason, "expired");
  await h.ws.sendFrame("END", { id: 1, term: 2, g: 1 });
  assert.equal(h.ws.last("ERROR").reason, "stale");
  for (let i = 0; i < 10; i++) assert.equal((await w.join(h.code)).type, "OPEN");
  assert.equal((await w.join(h.code)).reason, "busy");
  w.tick(10000);
  assert.equal((await w.join(h.code)).type, "OPEN");
});

test("a timed-out partial POST cannot reserve a room", async t => {
  const w = world(t);
  const body = new ReadableStream({
    start(controller) { controller.enqueue(new TextEncoder().encode(JSON.stringify(frame("CREATE")))); },
  });
  const req = new Request("https://test.invalid/open", {
    method: "POST", body, duplex: "half", headers: { "Content-Type": "application/json" },
  });
  t.mock.method(globalThis, "setTimeout", fn => { queueMicrotask(fn); });
  assert.equal((await (await worker.fetch(req, w.env)).json()).reason, "timeout");
  assert.equal(w.env.ROOM.objects.size, 0);
});

test("repeated throttling detaches an abusive seat and preserves other viewers", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "B" });
  for (let id = 1; id <= 4; id++) await guest.sendFrame("SNAPSHOT", { id, g: 1, rev: 1 });
  assert.ok(guest.closed);
  assert.equal(guest.frames.filter(m => m.reason === "throttled").length, 3);
  assert.equal(guest.last("CLOSED"), undefined);
  assert.equal(h.ws.last("PEOPLE").members[1][2], "reconnecting");
  assert.ok(!h.ws.closed);
  const back = await w.attach(await w.resume(h, guest));
  assert.equal(back.last("WELCOME").member, 2);
});
