import assert from "node:assert/strict";
import { serialize } from "node:v8";
import test from "node:test";
import { world, title } from "../test-support/world.js";
import { frame, nonce } from "../src/wire.js";

const origin = "https://test.invalid";
async function setup(t) {
  const w = world(t), h = await w.host(), tv = h.ws;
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
  assert.deepEqual(phone.last("PAIRED"), frame("PAIRED", { member: 1, active: true }));
  assert.equal(guest.last("PAIRED"), undefined);
  w.tick(1100);
  await tv.sendFrame("PHONE", { id: 3, action: "offer" });
  assert.equal(tv.last("ERROR").reason, "forbidden");
  await tv.sendFrame("PHONE", { id: 4, action: "revoke" });
  assert.equal(phone.last("PAIRED").active, false);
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
  const { w, tv, pair } = await setup(t);
  const phone = await pair();
  w.tick(15000);
  tv.object.restart();
  await tv.sendFrame("SET_TITLE", { id: 3, term: 1, g: 1, rev: 1, ...await title() });
  assert.equal(tv.last("TITLE").g, 2);
  await phone.sendFrame("PING", { a: 9 });
  assert.equal(phone.last("PONG").rev, 0);
  assert.equal(tv.object.instance.pairs.phone(1), phone);
  assert.ok(phone.frames.every(m => ["PAIR_CHECK", "PAIRED", "CHAT_READY", "PONG", "ACK"].includes(m.type)));
  await phone.sendFrame("END", { id: 4, term: 1, g: 2 });
  assert.ok(phone.closed && !tv.closed);
  assert.equal(tv.last("PAIRED").active, false);
});

for (const action of ["revoke", "phone loss", "TV loss", "replace", "silence", "exit"]) {
  test("revoke both ends on " + action, async t => {
    const { w, h, tv, pair } = await setup(t);
    const phone = await pair();
    if (action === "revoke") await phone.sendFrame("PHONE", { id: 2, action });
    if (action === "phone loss") await phone.lose();
    if (action === "TV loss") await tv.lose();
    if (action === "replace") await w.attach(await w.resume(h, tv));
    if (action === "exit") await tv.sendFrame("LEAVE", { id: 3 });
    if (action === "silence") {
      w.tick(20000);
      await tv.sendFrame("PING", { a: 1, rev: 1 });
      w.tick(15000);
      await tv.object.instance.alarm();
      assert.ok(!tv.closed);
    }
    assert.ok(phone.closed);
    assert.equal(tv.object.instance.pairs.phone(1), undefined);
    assert.equal(tv.last("PAIRED").active, false);
  });
}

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
