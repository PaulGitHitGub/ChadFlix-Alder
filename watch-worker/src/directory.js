import { digest, error, json, keyedDigest, LIFE, nonce, random } from "./wire.js";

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
// Every code a room answers to: its newest, and the earlier ones a change of host left good.
const codes = room => [room.hash, ...room.kept ?? []].filter(Boolean);
const unlist = (d, room, now) => { for (const hash of codes(room)) d.retired.push({ hash, until: now + 60 * MINUTE }); };
function retire(d, room, now) {
  unlist(d, room, now);
  if (room.version) d.used += Math.max(0, Math.min(now, room.until) - Math.max(room.start, d.day));
  d.rooms.splice(d.rooms.indexOf(room), 1);
}

// Fixed-length input digests, separate domains. The Worker secret never enters object storage.
const lookup = (env, domain, hash) => keyedDigest(env.LOOKUP_SECRET, domain + hash);

async function join(d, env, { ip, hash }, now) {
  if (d.misses.length >= 30) return error("throttled", undefined, d.misses[0] + 10 * MINUTE - now);
  const key = (await lookup(env, "address", ip)).slice(0, 22);
  let a = d.joins[key];
  if (!a) {
    if (Object.keys(d.joins).length >= 1200) return error("busy");
    a = d.joins[key] = { recent: [], misses: 0, retry: 0, until: 0 };
  }
  a.recent = a.recent.filter(t => t > now - MINUTE);
  const retry = Math.max(a.retry, a.recent.length >= 18 ? a.recent[0] + MINUTE : 0);
  if (now < retry) return error("throttled", undefined, retry - now);
  a.recent.push(now);
  // Apply the gate before lookup, including for correct guesses. RESUME never uses this budget.
  const code = await lookup(env, "invite", hash);
  const found = d.rooms.find(r => r.version && codes(r).includes(code));
  if (found) {
    // Knowing one invitation must not replenish the address's miss budget.
    if (!a.misses) a.until = now + MINUTE;
    return { route: found.route, version: found.version };
  }
  d.misses.push(now);
  a.misses = Math.min(10, a.misses + 1);
  // Wrong codes are forgotten after ten minutes without one. An address that reached a block is remembered
  // for six hours from the end of its last one, so each further wrong code costs it a longer wait.
  a.until = now + 10 * MINUTE;
  if (a.misses >= 5) {
    a.retry = now + MINUTE * Math.min(30, 2 ** (a.misses - 5));
    a.until = a.retry + LIFE;
  }
  return error("expired");
}

async function apply(d, env, m, now) {
  const { op, ip, route } = m;
  const room = d.rooms.find(r => r.route === route);
  if (op === "close") {
    if (room) retire(d, room, now);
    return {};
  }
  if (op === "route") return room ? { route } : error("expired");
  if (typeof env.LOOKUP_SECRET !== "string" || env.LOOKUP_SECRET.length < 32) return error("busy");
  if (op === "replace") {
    if (!room || room.version !== m.version) return error("expired");
    // The directory replaces both mappings atomically. Room serializes this call with ATTACH.
    for (let i = 0; i < 16; ++i) {
      const [hi, lo] = random(2);
      const n = hi * 256 + lo;
      if (n >= 60000) continue; // Exactly six equally likely draws for each four-digit code.
      const code = String(n % 10000).padStart(4, "0");
      const hash = await lookup(env, "invite", await digest(code));
      if (d.rooms.some(r => codes(r).includes(hash)) || d.retired.some(r => r.hash === hash)) continue;
      if (m.keep) room.kept = codes(room);
      else {
        unlist(d, room, now);
        delete room.kept;
      }
      room.hash = hash;
      room.until = room.start + LIFE;
      return { code, version: ++room.version, until: room.until };
    }
    return error("busy");
  }
  if (op === "join") return join(d, env, m, now);
  if (op === "create") {
    const minutes = Number(env.RESERVED_MINUTES ?? 0);
    const used = d.rooms.reduce((sum, r) => sum + Math.max(0, now - Math.max(d.day, r.start)), d.used);
    if (env.ALLOW_CREATES !== "true" || !(minutes >= 0) || d.rooms.length >= 10 ||
        used + minutes * MINUTE >= 1350 * MINUTE || d.requests >= 40000) return error("busy");
    const matching = await Promise.all(d.attempts.map(async a => a.hash === await digest(a.salt + ip)));
    const recent = d.attempts.filter((_, i) => matching[i]);
    if (recent.length >= 3) return error("throttled", undefined, recent[0].until - now);
    // Include pending reservations so parallel CREATEs cannot race the live-room cap.
    const owned = await Promise.all(d.rooms.map(async r => r.owner === await digest(r.route + ip)));
    const active = d.rooms.filter((_, i) => owned[i]);
    if (active.length >= 2) return { ...error("busy"), retryMs: Math.min(...active.map(r => r.until)) - now };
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
      if (m?.op === "drained") {
        // Reservations can still become live rooms. Read behind CREATE's gate without any writes.
        const closed = this.env.ALLOW_CREATES === "false" && !!this.env.RELEASE?.id && this.env.RELEASE.id === m.version;
        return json({ closed, drained: closed && d.rooms.every(r => r.until <= now) });
      }
      if (d.day !== day) Object.assign(d, { day, used: 0, requests: 0 });
      d.retired = (d.retired ?? []).filter(r => r.until > now);
      d.misses = (d.misses ?? []).filter(t => t > now - 10 * MINUTE);
      // Keep JOIN pressure out of CREATE and credentialed RESUME, including storage reads.
      if ((m?.op === "join" && d.misses.length < 30) || d.joinExpiry <= now) {
        d.joins = await store.get("joins") ?? {};
        for (const [key, a] of Object.entries(d.joins)) {
          // A date JOIN would not have written is the earlier rule's (blocked from the third, six hours for all).
          const earlier = a.misses >= 5 ? a.until !== a.retry + LIFE : a.until > (a.recent.at(-1) ?? 0) + 10 * MINUTE;
          if (a.until > now && !earlier) continue;
          // A successful lookup in the last minute can outlive the miss memory.
          const until = a.recent.at(-1) + MINUTE;
          if (until > now) d.joins[key] = { recent: a.recent, misses: 0, retry: 0, until };
          else delete d.joins[key];
        }
      }
      for (const r of [...d.rooms]) if (now >= r.until) retire(d, r, now);
      d.attempts = d.attempts.filter(a => a.until > now);
      d.requests++;
      const result = m && await apply(d, this.env, m, now);
      if (d.joins) {
        const joins = Object.values(d.joins);
        if (joins.length) {
          d.joinExpiry = Math.min(...joins.map(a => a.until));
          await store.put("joins", d.joins);
        } else {
          delete d.joinExpiry;
          await store.delete("joins");
        }
        delete d.joins;
      }
      await store.put("directory", d);
      const next = Math.min(...d.rooms.map(r => r.until), ...d.attempts.map(a => a.until), ...d.retired.map(r => r.until),
        d.joinExpiry ?? Infinity, ...d.misses.map(t => t + 10 * MINUTE));
      if (Number.isFinite(next)) {
        if (await store.getAlarm() !== next) await store.setAlarm(next);
      } else await store.deleteAlarm();
      if (m) return json(result);
    });
  }
}
