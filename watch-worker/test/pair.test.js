import assert from "node:assert/strict";
import { serialize } from "node:v8";
import test from "node:test";
import { COUNTDOWN } from "../src/reduce.js";
import { world, title } from "../test-support/world.js";
import { frame, nonce, parse } from "../src/wire.js";

const origin = "https://test.invalid";
async function setup(t, duration) {
  const w = world(t), h = await w.host(undefined, duration), tv = h.ws;
  w.env.PAIR = { limit: () => ({ success: true }) };
  const guest = await w.attach(await w.join(h.code), { name: "Jo" });
  const post = async (m, headers) => (await w.request("pair", {
    method: "POST", headers: { Origin: origin, "Content-Type": "application/json",
      "CF-Connecting-IP": "2001:db8::99", ...headers },
    body: m instanceof Uint8Array ? m : JSON.stringify(m),
  })).json();
  async function offer(ws = tv, id = 1) {
    await ws.sendFrame("PHONE", { id, action: "offer" });
    return frame("PAIR", { route: h.route, challenge: ws.last("PAIR_OFFER").challenge });
  }
  async function scan(ws, id) {
    const grant = await post(await offer(ws, id));
    const phone = await w.socket(grant, true);
    await phone.sendFrame("ATTACH", { proof: grant.proof });
    return phone;
  }
  async function pair() {
    const phone = await scan();
    const request = phone.last("PAIR_CHECK").request;
    await tv.sendFrame("CONFIRM", { id: 2, request, allow: true });
    await phone.sendFrame("CONFIRM", { id: 1, request, allow: true });
    assert.equal(phone.last("PAIRED").active, true);
    return phone;
  }
  return { w, h, tv, guest, post, offer, scan, pair };
}

test("bursty and delayed heartbeats leave an approved phone connected", async t => {
  const { w, tv, pair } = await setup(t);
  const phone = await pair();
  for (const delay of [15000, 9000, 1, 0, 1000]) {
    w.tick(delay);
    await phone.sendFrame("PING", { a: Date.now() });
    assert.ok(!phone.closed && tv.object.instance.pairs.phone(1) === phone);
  }
  assert.equal(phone.frames.filter(m => m.type === "PONG").length, 2);
});

test("unknown parser phases never acquire TV commands", () => {
  const pause = JSON.stringify(frame("PAUSE", { id: 2, g: 1, rev: 1 }));
  for (const phase of ["social", "other", undefined]) assert.equal(parse(pause, phase).type, "ERROR");
});

for (const failure of ["no upgrade", "timeout", "bad proof", "close"]) {
  test("spent scan clears the TV on " + failure, async t => {
    const { w, tv, post, offer } = await setup(t);
    const grant = await post(await offer());
    if (failure === "no upgrade") w.tick(10000);
    else {
      const phone = await w.socket(grant, true);
      if (failure === "timeout") w.tick(5000);
      if (failure === "bad proof") await phone.sendFrame("ATTACH", { proof: nonce() });
      if (failure === "close") await phone.lose();
    }
    await tv.object.instance.alarm();
    assert.equal(tv.last("PAIRED")?.active, false);
    assert.equal((await w.socket(grant, true)).reason, "expired");
  });
}

test("separate origins, operations, rate binding, routes, strict UTF-8 and one-use grants", async t => {
  const { w, tv, offer, post } = await setup(t);
  const m = await offer();
  assert.equal(JSON.stringify(tv.saved).includes(m.challenge), false);
  for (const Origin of ["null", "", "https://wrong.invalid"]) assert.equal((await post(m, { Origin })).reason, "forbidden");
  assert.equal((await post(m, { Cookie: "test" })).reason, "forbidden");
  assert.equal((await post(frame("CREATE"))).reason, "invalid");
  assert.equal((await post(new Uint8Array([0xc0, 0x80]))).reason, "invalid");
  assert.equal((await w.post(m)).reason, "invalid");
  assert.equal((await post({ ...m, member: 1 })).reason, "invalid");
  assert.equal((await post({ ...m, route: (await w.host("elsewhere")).route })).reason, "pairExpired");
  const [grant, replay] = (await Promise.all([post(m), post(m)])).sort((a, b) => b.type.localeCompare(a.type));
  assert.equal(grant.type, "OPEN");
  assert.equal(replay.reason, "pairExpired");
  for (const Origin of ["", "https://wrong.invalid"]) {
    const bad = await w.request("phone", { headers: { Origin, Upgrade: "websocket",
      "Sec-WebSocket-Protocol": ["wt1", grant.route, grant.slot].join(", ") } });
    assert.equal((await bad.json()).reason, "forbidden");
  }
  assert.equal((await w.socket(grant)).reason, "expired");
  assert.equal((await w.socket(await w.create("new"), true)).reason, "expired");
  const phone = await w.socket(grant, true);
  await phone.sendFrame("ATTACH", { proof: nonce() });
  assert.ok(phone.closed);
  assert.equal((await w.socket(grant, true)).reason, "expired");
  w.env.PAIR.limit = () => ({ success: false });
  assert.equal((await post(m)).reason, "throttled");
});

