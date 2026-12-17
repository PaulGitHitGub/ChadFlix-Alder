import test from "node:test";
import assert from "node:assert/strict";
import worker, { Directory, Room } from "../src/index.js";
import { digest, frame, nonce, parse } from "../src/wire.js";
import { directory } from "../src/directory.js";

// In-memory adapters for the two Worker-only WebSocket APIs and Durable Object input gates.
// All requests go to fetch handlers in this process. No listener or external fetch.
globalThis.Response = class extends Response {
  constructor(body, init) {
    if (init?.status !== 101) super(body, init);
    else {
      super(null, { headers: init.headers });
      Object.defineProperty(this, "status", { value: 101 });
      this.webSocket = init.webSocket;
    }
  }
};
globalThis.WebSocketPair = class {
  constructor() {
    this[0] = this[1] = {
      frames: [], send(text) { assert.ok(Buffer.byteLength(text) <= 2048); this.frames.push(JSON.parse(text)); },
      last(type) { return this.frames.findLast(m => m.type === type); },
      serializeAttachment(data) { this.saved = structuredClone(data); },
      deserializeAttachment() { return structuredClone(this.saved); },
      close() { this.closed = true; },
    };
  }
};

function namespace(Type, env) {
  const objects = new Map();
  return {
    objects, idFromName: value => value,
    get(id) {
      if (!objects.has(id)) {
        const db = new Map(), sockets = [];
        let alarm = null, serial = Promise.resolve();
        const ctx = {
          storage: {
            get: k => structuredClone(db.get(k)), put: (k, v) => db.set(k, structuredClone(v)),
            delete: k => db.delete(k), getAlarm: () => alarm, setAlarm: at => { alarm = at; },
            deleteAlarm: () => { alarm = null; },
          },
          acceptWebSocket: ws => sockets.push(ws), getWebSockets: () => sockets.filter(ws => !ws.closed),
          blockConcurrencyWhile(fn) { serial = serial.then(fn); return serial; },
        };
        objects.set(id, { ctx, db, restart() { this.instance = new Type(ctx, env); } });
        objects.get(id).restart();
      }
      const object = objects.get(id);
      return { fetch: (url, options) => object.instance.fetch(new Request(url, options)) };
    },
  };
}

const title = async () => ({ movie: "tt1234567", duration: 7200000, salt: nonce(), check: await digest(nonce()) });
function world(t) {
  let now = Date.UTC(2026, 11, 16);
  t.mock.method(Date, "now", () => now);
  const env = { ALLOW_CREATES: "true", EDGE: { limit: () => ({ success: true }) } };
  env.DIRECTORY = namespace(Directory, env);
  env.ROOM = namespace(Room, env);
  const request = (path, options) => worker.fetch(new Request("https://test.invalid/" + path, options), env);
  const post = async (message, ip = "test") => (await request("open", {
    method: "POST", headers: { "Content-Type": "application/json", "CF-Connecting-IP": ip },
    body: typeof message === "string" ? message : JSON.stringify(message),
  })).json();
  const create = ip => post(frame("CREATE"), ip);
  const join = (code, ip) => post(frame("JOIN", { code }), ip);
  const resume = (host, ws) => {
    const { member, resume: proof } = ws.last("WELCOME");
    return post(frame("RESUME", { route: host.route, member, proof, g: 1, rev: 1 }));
  };
  async function socket(route) {
    const response = await request("socket", { headers: { Upgrade: "websocket", "Sec-WebSocket-Protocol": "wt1, " + route } });
    if (response.status !== 101) return response.json();
    assert.equal(response.headers.get("Sec-WebSocket-Protocol"), "wt1");
    const ws = response.webSocket;
    ws.object = env.ROOM.objects.get(route);
    ws.sendFrame = (type, fields = {}) => ws.object.instance.webSocketMessage(ws, JSON.stringify(frame(type, fields)));
    ws.lose = () => { ws.close(); return ws.object.instance.webSocketClose(ws); };
    return ws;
  }
  async function attach(open, fields = {}) {
    assert.equal(open.type, "OPEN");
    const ws = await socket(open.route);
    await ws.sendFrame("ATTACH", { proof: open.proof, ...fields });
    return ws;
  }
  async function host(ip) {
    const open = await create(ip);
    const ws = await attach(open, { name: "Alex", ...await title() });
    return { route: open.route, ws, get code() { return ws.last("INVITATION").code; } };
  }
  return { env, request, post, create, join, resume, socket, attach, host, tick: ms => { now += ms; } };
}

test("eight symbols, normalized entry, no membership before ATTACH, exactly one last seat", async t => {
  const w = world(t), h = await w.host();
  assert.match(h.code, /^[2-9A-HJ-NP-Z]{8}$/);
  const formatted = h.code.slice(0, 4).toLowerCase() + " - " + h.code.slice(4);
  for (let i = 0; i < 4; i++) await w.attach(await w.join(formatted), { name: "Sam" });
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
  assert.equal(guest.last("TITLE").check, h.ws.last("TITLE").check);
});

