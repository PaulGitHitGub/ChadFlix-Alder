// Explicit, local-only 3c rehearsal. Uses the integrated pairing and social handlers.
// Never substitute a network transport. No cloud quota or real user data is needed.
import { mock } from "node:test";
import { world } from "../test-support/world.js";
import { frame, parse } from "../src/wire.js";

function check(condition) { if (!condition) throw Error(); }
globalThis.fetch = () => { throw Error(); };
const rooms = 10, seats = 6, steps = 480, cadence = 15000, setup = 4000;
const duration = 3595000;
const ids = new Map();
let frames = 0, requests = 0, alarms = 0;

async function send(ws, type, fields = {}) {
  check(!ws.closed && ++frames <= 62000);
  if (type !== "PING" && type !== "ATTACH") {
    fields.id = (ids.get(ws) ?? 0) + 1;
    ids.set(ws, fields.id);
  }
  await ws.sendFrame(type, fields);
  check(!ws.last("ERROR"));
}

const ref = tv => ({ g: tv.last("TITLE").g, rev: tv.last("STATE").rev });
async function ready(tv) {
  await send(tv, "STATUS", { ...ref(tv), phase: "fileReady", rtt: 40 });
  await send(tv, "READY", { ...ref(tv), value: true });
}
async function start(h) {
  await send(h, "START", { ...ref(h), term: 1, seq: h.last("PEOPLE").seq, exclude: [] });
  check(h.last("STATE").mode === "running");
}

async function pair(w, route, tv) {
  await send(tv, "PHONE", { action: "offer" });
  const { challenge } = tv.last("PAIR_OFFER");
  const grant = await (await w.request("pair", { method: "POST",
    headers: { Origin: "https://test.invalid", "Content-Type": "application/json" },
    body: JSON.stringify(frame("PAIR", { route, challenge })) })).json();
  check(grant.type === "OPEN");
  const phone = await w.socket(grant, true);
  await send(phone, "ATTACH", { proof: grant.proof });
  const { request, comparison } = phone.last("PAIR_CHECK");
  check(tv.last("PAIR_CHECK").comparison === comparison);
  for (const ws of [tv, phone]) await send(ws, "CONFIRM", { request, allow: true });
  check(phone.last("PAIRED").active);
  return phone;
}

async function run() {
  check(process.argv.length === 3 && process.argv[2] === "--local-only");
  check(rooms * seats === 60 && steps * cadence === 7200000 &&
    rooms * (setup + steps * cadence) * 0.128 / 1000 <= 10400);
  check(parse(JSON.stringify(frame("PHONE", { action: "offer", id: 1 })), "command").type === "PHONE");
  const w = world({ mock }), groups = [];
  w.env.EDGE.limit = () => ({ success: ++requests <= 240 });
  w.env.PAIR = { limit: () => ({ success: true }) };
  const began = Date.now();
  async function advance(ms) {
    const end = Date.now() + ms;
    check(end - began <= 7204000);
    const objects = [...w.env.ROOM.objects.values(), ...w.env.DIRECTORY.objects.values()];
    for (;;) {
      const due = Math.min(...objects.map(o => o.ctx.storage.getAlarm() ?? Infinity));
      if (due > end) break;
      check(++alarms <= 5000 && due >= Date.now());
      w.tick(due - Date.now());
      for (const o of objects) if (o.ctx.storage.getAlarm() === due) {
        o.ctx.storage.deleteAlarm();
        await o.instance.alarm();
      }
    }
    w.tick(end - Date.now());
  }

  for (let i = 0; i < rooms; i++) {
    const host = await w.host("192.0.2." + (i + 1), duration);
    frames++; // host ATTACH
    const tvs = [host.ws];
    const join = async () => {
      const guest = await w.attach(await w.join(host.code, "198.51.100." + (i + 1)), { name: "TV" + tvs.length });
      frames++; // guest ATTACH
      tvs.push(guest);
      await ready(guest);
    };
    while (tvs.length < seats - 1) await join();
    await start(host.ws);
    groups.push({ host, tvs, join, phones: [] });
  }
  await advance(setup);
  for (const { host, tvs, join, phones } of groups) {
    await join(); // late admission after countdown
    for (const tv of tvs) {
      await send(tv, "STATUS", { ...ref(tv), phase: "watching", rtt: 40 });
      phones.push(await pair(w, host.route, tv));
    }
    check(tvs.length === seats && phones.length === seats);
  }
  for (let step = 1; step <= steps; step++) {
    await advance(cadence);
    for (const { tvs, phones } of groups) {
      const h = tvs[0];
      for (const tv of tvs) await send(tv, "PING", { a: Date.now(), rev: ref(tv).rev });
      for (const phone of phones) await send(phone, "PING", { a: Date.now() });
      if (step === steps / 2 || step === steps) {
        check(h.last("STATE").mode === "finished");
        if (step === steps) {
          await send(h, "END", { term: 1, g: ref(h).g });
          check([...tvs, ...phones].every(ws => ws.closed));
          continue;
        }
        await send(h, "SET_TITLE", { ...ref(h), term: 1, movie: "tt7654321", duration, fpsMilli: 23976 });
        for (const tv of tvs.slice(1)) await ready(tv);
        await start(h);
      } else if (step === steps / 2 + 1) {
        for (const tv of tvs) await send(tv, "STATUS", { ...ref(tv), phase: "watching", rtt: 40 });
      } else if (step % 4 === 0) {
        await send(tvs[1], "REACT", { emoji: 3 });
        await send(phones[0], "CHAT", { text: "Hello" });
        check(tvs[5].last("MESSAGE").seq > tvs[5].last("REACTION").seq);
      }
    }
  }
  check(requests === 240 && Date.now() - began === 7204000);
  console.log({ rooms, tvs: 60, phones: 60, seconds: 7200, requests, frames, alarms });
}

run().catch(() => {
  console.error("Local load refused or interrupted. Check the integrated fixture and hard limits.");
  process.exitCode = 1;
}).finally(() => mock.restoreAll());
