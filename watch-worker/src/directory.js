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

// Every reservation and failed lookup gets its own salt. Only live attempts
// for the same operation (at most 512) can count against the rolling limit.
async function throttled(d, op, ip, limit) {
  const recent = d.attempts.filter(a => a.op === op);
  if (recent.length < limit) return false;
  const matches = await Promise.all(recent.map(async a => a.hash === await digest(a.salt + ip)));
  return matches.filter(Boolean).length >= limit;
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
  if (op === "create") {
    const minutes = Number(env.RESERVED_MINUTES ?? 0);
    const used = d.rooms.reduce((sum, r) => sum + Math.max(0, now - Math.max(d.day, r.start)), d.used);
    if (env.ALLOW_CREATES !== "true" || !(minutes >= 0) || d.rooms.length >= 10 ||
        used + minutes * MINUTE >= 1350 * MINUTE || d.requests >= 40000) return error("busy");
    if (await throttled(d, op, ip, 3)) return error("throttled");
  } else if (op === "join") {
    if (await throttled(d, op, ip, 5)) return error("throttled");
    const found = d.rooms.find(r => r.version && r.hash === m.hash);
    if (found) return { route: found.route, version: found.version };
  } else return error("invalid");
  if (d.attempts.length >= 512) return error("busy");
  const salt = nonce();
  d.attempts.push({ hash: await digest(salt + ip), salt, op, until: now + (op === "create" ? 60 : 1) * MINUTE });
  if (op === "join") return error("expired");
  const entry = { route: nonce(), version: 0, start: now, until: now + 10000 };
  d.rooms.push(entry);
  return { route: entry.route, until: entry.until };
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
