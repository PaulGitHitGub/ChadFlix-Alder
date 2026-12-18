import test from "node:test";
import assert from "node:assert/strict";
import { world } from "../test-support/world.js";

// The thirteenth two-TV pass: a removed guest tried its two old codes, then the right new one, and was told
// "Too Many Tries" for minutes. An address was blocked from its third wrong code, remembered for six hours.
// It is now blocked from its fifth, and wrong codes short of a block are forgotten after ten minutes. A right code
// does not clear them, and an address that reached a block is still remembered for six hours.
const MINUTE = 60000;
const wrong = h => h.code === "0000" ? "0001" : "0000";
// Time passes with the host's heartbeat every 15 s, so the room is still there to join.
async function pass(w, h, ms) {
  for (let left = ms; left > 0; left -= 15000) {
    w.tick(Math.min(left, 15000));
    await h.ws.sendFrame("PING", { a: Date.now(), rev: 1 });
  }
}

test("a removed guest who tries two old codes and then the new one is in at once", async t => {
  const w = world(t);
  assert.equal((await w.join("0000", "guest")).reason, "expired"); // the pass before, three hours earlier
  w.tick(180 * MINUTE);
  const h = await w.host("host"), first = h.code;
  const guest = await w.attach(await w.join(first, "guest"), { name: "Jo" });
  w.tick(10000);
  await h.ws.sendFrame("PING", { a: 1, rev: 1 });
  await h.ws.sendFrame("INVITE", { id: 1, term: 1, action: "new" });
  const second = h.code;
  w.tick(10000);
  await h.ws.sendFrame("PING", { a: 2, rev: 1 });
  await h.ws.sendFrame("REMOVE", { id: 2, term: 1, member: guest.last("WELCOME").member });
  assert.equal(guest.last("CLOSED").reason, "removed");
  assert.equal(new Set([first, second, h.code]).size, 3);
  for (const old of [first, second]) assert.equal((await w.join(old, "guest")).reason, "expired");
  assert.equal((await w.join(h.code, "guest")).type, "OPEN");
});

test("the fifth wrong code inside ten minutes blocks an address, the fourth does not", async t => {
  const w = world(t), h = await w.host("host"), miss = wrong(h);
  for (let i = 0; i < 4; i++) {
    assert.equal((await w.join(miss, "four")).reason, "expired");
    assert.equal((await w.join(miss, "five")).reason, "expired");
    await pass(w, h, 2 * MINUTE);
  }
  assert.equal((await w.join(miss, "five")).reason, "expired"); // its fifth, eight minutes after its first
  const blocked = await w.join(h.code, "five");
  assert.deepEqual([blocked.reason, blocked.retryMs], ["throttled", MINUTE]);
  assert.equal((await w.join(h.code, "four")).type, "OPEN");
  // The wait doubles with each wrong code after it, as before.
  await pass(w, h, MINUTE);
  assert.equal((await w.join(miss, "five")).reason, "expired");
  assert.equal((await w.join(h.code, "five")).retryMs, 2 * MINUTE);
});

test("wrong codes are forgotten ten minutes after the last one", async t => {
  const w = world(t), h = await w.host("host"), miss = wrong(h);
  for (const ip of ["early", "late"]) for (let i = 0; i < 4; i++) assert.equal((await w.join(miss, ip)).reason, "expired");
  await pass(w, h, 10 * MINUTE - 15000);
  w.tick(14999);
  assert.equal((await w.join(miss, "early")).reason, "expired"); // a moment short: still its fifth
  assert.equal((await w.join(miss, "early")).reason, "throttled");
  w.tick(1);
  for (let i = 0; i < 4; i++) assert.equal((await w.join(miss, "late")).reason, "expired");
  // This lobby has idled out by now: a room made this minute stands for the right code.
  assert.equal((await w.join((await w.host("other")).code, "late")).type, "OPEN");
});

test("a right code does not start an address's count again, so one address cannot use up everyone's tries", async t => {
  const w = world(t), h = await w.host("host"), miss = wrong(h);
  for (let i = 0; i < 4; i++) assert.equal((await w.join(miss, "guest")).reason, "expired");
  assert.equal((await w.join(h.code, "guest")).type, "OPEN");
  assert.equal((await w.join(miss, "guest")).reason, "expired"); // still its fifth
  assert.equal((await w.join(h.code, "guest")).reason, "throttled");
  // Four wrong and one right, round after round for most of ten minutes: the blocks let three more wrong ones through.
  for (let i = 0; i < 39; i++) {
    await pass(w, h, 15000);
    await w.join(i % 5 ? miss : h.code, "guest");
  }
  assert.equal(w.env.DIRECTORY.objects.get("v1").db.get("directory").misses.length, 8);
  assert.equal((await w.join(h.code, "friend")).type, "OPEN");
});

test("an address that reached a block is remembered past the ten minutes", async t => {
  const w = world(t), h = await w.host("host"), miss = wrong(h);
  for (let i = 0; i < 5; i++) assert.equal((await w.join(miss, "guest")).reason, "expired");
  w.tick(30 * MINUTE);
  const later = await w.host("other"); // the first lobby has idled out
  assert.equal((await w.join(later.code, "guest")).type, "OPEN"); // a right code is not held back
  assert.equal((await w.join(wrong(later), "guest")).reason, "expired");
  assert.equal((await w.join(later.code, "guest")).retryMs, 2 * MINUTE); // its sixth, not its first
});

// Counts written by the earlier rule, a block's included: the TVs of the pass before start clean.
for (const [misses, retry] of [[4, 2], [8, 30]]) {
  test(`a count of ${misses} kept under the six-hour rule is dropped, not carried into this one`, async t => {
    const w = world(t);
    await w.join("0000", "guest");
    const dir = w.env.DIRECTORY.objects.get("v1");
    const joins = dir.db.get("joins");
    Object.assign(Object.values(joins)[0], { misses, retry: Date.now() + retry * MINUTE, until: Date.now() + 360 * MINUTE });
    dir.db.set("joins", joins);
    dir.restart();
    w.tick(355 * MINUTE); // in the last minutes of its six hours too
    const h = await w.host("host"), miss = wrong(h);
    for (let i = 0; i < 2; i++) assert.equal((await w.join(miss, "guest")).reason, "expired");
    assert.equal((await w.join(h.code, "guest")).type, "OPEN");
  });
}