test("both independently approve the same private digits, wrong seat and duplicate approval do nothing", async t => {
  const { w, tv, guest, scan } = await setup(t);
  await guest.sendFrame("PHONE", { id: 1, action: "offer" });
  assert.equal(guest.last("ERROR").reason, "forbidden");
  const phone = await scan();
  const check = tv.last("PAIR_CHECK");
  assert.match(check.comparison, /^[0-9]{4}$/);
  assert.deepEqual(phone.frames, [{ ...check, remainingMs: 60000 }]);
  assert.equal(guest.last("PAIR_CHECK"), undefined);
  assert.deepEqual(Object.keys(phone.saved).sort(), ["phone", "request"]);
  const consent = { id: 2, request: check.request, allow: true };
  await guest.sendFrame("CONFIRM", consent);
  assert.equal(guest.last("ERROR").reason, "pairExpired");
  await phone.sendFrame("CONFIRM", consent);
  tv.object.restart();
  await phone.sendFrame("CONFIRM", consent);
  assert.equal(tv.object.instance.pairs.phone(1), undefined);
  assert.equal(phone.last("PAIRED"), undefined);
  await tv.sendFrame("CONFIRM", consent);
  assert.deepEqual(tv.last("PAIRED"), frame("PAIRED", { member: 1, active: true }));
  assert.equal(phone.last("PAIRED").member, 1);
  assert.equal(phone.last("PAIRED").name, "Alex");
  assert.deepEqual(Object.keys(phone.last("PAIRED")).sort(), ["active", "member", "name", "resume", "type", "v"]);
  assert.equal(guest.last("PAIRED"), undefined);
  w.tick(1100);
  await tv.sendFrame("PHONE", { id: 3, action: "offer" });
  assert.equal(tv.last("ERROR").reason, "forbidden");
  await tv.sendFrame("PHONE", { id: 4, action: "revoke" });
  assert.deepEqual(phone.last("PAIRED"), frame("PAIRED", { member: 1, active: false }));
  assert.ok(phone.closed && !tv.closed);
});

test("pending phone cannot act as a TV or use chat, and closing never removes the TV", async t => {
  const { w, tv, scan } = await setup(t);
  for (const [index, command] of ["CHAT", "PAUSE", "SNAPSHOT", "LEAVE"].entries()) {
    w.tick(1200);
    const phone = await scan(tv, index + 1);
    const fields = command === "CHAT" ? { text: "No" } : command === "LEAVE" ? {} : { g: 1, rev: 1 };
    await phone.sendFrame(command, { id: 1, ...fields });
    assert.ok(phone.closed && !tv.closed);
    assert.equal(tv.last("MESSAGE"), undefined);
    assert.equal(phone.last("TITLE"), undefined);
    assert.equal(tv.last("PAIRED").active, false);
  }
});

test("new offer kills old challenge, in-flight upgrade and stale comparison, denial clears both ends", async t => {
  const { w, tv, offer, scan, post } = await setup(t);
  const old = await offer();
  const next = await offer(tv, 2);
  assert.equal((await post(old)).reason, "pairExpired");
  const pending = await w.socket(await post(next), true);
  w.tick(1200);
  const first = await scan(tv, 3);
  assert.ok(pending.closed);
  const second = await scan(tv, 4);
  assert.ok(first.closed);
  w.tick(1200);
  await tv.sendFrame("CONFIRM", { id: 5, request: first.last("PAIR_CHECK").request, allow: true });
  assert.equal(tv.last("ERROR").reason, "pairExpired");
  await second.sendFrame("CONFIRM", { id: 1, request: second.last("PAIR_CHECK").request, allow: false });
  assert.ok(second.closed);
  assert.equal(tv.last("PAIRED").active, false);
});

test("expiry at the exact original deadline wins over approval, heartbeat cannot extend it", async t => {
  const { w, tv, post, offer } = await setup(t);
  const m = await offer();
  for (let n = 0; n < 3; n++) {
    w.tick(19000);
    await tv.sendFrame("PING", { a: Date.now(), rev: 1 });
  }
  const grant = await post(m);
  assert.equal(grant.until, Date.now() + 3000);
  const phone = await w.socket(grant, true);
  await phone.sendFrame("ATTACH", { proof: grant.proof });
  const yes = { id: 2, request: phone.last("PAIR_CHECK").request, allow: true };
  assert.equal(phone.last("PAIR_CHECK").remainingMs, 3000);
  await phone.sendFrame("CONFIRM", yes);
  w.tick(3000);
  await tv.sendFrame("CONFIRM", yes);
  assert.ok(phone.closed);
  assert.equal(tv.last("ERROR").reason, "pairExpired");
  assert.equal((await post(m)).reason, "pairExpired");
});

