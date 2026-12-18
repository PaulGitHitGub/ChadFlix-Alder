import test from "node:test";
import assert from "node:assert/strict";
import { world } from "../test-support/world.js";
import { digest } from "../src/wire.js";

// Only replace the two-byte draw. Keep routing, grant and address material independent.
function draws(t, ...numbers) {
  const original = crypto.getRandomValues.bind(crypto);
  t.mock.method(crypto, "getRandomValues", bytes => {
    if (bytes.length !== 2) return original(bytes);
    const n = numbers.shift();
    assert.ok(Number.isInteger(n));
    bytes[0] = n >> 8;
    bytes[1] = n & 255;
    return bytes;
  });
}

test("uniform draw retries out-of-range, active, rotated and recently closed codes", async t => {
  const w = world(t);
  draws(t, 60000, 0, 10000, 59999, 20000, 10001, 30000, 40001, 2, 0);
  const first = await w.host(), other = await w.host();
  assert.equal(first.code, "0000");
  assert.equal(other.code, "9999");
  await first.ws.sendFrame("INVITE", { id: 1, term: 1, action: "new" });
  assert.equal(first.code, "0001");
  await first.ws.sendFrame("END", { id: 2, term: 1, g: 1 });
  w.env.DIRECTORY.objects.get("v1").restart();
  const fresh = await w.host();
  assert.equal(fresh.code, "0002");
  assert.equal((await w.join("0000")).reason, "expired");
  assert.equal((await w.join("0001")).reason, "expired");
  w.tick(3600000);
  assert.equal((await w.host("different")).code, "0000");
});

// The twelfth two-TV pass: the code read in the first host's lobby was refused 22 minutes later, with the room
// live. The host had changed: a guest made host has no code, asks for one, and that retired the one given out.
test("a code given out before the host changed joins for as long as the room lives", async t => {
  const w = world(t);
  draws(t, 1, 2, 1, 2, 3, 4, 1, 2, 3, 4, 5, 5, 4, 2, 1, 6);
  const h = await w.host(), first = h.code;
  const guest = await w.attach(await w.join(first), { name: "Jo" });
  await h.ws.lose();
  w.tick(30000);
  await guest.sendFrame("PING", { a: 1, rev: 1 });
  assert.deepEqual([guest.last("HOST").member, guest.last("HOST").term], [2, 2]);
  await guest.sendFrame("INVITE", { id: 1, term: 2, action: "new" });
  const second = guest.last("INVITATION").code;
  assert.deepEqual([first, second], ["0001", "0002"]);
  // The first host, back by the code it read in its own lobby; and anyone with the new host's.
  const back = await w.attach(await w.join(first), { name: "Alex" });
  assert.equal(back.last("WELCOME").member, 3);
  assert.equal((await w.join(second)).type, "OPEN");
  // Neither is another room's to give while this one answers to it.
  const other = await w.host("other");
  assert.equal(other.code, "0003");
  // And again when the host changes again.
  await guest.lose();
  w.tick(30000);
  await back.sendFrame("PING", { a: 1, rev: 1 });
  assert.deepEqual([back.last("HOST").member, back.last("HOST").term], [3, 3]);
  await back.sendFrame("INVITE", { id: 1, term: 3, action: "new" });
  assert.equal(back.last("INVITATION").code, "0004");
  for (const code of [first, second, "0004"]) assert.equal((await w.join(code)).type, "OPEN", code);
  // A removal is what ends a code: the removed TV knows every one of them.
  const late = await w.attach(await w.join(first), { name: "Sam" });
  w.tick(10000);
  await back.sendFrame("PING", { a: 2, rev: 1 });
  await back.sendFrame("REMOVE", { id: 2, term: 3, member: late.last("WELCOME").member });
  assert.equal(late.last("CLOSED").reason, "removed");
  assert.equal(back.last("INVITATION").code, "0005");
  for (const code of [first, second, "0004"]) assert.equal((await w.join(code, code)).reason, "expired", code);
  assert.equal((await w.join("0005")).type, "OPEN");
  // Ended, none of its codes is given to another room within the hour.
  await back.sendFrame("END", { id: 3, g: 1, term: 3 });
  assert.equal((await w.host("third")).code, "0006");
});