test("bound single-use grants, replacement invalidates old codes and unspent opens", async t => {
  const w = world(t), h = await w.host(), old = h.code;
  const grant = await w.join(old);
  const other = await w.host("other");
  const wrong = await w.attach({ ...grant, route: other.route }, { name: "B" });
  assert.equal(wrong.last("ERROR").reason, "expired");
  const guest = await w.attach(grant, { name: "B" });
  assert.equal((await w.attach(grant, { name: "B" })).last("ERROR").reason, "expired");
  const pending = await w.join(old);
  const rotate = { id: 1, term: 1, action: "new" };
  await guest.sendFrame("INVITE", rotate);
  assert.equal(guest.last("ERROR").reason, "forbidden");
  await h.ws.sendFrame("INVITE", rotate);
  const replacement = h.code;
  assert.notEqual(replacement, old);
  await h.ws.sendFrame("INVITE", rotate);
  assert.equal(h.code, replacement);
  assert.equal((await w.join(old)).reason, "expired");
  assert.equal((await w.attach(pending, { name: "B" })).last("ERROR").reason, "expired");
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
  assert.equal((await w.attach(oldResume)).last("ERROR").reason, "expired");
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
  assert.equal((await w.resume(h, back)).reason, "expired");
  assert.equal(h.ws.last("PEOPLE").members.length, 1);
});

test("removal revokes a pending resume, replaces the code and frees the seat", async t => {
  const w = world(t), h = await w.host(), code = h.code;
  const guest = await w.attach(await w.join(code), { name: "B" });
  const pending = await w.resume(h, guest);
  await h.ws.sendFrame("REMOVE", { id: 1, term: 1, member: 2 });
  assert.equal(guest.last("CLOSED").reason, "removed");
  assert.equal((await w.attach(pending)).last("ERROR").reason, "expired");
  assert.notEqual(h.code, code);
  assert.equal(h.ws.last("PEOPLE").members.length, 1);
});

test("invalid file checks, salt, IDs and names cannot create a seat or invite", async t => {
  for (const invalid of [{ check: "a".repeat(42) }, { check: "z".repeat(43) }, { salt: "A".repeat(21) },
    { duration: -1 }, { movie: "tt123" }, { name: "Host" }, { name: "a\u202eb" }, { name: "界".repeat(22) }]) {
    const m = frame("ATTACH", { proof: nonce(), ...await title(), name: "Test", ...invalid });
    assert.equal(parse(JSON.stringify(m), "attach").type, "ERROR");
  }
  const w = world(t);
  const ws = await w.attach(await w.create(), { name: "Alex", ...await title(), check: "short" });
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
  assert.equal((await w.socket(nonce())).reason, "expired");
  assert.equal(w.env.ROOM.objects.size, 0);
});

test("per-address limits, actor limits, edge backstop and rolling expiry", async t => {
  const w = world(t);
  for (let i = 0; i < 5; i++) assert.equal((await w.join("AAAAAAAA")).reason, "expired");
  assert.equal((await w.join("AAAAAAAA")).reason, "throttled");
  w.tick(60000);
  assert.equal((await w.join("AAAAAAAA")).reason, "expired");
  const h = await w.host();
  for (let i = 0; i < 2; i++) assert.equal((await w.create()).type, "OPEN");
  assert.equal((await w.create()).reason, "throttled");
  for (let id = 1; id <= 3; id++) await h.ws.sendFrame("INVITE", { id, action: "new", term: 1 });
  assert.equal(h.ws.last("ERROR").reason, "throttled");
  for (let a = 1; a <= 6; a++) await h.ws.sendFrame("PING", { a, rev: 1 });
  assert.equal(h.ws.last("PONG").a, 5);
  assert.equal(h.ws.last("ERROR").reason, "throttled");
  w.tick(3600000);
  assert.equal((await w.create()).type, "OPEN");
  w.env.EDGE.limit = () => ({ success: false });
  assert.equal((await w.create()).reason, "throttled");
});

test("attachments recover after eviction, no plaintext credentials in storage, no chat history", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "😀".repeat(16) });
  await guest.lose();
  const open = await w.resume(h, guest);
  const durable = JSON.stringify([...h.ws.object.db, ...w.env.DIRECTORY.objects.get("v1").db]);
  for (const value of [h.code, h.ws.last("WELCOME").resume, open.proof, h.ws.last("TITLE").check, "Alex", "tt1234567"])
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

test("conflicting recovery copies fail closed", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Jo" });
  guest.saved.room.seq++;
  h.ws.object.restart();
  await h.ws.sendFrame("PING", { a: 0, rev: 1 });
  assert.ok(h.ws.closed && guest.closed);
  assert.equal((await w.join(h.code)).reason, "expired");
});