test("phone survives object sleep and a title change, never receives TV state or powers", async t => {
  const { w, tv, guest, pair } = await setup(t, 12000);
  const phone = await pair();
  w.tick(1100);
  await guest.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "fileReady", rtt: 40 });
  await guest.sendFrame("READY", { id: 2, g: 1, rev: 1, value: true });
  await tv.sendFrame("START", { id: 3, g: 1, rev: 1, term: 1, seq: tv.last("PEOPLE").seq, exclude: [] });
  w.tick(COUNTDOWN + 12000);
  tv.object.restart();
  await tv.sendFrame("SET_TITLE", { id: 4, term: 1, g: 1, rev: 3, ...title() });
  assert.equal(tv.last("TITLE").g, 2);
  await phone.sendFrame("PING", { a: 9 });
  assert.equal(phone.last("PONG").rev, 0);
  assert.equal(tv.object.instance.pairs.phone(1), phone);
  assert.ok(phone.frames.every(m => ["PAIR_CHECK", "PAIRED", "CHAT_READY", "PONG", "ACK"].includes(m.type)));
  await phone.sendFrame("END", { id: 4, term: 1, g: 2 });
  assert.ok(phone.closed && !tv.closed);
  assert.equal(tv.last("PAIRED").active, true);
});

const rejoin = (h, phone) => frame("PHONE_RESUME", { route: h.route, proof: phone.last("PAIRED").resume });

for (const action of ["revoke", "exit", "TV revoke", "room end"]) {
  test("revoke both ends on " + action, async t => {
    const { w, h, tv, pair, post } = await setup(t);
    const phone = await pair();
    const login = rejoin(h, phone);
    const inflight = await post(login);
    const pending = await w.socket(inflight, true);
    w.tick(1100);
    if (action === "revoke") await phone.sendFrame("PHONE", { id: 2, action });
    if (action === "TV revoke") await tv.sendFrame("PHONE", { id: 3, action: "revoke" });
    if (action === "room end") await tv.sendFrame("END", { id: 3, g: 1, term: 1 });
    if (action === "exit") await tv.sendFrame("LEAVE", { id: 3 });
    assert.ok(phone.closed && pending.closed);
    assert.equal(tv.object.instance.pairs.phone(1), undefined);
    assert.equal((await post(login)).type, "ERROR");
    if (action !== "room end") assert.equal(tv.last("PAIRED").active, false);
  });
}

test("60 s phone stall and sleep retain only a digest and need no new comparison", async t => {
  const { w, h, tv, pair, post } = await setup(t);
  const phone = await pair(), login = rejoin(h, phone);
  assert.equal(login.proof.length, 22);
  assert.ok(!JSON.stringify([tv.saved, phone.saved, ...tv.object.db.values(), tv.frames]).includes(login.proof));
  for (let i = 0; i < 4; i++) {
    w.tick(15000);
    await tv.sendFrame("PING", { a: i, rev: 1 });
  }
  assert.ok(phone.closed && tv.last("PAIRED").active);
  tv.object.restart();
  assert.equal((await post({ ...login, proof: nonce() })).reason, "pairExpired");
  assert.equal((await w.post(login)).reason, "invalid");
  const grant = await post(login);
  const next = await w.socket(grant, true);
  await next.sendFrame("ATTACH", { proof: grant.proof });
  assert.deepEqual(next.frames.map(f => f.type), ["PAIRED", "CHAT_READY"]);
  assert.deepEqual(next.last("PAIRED"), frame("PAIRED", { member: 1, active: true, name: "Alex" }));
  assert.equal((await w.socket(grant, true)).reason, "expired");
  await phone.sendFrame("PHONE", { id: 3, action: "revoke" });
  assert.equal(tv.object.instance.pairs.phone(1), next);
  await next.lose();
  await tv.sendFrame("PHONE", { id: 3, action: "revoke" });
  assert.equal((await post(login)).reason, "pairExpired");
});

test("same-seat TV resume preserves the grant, final loss of the seat revokes it", async t => {
  const { w, h, tv, pair, post, guest } = await setup(t);
  const phone = await pair(), login = rejoin(h, phone);
  await guest.lose();
  await tv.lose();
  tv.object.restart();
  assert.equal((await post(login)).reason, "busy");
  const back = await w.attach(await w.resume(h, tv));
  assert.equal(back.last("WELCOME").paired, true);
  const grant = await post(login);
  const active = await w.socket(grant, true);
  await active.sendFrame("ATTACH", { proof: grant.proof });
  assert.equal(active.last("PAIRED").active, true);
  const newer = await w.attach(await w.resume(h, back));
  assert.equal(newer.last("WELCOME").paired, true);
  await newer.lose();
  w.tick(30000);
  assert.equal((await post(login)).type, "ERROR");
});

