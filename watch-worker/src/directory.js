import { digest, error, json, LIFE, nonce, random } from "./wire.js";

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
  if (room.hash) d.retired.push({ hash: room.hash, until: now + 60 * MINUTE });
  if (room.version) d.used += Math.max(0, Math.min(now, room.until) - Math.max(room.start, d.day));
  d.rooms.splice(d.rooms.indexOf(room), 1);
}

// Each reservation and each address's short-lived JOIN budget has a separate salt.
async function matching(d, op, ip) {
  const recent = d.attempts.filter(a => a.op === op);
  const matches = await Promise.all(recent.map(async a => a.hash === await digest(a.salt + ip)));
  return recent.filter((_, i) => matches[i]);
}

async function join(d, { ip, hash }, now) {
  let [a] = await matching(d, "join", ip);
  if (!a) {
    if (d.attempts.length >= 512) return error("busy");
    const salt = nonce();
    a = { hash: await digest(salt + ip), salt, op: "join", recent: [], misses: 0, retry: 0, until: 0 };
    d.attempts.push(a);
  }
  a.recent = a.recent.filter(t => t > now - MINUTE);
  const retry = Math.max(a.retry, a.recent.length >= 18 ? a.recent[0] + MINUTE : 0);
  if (now < retry) return error("throttled", undefined, retry - now);
  a.recent.push(now);
  a.until = Math.max(a.until, now + MINUTE);
  // Apply the gate before lookup, including for correct guesses. RESUME never uses this budget.
  const found = d.rooms.find(r => r.version && r.hash === hash);
  if (found) return { route: found.route, version: found.version };
  a.until = now + 60 * MINUTE;
  a.misses = Math.min(8, a.misses + 1);
  if (a.misses >= 3) a.retry = now + MINUTE * Math.min(30, 2 ** (a.misses - 3));
  return error("expired");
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
    for (let i = 0; i < 16; ++i) {
      const [hi, lo] = random(2);
      const n = hi * 256 + lo;
      if (n >= 60000) continue; // Exactly six equally likely draws for each four-digit code.
      const code = String(n % 10000).padStart(4, "0");
      const hash = await digest(code);
      if (d.rooms.some(r => r.hash === hash) || d.retired.some(r => r.hash === hash)) continue;
      if (room.hash) d.retired.push({ hash: room.hash, until: now + 60 * MINUTE });
      room.hash = hash;
      room.until = room.start + LIFE;
      return { code, version: ++room.version, until: room.until };
    }
    return error("busy");
  }
  if (op === "route") return room ? { route } : error("expired");
  if (op === "join") return join(d, m, now);
  if (op === "create") {
    const minutes = Number(env.RESERVED_MINUTES ?? 0);
    const used = d.rooms.reduce((sum, r) => sum + Math.max(0, now - Math.max(d.day, r.start)), d.used);
    if (env.ALLOW_CREATES !== "true" || !(minutes >= 0) || d.rooms.length >= 10 ||
        used + minutes * MINUTE >= 1350 * MINUTE || d.requests >= 40000) return error("busy");
    if ((await matching(d, op, ip)).length >= 3) return error("throttled");
    // Include pending reservations so parallel CREATEs cannot race the live-room cap.
    const owned = await Promise.all(d.rooms.map(async r => r.owner === await digest(r.route + ip)));
    if (owned.filter(Boolean).length >= 2) return error("busy");
  } else return error("invalid");
  if (d.attempts.length >= 512) return error("busy");
  const salt = nonce();
  d.attempts.push({ hash: await digest(salt + ip), salt, op, until: now + 60 * MINUTE });
  const entry = { route: nonce(), version: 0, start: now, until: now + 10000 };
  entry.owner = await digest(entry.route + ip);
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
      d.retired = (d.retired ?? []).filter(r => r.until > now);
      for (const r of [...d.rooms]) if (now >= r.until) retire(d, r, now);
      d.attempts = d.attempts.filter(a => a.until > now);
      d.requests++;
      const result = m && await apply(d, this.env, m, now);
      await store.put("directory", d);
      const next = Math.min(...d.rooms.map(r => r.until), ...d.attempts.map(a => a.until), ...d.retired.map(r => r.until));
      if (Number.isFinite(next)) {
        if (await store.getAlarm() !== next) await store.setAlarm(next);
      } else await store.deleteAlarm();
      if (m) return json(result);
    });
  }
}
