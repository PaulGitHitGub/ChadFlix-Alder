import { alphabet, digest, error, json, LIFE, nonce, random } from "./wire.js";

const MINUTE = 60000, DAY = 1440 * MINUTE;
export const stub = (binding, name) => binding.get(binding.idFromName(name));
export async function directory(env, op, fields = {}) {
  const reply = await stub(env.DIRECTORY, "v1").fetch("https://internal/", {
    method: "POST", body: JSON.stringify({ op, ...fields }),
  });
  return reply.json();
}

// At most ten entries. Only completed time for the current UTC day is accumulated.
// Clipping the remaining active spans at midnight also handles delayed alarms.
function retire(d, room, now) {
  if (room.version) d.used += Math.max(0, Math.min(now, room.until) - Math.max(room.start, d.day));
  d.rooms.splice(d.rooms.indexOf(room), 1);
}

async function apply(d, env, m, now) {
  const { op, ip, route } = m;
  const room = d.rooms.find(r => r.route === route);
  if (op === "close") {
    if (room) retire(d, room, now);
    return {};
  }
  if (op === "replace") {
    if (!room || room.version !== m.version) return error("expired");
    // The directory replaces both mappings atomically. Room serializes this call with ATTACH.
    for (let i = 0; i < 4; ++i) {
      const code = Array.from(random(8), n => alphabet[n & 31]).join("");
      const hash = await digest(code);
      if (d.rooms.some(r => r.hash === hash)) continue;
      room.hash = hash;
      room.until = room.start + LIFE;
      return { code, version: ++room.version, until: room.until };
    }
    return error("busy");
  }
  if (op === "route") return room ? { route } : error("expired");
  const attempts = d.attempts.filter(a => a.ip === ip && a.op === op);
  if (op === "create") {
    const minutes = Number(env.RESERVED_MINUTES ?? 0);
    const used = d.rooms.reduce((sum, r) => sum + Math.max(0, now - Math.max(d.day, r.start)), d.used);
    if (env.ALLOW_CREATES !== "true" || !(minutes >= 0) || d.rooms.length >= 10 ||
        used + minutes * MINUTE >= 1350 * MINUTE || d.requests >= 80000) return error("busy");
    if (attempts.length >= 3) return error("throttled");
    if (d.attempts.length >= 512) return error("busy");
    d.attempts.push({ ip, op, until: now + 60 * MINUTE });
    const entry = { route: nonce(), version: 0, start: now, until: now + 10000 };
    d.rooms.push(entry);
    return { route: entry.route, until: entry.until };
  }
  if (op === "join") {
    if (attempts.length >= 5) return error("throttled");
    const found = d.rooms.find(r => r.version && r.hash === m.hash);
    if (found) return { route: found.route, version: found.version };
    if (d.attempts.length >= 512) return error("busy");
    d.attempts.push({ ip, op, until: now + MINUTE });
  }
  return error("expired");
}

export class Directory {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
  }

  fetch(request) { return request.json().then(m => this.run(m)); }
  alarm() { return this.run(null); }

  run(m) {
    return this.ctx.blockConcurrencyWhile(async () => {
      const store = this.ctx.storage;
      const d = await store.get("directory") ?? { rooms: [], attempts: [] };
      const now = Date.now(), day = now - now % DAY;
      if (d.day !== day) Object.assign(d, { day, used: 0, requests: 0 });
      for (const r of [...d.rooms]) if (now >= r.until) retire(d, r, now);
      d.attempts = d.attempts.filter(a => a.until > now);
      d.requests++;
      const result = m && await apply(d, this.env, m, now);
      await store.put("directory", d);
      const next = Math.min(...d.rooms.map(r => r.until), ...d.attempts.map(a => a.until));
      if (Number.isFinite(next)) {
        if (await store.getAlarm() !== next) await store.setAlarm(next);
      } else await store.deleteAlarm();
      if (m) return json(result);
    });
  }
}
