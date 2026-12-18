import assert from "node:assert/strict";
import test from "node:test";
import { screening, world, pair } from "../test-support/world.js";
import { COUNTDOWN } from "../src/reduce.js";

test("ten minutes of two-TV playback write only existing liveness alarms", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  const room = h.ws.object, storage = room.ctx.storage;
  for (const [ws, id] of [[h.ws, 2], [guest, 3]])
    await ws.sendFrame("STATUS", { id, g: 1, rev: 2, phase: "watching", rtt: 40 });
  const put = t.mock.method(storage, "put"), alarm = t.mock.method(storage, "setAlarm");
  for (let second = 1; second <= 600; second++) {
    w.tick(1000);
    if (storage.getAlarm() <= Date.now()) await room.instance.alarm();
    if (second % 15 === 0) {
      room.restart(); // hibernation between probes
      for (const ws of [h.ws, guest]) {
        await ws.sendFrame("PING", { a: second, rev: 2 });
        assert.equal(ws.last("PONG").a, second);
      }
    }
  }
  t.diagnostic(`600 seconds: ${put.mock.callCount()} puts and ${alarm.mock.callCount()} alarm writes`);
  assert.equal(put.mock.callCount(), 0);
  assert.ok(alarm.mock.callCount() <= 21);
});

function restart(w, h) {
  const room = h.ws.object;
  // Deployment reset: no socket attachment survives and no close event is delivered.
  for (const socket of room.ctx.getWebSockets()) socket.close();
  room.restart();
  w.env.DIRECTORY.objects.get("v1").restart();
}

test("socketless lobby restart recovers order and title, never renews a lost seat", async t => {
  const w = world(t), h = await w.host();
  const guest = await w.attach(await w.join(h.code), { name: "Jo" });
  await guest.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "fileReady", rtt: 40 });
  await guest.sendFrame("READY", { id: 2, g: 1, rev: 1, value: true });
  restart(w, h);
  const back = await w.attach(await w.resume(h, guest));
  assert.deepEqual(back.last("TITLE"), guest.last("TITLE"));
  assert.deepEqual(back.last("STATE"), guest.last("STATE"));
  assert.equal(back.last("WELCOME").nextId, 3);
  assert.deepEqual(back.last("PEOPLE").members, [
    [1, "Alex", "reconnecting", false, false], [2, "Jo", "joined", false, false],
  ]);
  w.tick(15000);
  restart(w, h);
  const again = await w.attach(await w.resume(h, back));
  assert.equal(again.last("HOST").until, Date.now() + 15000);
  w.tick(15000);
  assert.equal((await w.resume(h, h.ws)).reason, "expired");
  assert.equal(again.last("HOST").member, 2);
});

test("mid-play reset keeps the latest anchor, host term, admission, chat window and sequence", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  await guest.sendFrame("PAUSE", { id: 3, g: 1, rev: 2 });
  await h.ws.sendFrame("PLAY", { id: 2, g: 1, rev: 3 });
  for (const [ws, n] of [[guest, 4], [h.ws, 3]])
    await ws.sendFrame("STATUS", { id: n, g: 1, rev: 4, phase: "buffered", rtt: 40 });
  w.tick(1000);
  w.env.PAIR = { limit: () => ({ success: true }) };
  let id = 4;
  const phone = await pair(w, h.route, h.ws, (ws, type, fields) =>
    ws.sendFrame(type, type === "ATTACH" ? fields : { id: id++, ...fields }));
  await phone.sendFrame("CHAT", { id: id++, text: "No replay" });
  assert.equal(guest.last("MESSAGE").seq, 1);
  restart(w, h);
  const host = await w.attach(await w.resume(h, h.ws));
  const back = await w.attach(await w.resume(h, guest));
  assert.equal(host.last("HOST").term, 2);
  assert.equal(host.last("WELCOME").paired, true);
  assert.equal(back.last("MESSAGE"), undefined);
  assert.equal(back.last("STATE").rev, 6);
  assert.equal(back.last("STATE").mode, "hold");
  assert.equal(back.last("STATE").media, 1500);
  assert.ok(back.last("PEOPLE").members.every(m => m[4]));
  assert.equal(host.object.instance.live.members[0].chatSlots.length, 1);
  assert.ok(!JSON.stringify([...host.object.db]).includes("No replay"));
  await back.sendFrame("STATUS", { id: 5, g: 1, rev: 6, phase: "fileReady", rtt: 40 });
  await back.sendFrame("REACT", { id: 6, emoji: 0 });
  assert.equal(back.last("REACTION").seq, 2);
  assert.equal((await w.resume(h, guest)).reason, "expired");
});

test("closing creates with abrupt socket loss preserves the running room until End", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 2000);
  w.env.ALLOW_CREATES = "false";
  restart(w, h);
  assert.equal((await w.create()).reason, "busy");
  const back = await w.attach(await w.resume(h, guest));
  const hold = back.last("STATE");
  assert.equal(hold.mode, "hold");
  assert.equal(hold.media, 2000);
  const report = (ws, id, phase, rev = hold.rev) => ws.sendFrame("STATUS", { id, g: 1, rev, phase, rtt: 50 });
  await report(back, 3, "fileReady");
  await report(back, 4, "buffered");
  w.tick(2400);
  back.object.restart();
  const host = await w.attach(await w.resume(h, h.ws));
  assert.deepEqual(host.last("STATE"), hold);
  await report(host, 2, "checking");
  await report(host, 3, "fileReady");
  assert.deepEqual(back.last("STATE"), hold);
  await report(host, 4, "buffered");
  assert.deepEqual(back.last("STATE"), { ...hold, rev: hold.rev + 1, at: Date.now() });
  await report(back, 5, "buffered", hold.rev + 1);
  await report(host, 5, "buffered", hold.rev + 1);
  assert.equal(back.last("STATE").at, Date.now() + 500);
  assert.equal(back.last("STATE").media, 2000);
  assert.deepEqual(host.last("STATE"), back.last("STATE"));
  assert.equal(back.last("HOST").member, 1);
  assert.equal((await w.join(h.code)).type, "OPEN");
  await host.sendFrame("END", { id: 6, term: 2, g: 1 });
  assert.equal(back.last("CLOSED").reason, "ended");
  assert.equal(host.object.db.size, 0);
});