test("hard expiry retires the previous code, including on the first access after expiry", async t => {
  const w = world(t);
  draws(t, 87, 87, 88);
  assert.equal((await w.host()).code, "0087");
  w.tick(6 * 3600000);
  assert.equal((await w.host()).code, "0088");
});

test("backoff gates correct guesses too, survives restart, and never blocks credentialed RESUME", async t => {
  const w = world(t), h = await w.host(), ip = "2001:db8::1";
  const miss = h.code === "0000" ? "0001" : "0000";
  for (let i = 0; i < 5; ++i) assert.equal((await w.join(miss, ip)).reason, "expired");
  assert.equal((await w.join(h.code, "2001:db8:0:ffff::2")).reason, "throttled");
  const guest = await w.attach(await w.join(h.code, "2001:db8:1:1::2"), { name: "Guest" });
  await guest.lose();
  assert.equal((await w.resume(h, guest)).type, "OPEN");
  for (const minutes of [1, 2, 4, 8, 16, 30, 30]) {
    w.env.DIRECTORY.objects.get("v1").restart();
    const refusal = await w.join(h.code, "2001:db8::2");
    assert.equal(refusal.reason, "throttled");
    assert.equal(refusal.retryMs, minutes * 60000);
    w.tick(minutes * 60000 - 1);
    assert.equal((await w.join(miss, ip)).retryMs, 1);
    w.tick(1);
    assert.equal((await w.join(miss, ip)).reason, "expired");
  }
  // Remembered until ten minutes after that block, and no longer.
  w.tick(40 * 60000 - 1);
  assert.equal((await w.join(miss, ip)).reason, "expired");
  assert.equal((await w.join(miss, ip)).retryMs, 1800000);
  w.tick(40 * 60000);
  for (let i = 0; i < 5; ++i) assert.equal((await w.join(miss, ip)).reason, "expired");
  assert.equal((await w.join(miss, ip)).retryMs, 60000);
});

test("global rolling miss gate survives unload and leaves creation and resume independent", async t => {
  const w = world(t), h = await w.host();
  const miss = h.code === "0000" ? "0001" : "0000";
  for (let i = 0; i < 30; i++) assert.equal((await w.join(miss, "group" + i)).reason, "expired");
  const dir = w.env.DIRECTORY.objects.get("v1");
  dir.restart();
  assert.equal((await w.join(h.code, "fresh")).retryMs, 600000);
  assert.equal((await w.resume(h, h.ws)).type, "OPEN");
  assert.equal((await w.create("fresh")).type, "OPEN");
  w.tick(599999);
  assert.equal((await w.join(miss)).retryMs, 1);
  w.tick(1);
  assert.equal((await w.join(miss)).reason, "expired");
});

test("a right code clears an address's wrong ones, a block is not lifted by knowing one, and nothing readable is stored", async t => {
  const w = world(t), h = await w.host();
  const miss = h.code === "0000" ? "0001" : "0000";
  for (let i = 0; i < 4; i++) await w.join(miss);
  assert.equal((await w.join(h.code)).type, "OPEN");
  for (let i = 0; i < 4; i++) assert.equal((await w.join(miss)).reason, "expired");
  assert.equal((await w.join(h.code)).type, "OPEN");
  const db = w.env.DIRECTORY.objects.get("v1").db;
  assert.equal(db.get("directory").misses.length, 8);
  assert.deepEqual(Object.values(db.get("joins")).map(a => [a.recent.length, a.misses]), [[10, 0]]);
  for (let i = 0; i < 5; i++) assert.equal((await w.join(miss)).reason, "expired");
  w.env.DIRECTORY.objects.get("v1").restart();
  assert.equal((await w.join(h.code)).retryMs, 60000);
  w.tick(60000);
  assert.equal((await w.join(h.code)).type, "OPEN");
  assert.equal((await w.join(miss)).reason, "expired");
  assert.equal((await w.join(h.code)).type, "OPEN");
  assert.equal(db.get("directory").misses.length, 14);
  assert.equal((await w.join(h.code, "friend")).type, "OPEN");
  assert.ok(!JSON.stringify([...db]).includes(await digest(h.code)));
  assert.ok(!JSON.stringify([...db]).includes(w.env.LOOKUP_SECRET));
  delete w.env.LOOKUP_SECRET;
  assert.equal((await w.join(h.code)).reason, "busy");
  assert.equal((await w.create()).reason, "busy");
});