test("a previous phone proof cannot attach after another phone is approved", async t => {
  const { w, h, tv, pair, post, scan } = await setup(t);
  const prior = await pair(), login = rejoin(h, prior);
  await tv.sendFrame("PHONE", { id: 3, action: "revoke" });
  w.tick(1100);
  const current = await scan(tv, 4);
  const yes = { allow: true, request: current.last("PAIR_CHECK").request };
  await current.sendFrame("CONFIRM", { id: 1, ...yes });
  await tv.sendFrame("CONFIRM", { id: 5, ...yes });
  assert.equal((await post(login)).reason, "pairExpired");
  assert.equal(tv.object.instance.pairs.phone(1), current);
});

test("only the latest phone socket works, binary input and repeated CONFIRM detach only the socket", async t => {
  const { w, h, tv, pair, post } = await setup(t);
  const phone = await pair(), login = rejoin(h, phone);
  for (const command of ["binary", "CONFIRM"]) {
    const grant = await post(login);
    const next = await w.socket(grant, true);
    await next.sendFrame("ATTACH", { proof: grant.proof });
    assert.ok(phone.closed);
    assert.equal(tv.object.instance.pairs.phone(1), next);
    if (command === "binary") await tv.object.instance.webSocketMessage(next, new ArrayBuffer(5));
    else await next.sendFrame("CONFIRM", { id: 2, request: 1, allow: true });
    assert.ok(next.closed && !tv.closed);
  }
});

test("asset CSP names only the current secure socket origin for older Safari", async t => {
  const w = world(t);
  w.env.ASSETS = { fetch: () => new Response("fixture", { headers: { "Cache-Control": "no-store" } }) };
  const page = await w.request("");
  assert.match(page.headers.get("Content-Security-Policy"), /connect-src 'self' wss:\/\/test\.invalid;/);
  assert.equal(page.headers.get("Cache-Control"), "no-store");
});

test("only a confirmed guest phone gets its own roster name, including on resume", async t => {
  const { w, h, tv, post, scan } = await setup(t);
  const name = "界".repeat(20) + "😃"; // Exactly 64 UTF-8 bytes.
  const guest = await w.attach(await w.join(h.code), { name });
  await guest.sendFrame("STATUS", { id: 1, phase: "fileReady", rtt: 50, g: 1, rev: 1 });
  const phone = await scan(guest, 2);
  const yes = { request: phone.last("PAIR_CHECK").request, allow: true };
  await phone.sendFrame("CONFIRM", { id: 1, ...yes });
  assert.ok(phone.frames.every(m => !("name" in m)));
  await guest.sendFrame("CONFIRM", { id: 3, ...yes });
  assert.equal(phone.last("PAIRED").name, tv.last("PEOPLE").members[2][1]);
  const login = rejoin(h, phone);
  await phone.lose();
  assert.equal((await post({ ...login, name: "Other" })).reason, "invalid");
  const open = await post(login);
  const back = await w.socket(open, true);
  await back.sendFrame("ATTACH", { proof: open.proof });
  assert.deepEqual(back.last("PAIRED"), frame("PAIRED", { member: 3, active: true, name }));
});

test("six pairs fit attachments and removal revokes only that seat", async t => {
  const { w, h, tv, guest, pair, scan } = await setup(t);
  const phones = [await pair()];
  for (let i = 2; i <= 6; i++) {
    const seat = i === 2 ? guest : await w.attach(await w.join(h.code), { name: "界".repeat(21) });
    await seat.sendFrame("STATUS", { id: 1, phase: "fileReady", rtt: 50, g: 1, rev: 1 });
    const phone = await scan(seat, 2);
    const consent = { request: phone.last("PAIR_CHECK").request, allow: true };
    await phone.sendFrame("CONFIRM", { id: 1, ...consent });
    await seat.sendFrame("CONFIRM", { id: 3, ...consent });
    assert.equal(phone.last("PAIRED").member, i);
    phones.push(phone);
  }
  const size = serialize(tv.saved).length;
  t.diagnostic("TV attachment Node v8 bytes " + size);
  assert.ok(size < 16384);
  w.tick(1100);
  await tv.sendFrame("REMOVE", { id: 3, term: 1, member: 2 });
  assert.deepEqual(phones.map(p => !!p.closed), [false, true, false, false, false, false]);
});