test("attach and grant deadlines, repeated alarms, heartbeat expiry and empty closure", async t => {
  const w = world(t), h = await w.host();
  const open = await w.join(h.code);
  const ws = await w.socket(h.route);
  assert.equal(ws.frames.length, 0);
  w.tick(5000);
  await ws.object.instance.alarm();
  await ws.object.instance.alarm();
  assert.equal(ws.last("ERROR").reason, "timeout");
  assert.equal(h.ws.last("PEOPLE").members.length, 1);
  w.tick(5000);
  assert.equal((await w.attach(open, { name: "Jo" })).last("ERROR").reason, "expired");
  await h.ws.sendFrame("PING", { a: 10, rev: 1 });
  w.tick(35000);
  await h.ws.object.instance.alarm();
  assert.ok(h.ws.closed);
  assert.equal((await w.socket(h.route)).reason, "expired");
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
  const pending = await w.socket(h.route);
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

test("bounded pending sockets, expired creation, missing attachments and reused grants fail closed", async t => {
  const w = world(t);
  const open = await w.create();
  for (let i = 0; i < 12; i++) await w.socket(open.route);
  assert.equal((await w.socket(open.route)).reason, "busy");
  w.tick(10000);
  assert.equal((await w.socket(open.route)).reason, "expired");
  const h = await w.host();
  const pending = await w.join(h.code);
  h.ws.close();
  h.ws.object.restart();
  assert.equal((await w.socket(pending.route)).reason, "expired");
  assert.equal((await w.join(h.code)).reason, "expired");
});

test("six long names and probe data fit recovery attachments, no database write per warm probe", async t => {
  const w = world(t), open = await w.create(), name = "😀".repeat(16);
  const host = await w.attach(open, { name, ...await title() });
  const seats = [host];
  for (let i = 0; i < 5; i++) seats.push(await w.attach(await w.join(host.last("INVITATION").code), { name }));
  const put = t.mock.method(host.object.ctx.storage, "put");
  for (const ws of seats) {
    for (let a = 0; a < 5; a++) await ws.sendFrame("PING", { a, rev: 1 });
    await ws.sendFrame("SNAPSHOT", { id: 1, g: 1, rev: 1 });
    await ws.sendFrame("SNAPSHOT", { id: 2, g: 1, rev: 1 });
    assert.equal(ws.last("ERROR").reason, "throttled");
  }
  const bytes = Math.max(...seats.map(ws => Buffer.byteLength(JSON.stringify(ws.saved))));
  t.diagnostic("Largest synthetic six-TV attachment JSON: " + bytes + " bytes");
  assert.ok(bytes < 16384);
  assert.equal(put.mock.callCount(), 0);
  host.object.restart();
  await host.sendFrame("END", { id: 3, term: 1, g: 1 });
  assert.ok(seats.every(ws => ws.last("CLOSED").reason === "ended"));
});

test("directory request headroom and six-hour hard expiry are enforced on access", async t => {
  const w = world(t), h = await w.host();
  const store = w.env.DIRECTORY.objects.get("v1").db;
  store.get("directory").requests = 79999;
  assert.equal((await w.create("next")).reason, "busy");
  assert.equal((await w.join(h.code)).type, "OPEN");
  w.tick(6 * 3600000);
  assert.equal((await w.socket(h.route)).reason, "expired");
  await h.ws.object.instance.alarm();
  assert.equal(h.ws.last("CLOSED").reason, "expired");
});

test("interrupted directory rotation cannot restore old grants or seats", async t => {
  const w = world(t), h = await w.host();
  const open = await w.join(h.code);
  const waiting = await w.socket(open.route);
  h.ws.object.db.get("entry").rotating = true;
  await directory(w.env, "replace", { route: h.route, version: 1 });
  h.ws.object.restart();
  await waiting.sendFrame("ATTACH", { proof: open.proof, name: "Guest" });
  assert.equal(waiting.last("WELCOME"), undefined);
  assert.ok(h.ws.closed);
  assert.equal((await w.socket(h.route)).reason, "expired");
});

test("grant role mismatch, stale host term, unauthenticated traffic and server busy paths", async t => {
  const w = world(t), h = await w.host();
  const pending = await w.socket(h.route);
  await pending.sendFrame("PING", { a: 1, rev: 1 });
  assert.ok(pending.closed);
  assert.deepEqual(pending.frames.map(m => m.type), ["ERROR"]);
  const open = await w.join(h.code);
  const bad = await w.attach(open, { name: "Guest", ...await title() });
  assert.equal(bad.last("ERROR").reason, "forbidden");
  assert.equal((await w.attach(open, { name: "Guest" })).last("ERROR").reason, "expired");
  await h.ws.sendFrame("END", { id: 1, term: 2, g: 1 });
  assert.equal(h.ws.last("ERROR").reason, "stale");
  for (let i = 0; i < 16; i++) assert.equal((await w.join(h.code)).type, "OPEN");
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
  assert.equal(h.ws.last("PEOPLE").members[1][2], "reconnecting");
  assert.ok(!h.ws.closed);
});