test("busy rotation, cooldown and lifetime cap retain the current invitation and grants", async t => {
  const w = world(t), h = await w.host(), code = h.code, grant = await w.join(code);
  const rotate = id => h.ws.sendFrame("INVITE", { id, term: 1, action: "new" });
  const original = crypto.getRandomValues.bind(crypto);
  const fake = t.mock.method(crypto, "getRandomValues", bytes => bytes.length === 2 ? bytes.fill(255) : original(bytes));
  await rotate(1);
  assert.equal(h.ws.frames.at(-1).reason, "busy");
  fake.mock.restore();
  h.ws.object.restart();
  assert.equal(h.code, code);
  const guest = await w.attach(grant, { name: "Taylor" });
  assert.ok(guest.last("WELCOME"));
  await rotate(2);
  const next = h.code;
  assert.notEqual(next, code);
  w.tick(1000);
  await h.ws.sendFrame("REMOVE", { id: 3, term: 1, member: 2 });
  assert.equal(h.ws.frames.at(-1).retryMs, 9000);
  assert.ok(!guest.closed);
  assert.equal(h.code, next);
  for (let i = 0; i < 29; i++) {
    w.tick(10000);
    await h.ws.sendFrame("PING", { a: i, rev: 1 });
    await rotate(i + 4);
    assert.equal(h.ws.frames.at(-1).type, "ACK");
  }
  h.ws.object.restart();
  await rotate(33);
  assert.equal(h.ws.frames.at(-1).reason, "busy");
  assert.equal((await w.join(h.code)).type, "OPEN");
});

test("clock probes and single missed heartbeat allowance survive object sleep", async t => {
  const w = world(t), h = await w.host();
  let a = 0;
  const probe = async () => {
    h.ws.object.restart();
    await h.ws.sendFrame("PING", { a: ++a, rev: 1 });
    return h.ws.frames.at(-1).type;
  };
  for (let i = 0; i < 5; i++) assert.equal(await probe(), "PONG");
  assert.equal(await probe(), "ERROR");
  w.tick(15000);
  assert.equal(await probe(), "PONG");
  w.tick(3000);
  assert.equal(await probe(), "PONG");
  w.tick(3000);
  assert.equal(await probe(), "ERROR");
  w.tick(10000);
  for (let i = 0; i < 5; i++) { assert.equal(await probe(), "PONG"); w.tick(150); }
});

test("valid lookups also spend the rolling per-address budget", async t => {
  const w = world(t);
  await w.join("0000");
  w.tick(600000 - 1000);
  const h = await w.host();
  for (let i = 0; i < 18; i++) {
    const seat = await w.attach(await w.join(h.code), { name: "Sam" });
    await seat.sendFrame("LEAVE", { id: 1 });
  }
  w.tick(1000); // The miss would have been forgotten by now. None of these recent successes has expired.
  const limit = await w.join(h.code);
  assert.equal(limit.reason, "throttled");
  assert.equal(limit.retryMs, 59000);
  assert.equal((await w.resume(h, h.ws)).type, "OPEN");
});
