import assert from "node:assert/strict";
import test from "node:test";
import { COUNTDOWN } from "../src/reduce.js";
import { pair, world } from "../test-support/world.js";

// Rehearse both rooms on one clock. Never put the room code, route or payload in diagnostics.
test("two full rooms and four phones echo all 80 rounds including round 53 after wake", async t => {
  const w = world(t), rooms = [], ids = new Map();
  w.env.PAIR = { limit: () => ({ success: true }) };
  async function send(ws, type, fields) {
    const id = (ids.get(ws) ?? 0) + 1;
    ids.set(ws, id);
    await ws.sendFrame(type, type === "ATTACH" ? fields : { id, ...fields });
    assert.equal(ws.last("ERROR")?.reason, undefined, type);
  }
  const ref = tv => ({ g: 1, rev: tv.last("STATE").rev });
  const status = (tv, phase) => send(tv, "STATUS", { ...ref(tv), phase, rtt: 50 });
  for (let i = 0; i < 2; i++) {
    const { ws: host, code, route } = await w.host();
    const tvs = [host];
    for (let j = 1; j < 6; j++) {
      const tv = await w.attach(await w.join(code), { name: "界".repeat(20) + "TV0" + j });
      tvs.push(tv);
      await status(tv, "fileReady");
      await send(tv, "READY", { ...ref(tv), value: true });
    }
    await send(host, "START", { ...ref(host), term: 1, seq: host.last("PEOPLE").seq, exclude: [] });
    rooms.push({ host, tvs, route, phones: [] });
  }
  w.tick(COUNTDOWN + 200);
  for (const { host, tvs, route, phones } of rooms) {
    for (const tv of tvs) await status(tv, "watching");
    for (const tv of tvs.slice(0, 2)) phones.push(await pair(w, route, tv, send));
    await send(host, "SEEK", { ...ref(host), term: 1, media: 300000 });
    for (const tv of tvs) await status(tv, "buffered");
    assert.equal(host.last("STATE").mode, "running");
  }
  for (let step = 1; step <= 80; step++) {
    w.tick(step === 52 ? 15298 : step === 53 ? 14702 : 15000);
    const a = Date.now();
    await Promise.all(rooms.map(async ({ host, tvs, phones }, i) => {
      if (step === 53) host.object.restart();
      const clients = [...tvs, ...phones];
      await Promise.all(clients.map(async (ws, index) => {
        const seat = index < 6 ? "TV " + (index + 1) : "phone " + (index - 5);
        await ws.sendFrame("PING", index < 6 ? { a, rev: ref(ws).rev } : { a });
        assert.equal(ws.last("PONG")?.a, a, `round ${step} room ${i + 1} ${seat}`);
      }));
      if (step % 4 === 0) {
        await send(host, "SNAPSHOT", ref(host));
        assert.equal(host.last("PEOPLE").members.length, 6);
        assert.equal(host.last("STATE").mode, "running");
        await send(tvs[1], "REACT", { emoji: 3 });
        await send(phones[0], "CHAT", { text: "Hello" });
        for (const ws of clients) assert.equal(ws.last("MESSAGE").seq, step / 2);
      }
    }));
  }
  for (const { host, tvs, phones } of rooms) {
    await send(host, "END", { g: 1, term: 1 });
    assert.ok([...tvs, ...phones].every(ws => ws.closed));
  }
});