test("a missing peer cannot extend or reopen the deployment barrier after its cap", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  restart(w, h);
  const host = await w.attach(await w.resume(h, h.ws));
  const hold = host.last("STATE");
  await host.sendFrame("STATUS", { id: 2, g: 1, rev: hold.rev, phase: "fileReady", rtt: 50 });
  await host.sendFrame("STATUS", { id: 3, g: 1, rev: hold.rev, phase: "buffered", rtt: 50 });
  assert.deepEqual(host.last("STATE"), hold);
  w.tick(15000);
  await host.object.instance.alarm();
  const start = host.last("STATE");
  assert.equal(start.mode, "running");
  w.tick(1000);
  const back = await w.attach(await w.resume(h, guest));
  await back.sendFrame("STATUS", { id: 3, g: 1, rev: start.rev, phase: "checking", rtt: 50 });
  await back.sendFrame("STATUS", { id: 4, g: 1, rev: start.rev, phase: "fileReady", rtt: 50 });
  assert.deepEqual(host.last("STATE"), start);
  assert.equal(host.last("PEOPLE").members[1][2], "catching");
});

test("a reset between PHONE_RESUME and ATTACH needs the simulated TV back before chat", async t => {
  const { rebindScreens } = await import("../fixtures/phone-reconnect.js");
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  w.env.PAIR = { limit: () => ({ success: true }) };
  let id = 3;
  const phone = await pair(w, h.route, h.ws, (ws, type, fields) =>
    ws.sendFrame(type, type === "ATTACH" ? fields : { id: id++, ...fields }));
  await guest.sendFrame("REACT", { id: 3, emoji: 3 });
  await phone.sendFrame("CHAT", { id: id++, text: "Film night" });
  assert.equal(guest.last("MESSAGE").seq, 2);
  const resume = async () => (await w.request("pair", { method: "POST",
    headers: { Origin: "https://test.invalid", "Content-Type": "application/json" },
    body: JSON.stringify({ v: 1, type: "PHONE_RESUME", route: h.route, proof: phone.last("PAIRED").resume }),
  })).json();
  await phone.lose();
  w.tick(2000);
  const pending = await w.socket(await resume(), true);
  restart(w, h);
  assert.ok(pending.closed);
  w.tick(4000);
  assert.equal((await resume()).reason, "busy");

  function client(ws) {
    let seq = ws.last("WELCOME").nextId;
    return {
      closed: ws.closed, WELCOME: ws.last("WELCOME"), TITLE: ws.last("TITLE"),
      recover: () => w.resume(h, ws),
      status: phase => ws.sendFrame("STATUS", { id: seq++, g: 1, rev: ws.last("STATE").rev, phase, rtt: 50 }),
      expect(type, matches) { const state = ws.last(type); assert.ok(matches(state)); return state; },
    };
  }
  await rebindScreens([client(h.ws), client(guest)], async grant => client(await w.attach(grant)));
  const grant = await resume(), back = await w.socket(grant, true);
  await back.sendFrame("ATTACH", { proof: grant.proof });
  assert.deepEqual(back.frames.map(m => m.type), ["PAIRED", "CHAT_READY"]);
  assert.equal(back.last("PAIRED").member, 1);
  assert.equal(back.last("CHAT_READY").value, true);
  await back.sendFrame("CHAT", { id: 1, text: "Back here" });
  assert.equal(back.last("MESSAGE").seq, 3);
});

test("losing every socket mid-jump keeps start intent and invalidates prior landings", async t => {
  const { w, h, guest } = await screening(t);
  w.tick(COUNTDOWN + 1000);
  await h.ws.sendFrame("SEEK", { id: 2, g: 1, rev: 2, term: 1, media: 12000 });
  const hold = guest.last("STATE");
  await h.ws.sendFrame("STATUS", { id: 3, g: 1, rev: 3, phase: "buffered", rtt: 10 });
  restart(w, h);
  const host = await w.attach(await w.resume(h, h.ws));
  assert.deepEqual(host.last("STATE"), hold);
  await host.sendFrame("STATUS", { id: 4, g: 1, rev: 3, phase: "fileReady", rtt: 10 });
  await host.sendFrame("SEEK", { id: 5, g: 1, rev: 3, term: 2, media: 6000 });
  await host.sendFrame("STATUS", { id: 6, g: 1, rev: 4, phase: "buffered", rtt: 10 });
  assert.equal(host.last("STATE").mode, "hold");
  const back = await w.attach(await w.resume(h, guest));
  await back.sendFrame("STATUS", { id: 3, g: 1, rev: 4, phase: "fileReady", rtt: 10 });
  await back.sendFrame("STATUS", { id: 4, g: 1, rev: 4, phase: "buffered", rtt: 10 });
  assert.equal(host.last("STATE").mode, "running");
  assert.equal(host.last("STATE").media, 6000);
  assert.deepEqual(back.last("STATE"), host.last("STATE"));
});
