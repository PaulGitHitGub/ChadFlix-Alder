import assert from "node:assert/strict";
import worker, { Directory, Room } from "../src/index.js";
import { frame, nonce } from "../src/wire.js";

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

export const title = (duration = 7200000) => ({ movie: "tt1234567", duration, fpsMilli: 23976 });
export function world(t) {
  let now = Date.UTC(2026, 11, 16);
  t.mock.method(Date, "now", () => now);
  const env = { ALLOW_CREATES: "true", LOOKUP_SECRET: nonce() + nonce(), EDGE: { limit: () => ({ success: true }) } };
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
  async function socket({ route, slot }, phone = false) {
    const response = await request(phone ? "phone" : "socket", { headers: { Upgrade: "websocket",
      ...(phone && { Origin: "https://test.invalid" }),
      "Sec-WebSocket-Protocol": "wt1, " + route + ", " + slot } });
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
    const ws = await socket(open);
    assert.ok(ws.sendFrame, ws.reason);
    await ws.sendFrame("ATTACH", { proof: open.proof, ...fields });
    return ws;
  }
  async function host(ip, duration) {
    const open = await create(ip);
    const ws = await attach(open, { name: "Alex", ...title(duration) });
    return { route: open.route, ws, get code() { return ws.last("INVITATION").code; } };
  }
  return { env, request, post, create, join, resume, socket, attach, host, tick: ms => { now += ms; } };
}

export async function screening(t, duration) {
  const w = world(t), h = await w.host(undefined, duration);
  const guest = await w.attach(await w.join(h.code), { name: "Jo" });
  await guest.sendFrame("STATUS", { id: 1, g: 1, rev: 1, phase: "fileReady", rtt: 40 });
  await guest.sendFrame("READY", { id: 2, g: 1, rev: 1, value: true });
  await h.ws.sendFrame("START", { id: 1, g: 1, rev: 1, term: 1, seq: h.ws.last("PEOPLE").seq, exclude: [] });
  assert.equal(h.ws.last("STATE").mode, "running");
  return { w, h, guest };
}

export async function pair(w, route, tv, send) {
  await send(tv, "PHONE", { action: "offer" });
  const { challenge } = tv.last("PAIR_OFFER");
  const grant = await (await w.request("pair", { method: "POST",
    headers: { Origin: "https://test.invalid", "Content-Type": "application/json" },
    body: JSON.stringify(frame("PAIR", { route, challenge })) })).json();
  assert.ok(grant.type === "OPEN");
  const phone = await w.socket(grant, true);
  await send(phone, "ATTACH", { proof: grant.proof });
  const { request, comparison } = phone.last("PAIR_CHECK");
  assert.ok(tv.last("PAIR_CHECK").comparison === comparison);
  for (const ws of [tv, phone]) await send(ws, "CONFIRM", { request, allow: true });
  assert.ok(phone.last("PAIRED").active);
  return phone;
}
