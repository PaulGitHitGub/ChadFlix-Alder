import { digest, error, frame, json, nonce, parse } from "./wire.js";
import { directory } from "./directory.js";
import { lobby } from "./reduce.js";

const IDLE = 600000, SILENT = 35000, GRACE = 30000;
function send(ws, message) {
  try {
    if (ws.bufferedAmount > 16384) ws.close(1008);
    else ws.send(JSON.stringify(message));
  } catch { /* The close event or heartbeat expiry removes the seat. */ }
}
function drop(ws, message) {
  if (message) send(ws, message);
  try { ws.serializeAttachment(null); ws.close(1000); } catch { /* already closed */ }
}
function limited(member, field, max, now) {
  const recent = (member[field] ?? []).filter(t => t > now - 1000);
  if (recent.length >= max) return true;
  member[field] = [...recent, now];
  return false;
}

export class Room {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    this.pending = new Map();
    this.seats = new Map(); // authenticated sockets only
  }

  // SQLite holds routing and short-lived proof digests only. Movie and roster survive
  // hibernation in authenticated TV attachments. Never pick a winner between conflicting copies.
  async restore() {
    this.entry = await this.ctx.storage.get("entry") ?? null;
    if (this.entry?.rotating) throw Error();
    this.wake = await this.ctx.storage.getAlarm();
    for (const ws of this.ctx.getWebSockets()) {
      const saved = ws.deserializeAttachment();
      if (!saved) continue;
      if (saved.until) this.pending.set(ws, saved.until);
      else {
        const { room, member } = saved;
        if (!room || room.version !== this.entry?.version || this.seats.has(member) ||
            !room.members.some(m => m.number === member && !m.lost) ||
            (this.live && JSON.stringify(this.live) !== JSON.stringify(room))) throw Error();
        this.live = room;
        this.seats.set(member, ws);
      }
    }
    if (this.entry?.version && !this.live) await this.close("server");
  }

  // Admission, including the last seat and changes to the directory, is one serialized turn.
  run(action, alarm = false) {
    return this.ctx.blockConcurrencyWhile(async () => {
      try {
        if (this.entry === undefined) await this.restore();
        if (alarm) this.wake = null;
        await this.expire(Date.now());
        const result = await action();
        if (this.live) {
          for (const [member, ws] of this.seats) ws.serializeAttachment({ member, room: this.live });
        }
        if (this.dirty) {
          if (this.entry) await this.ctx.storage.put("entry", this.entry);
          else await this.ctx.storage.delete("entry");
          this.dirty = false;
        }
        await this.arm();
        return result;
      } catch {
        // Lost storage, inconsistent recovery or uncertain rotation must not authorize old grants.
        await this.close("server");
        await this.ctx.storage.delete("entry");
        await this.ctx.storage.deleteAlarm();
        return json(error("unavailable"));
      }
    });
  }

  async arm() {
    const r = this.live;
    const next = Math.min(this.entry?.until ?? Infinity, r?.idle ?? Infinity, r?.grace || Infinity,
      ...this.pending.values(), ...(this.entry?.grants ?? []).map(g => g.until),
      ...(r?.members ?? []).map(m => m.lost || m.ping + SILENT));
    if (!Number.isFinite(next)) {
      if (this.wake) await this.ctx.storage.deleteAlarm();
      this.wake = null;
    } else if (!this.wake || next < this.wake) {
      // A heartbeat may defer the real deadline. Keep an earlier alarm and recheck on wake.
      await this.ctx.storage.setAlarm(next);
      this.wake = next;
    }
  }

  alarm() { return this.run(() => {}, true); }

  async close(reason) {
    for (const ws of this.ctx.getWebSockets()) drop(ws, this.pending.has(ws) ? undefined : frame("CLOSED", { reason }));
    this.seats.clear();
    this.pending.clear();
    const route = this.entry?.route;
    this.entry = this.live = null;
    this.dirty = true;
    if (route) {
      try { await directory(this.env, "close", { route }); } catch { /* Directory hard expiry still applies. */ }
    }
  }

  async expire(now) {
    for (const [ws, until] of this.pending) if (now >= until) {
      this.pending.delete(ws);
      drop(ws, error("timeout"));
    }
    const e = this.entry, r = this.live;
    if (!e) return;
    if (now >= e.until) return this.close("expired");
    if (e.grants.some(g => now >= g.until)) {
      e.grants = e.grants.filter(g => now < g.until);
      this.dirty = true;
    }
    if (!r) return;
    if (now >= r.idle) return this.close("idle");
    // Filter silent seats before choosing, even when the alarm and heartbeat are due together.
    const election = r.grace && now >= r.grace;
    const next = election && r.members.find(m => this.seats.has(m.number) && now < m.ping + SILENT);
    if (election && !next) return this.close("noSuccessor");
    let changed = false;
    for (const m of [...r.members]) {
      if (m.lost) {
        if (now >= m.lost) {
          this.forget(m);
          changed = true;
        }
      } else if (!this.seats.has(m.number) || now >= m.ping + SILENT) {
        this.disconnect(m, now);
        changed = true;
      }
    }
    // Members stay in original join order even when sockets resume in a different order.
    if (next) {
      this.assignHost(next);
      changed = true;
    }
    if (!this.seats.size) return this.close("empty");
    if (changed) this.publish(null, true);
  }

  assignHost(seat) {
    const r = this.live;
    r.previous = r.host;
    r.host = seat.number;
    r.term++;
    r.grace = 0;
  }

  forget(seat) {
    this.live.members.splice(this.live.members.indexOf(seat), 1);
    this.entry.grants = this.entry.grants.filter(g => g.member !== seat.number);
    this.dirty = true;
  }

  disconnect(m, now) {
    this.evict(m.number, "server");
    m.lost = now + GRACE;
    m.ready = false;
    m.phase = "reconnecting";
    if (m.number === this.live.host) this.live.grace = m.lost;
  }

  evict(number, reason) {
    const ws = this.seats.get(number);
    this.seats.delete(number);
    if (ws) drop(ws, frame("CLOSED", { reason }));
  }

  throttle(ws, seat, id) {
    send(ws, error("throttled", id));
    if (++seat.strikes >= 3) return this.leave(seat, false);
  }

  fetch(request) {
    return this.run(async () => {
      if (request.method === "POST") return json(await this.open(await request.json()));
      if (!this.entry) return json(error("expired"));
      if (this.pending.size >= 12) return json(error("busy"));
      const [client, ws] = Object.values(new WebSocketPair());
      const until = Date.now() + 5000;
      this.ctx.acceptWebSocket(ws);
      ws.serializeAttachment({ until });
      this.pending.set(ws, until);
      return new Response(null, { status: 101, webSocket: client, headers: { "Sec-WebSocket-Protocol": "wt1" } });
    });
  }

  async open({ kind, route, version, member, resume, until }) {
    const now = Date.now();
    if (kind === "CREATE") {
      if (this.entry || now >= until) return error("expired");
      this.entry = { route, until, version: 0, grants: [] };
    } else {
      if (!this.live || route !== this.entry.route) return error("expired");
      if (kind === "JOIN") {
        if (version !== this.live.version) return error("expired");
        if (this.live.members.length >= 6) return error("full");
      } else if (!this.live.members.some(m => m.number === member && m.resume === resume)) return error("expired");
    }
    if (this.entry.grants.length >= 16) return error("busy");
    const proof = nonce();
    until = Math.min(this.entry.until, now + 10000);
    this.entry.grants.push({ kind, version, member, resume, hash: await digest(proof), until });
    this.dirty = true;
    return frame("OPEN", { route, proof, until });
  }

  async replace() {
    const e = this.entry;
    // If the isolate is lost between the two objects' commits, never recover a
    // removed seat or an obsolete grant from a pre-rotation attachment.
    if (e.version) await this.ctx.storage.put("entry", { ...e, rotating: true });
    const result = await directory(this.env, "replace", { route: e.route, version: e.version });
    if (result.version !== e.version + 1) throw Error();
    e.version = result.version;
    e.until = result.until;
    e.grants = e.grants.filter(g => g.kind !== "JOIN");
    this.dirty = true;
    return frame("INVITATION", { code: result.code, until: e.until });
  }

  async attach(ws, m) {
    const e = this.entry;
    const hash = await digest(m.proof);
    const now = Date.now();
    const index = e.grants.findIndex(g => g.hash === hash);
    if (index < 0) return drop(ws, error("expired"));
    const [grant] = e.grants.splice(index, 1);
    this.dirty = true;
    if (now >= grant.until || now >= e.until) return drop(ws, error("expired"));
    const kind = m.movie ? "CREATE" : m.name ? "JOIN" : "RESUME";
    if (kind !== grant.kind) return drop(ws, error("forbidden"));
    let invite;
    if (kind === "CREATE") {
      if (this.live) return drop(ws, error("expired"));
      const { movie, duration, salt, check } = m;
      invite = await this.replace();
      this.live = { version: e.version, host: 1, term: 1, grace: 0, idle: now + IDLE, next: 1, seq: 0,
        members: [], timeline: lobby(duration, 1), title: frame("TITLE", { g: 1, movie, duration, salt, check }) };
    }
    const r = this.live;
    const resume = nonce();
    const resumeHash = await digest(resume);
    let seat;
    if (kind === "RESUME") {
      seat = r.members.find(s => s.number === grant.member && s.resume === grant.resume);
      if (!seat || (seat.lost && now >= seat.lost)) return drop(ws, error("expired"));
      this.evict(seat.number, "server");
      if (seat.number === r.host) this.assignHost(seat);
    } else {
      if (kind === "JOIN" && grant.version !== r.version) return drop(ws, error("expired"));
      if (r.members.length >= 6) return drop(ws, error("full"));
      seat = { number: r.next++, name: m.name, last: 0 };
      r.members.push(seat);
    }
    Object.assign(seat, { resume: resumeHash, ping: now, lost: 0, ready: !!invite, phase: invite ? "fileReady" : "joined",
      probes: 0, burst: now, strikes: 0 });
    this.seats.set(seat.number, ws);
    send(ws, frame("WELCOME", { member: seat.number, until: e.until, resume, nextId: seat.last + 1 }));
    this.publish(ws, kind === "RESUME" && seat.number === r.host);
    if (invite) send(ws, invite);
  }

  snapshot(ws, full) {
    const r = this.live;
    if (full) send(ws, r.title);
    send(ws, frame("HOST", { term: r.term, member: r.grace ? 0 : r.host,
      previous: r.grace ? r.host : r.previous ?? r.host, until: r.grace }));
    send(ws, frame("PEOPLE", { g: r.title.g, seq: r.seq,
      members: r.members.map(m => [m.number, m.name, m.phase, m.ready, !!m.included]) }));
    if (full) send(ws, frame("STATE", { ...r.timeline.state, until: r.idle || r.timeline.state.until }));
  }

  publish(newcomer, full = false) {
    this.live.seq++;
    for (const ws of this.seats.values()) this.snapshot(ws, full || ws === newcomer);
  }

  webSocketMessage(ws, data) {
    const received = Date.now();
    return this.run(async () => {
      const waiting = this.pending.delete(ws);
      const m = parse(data, waiting ? "attach" : "command");
      if (waiting) return m.type === "ERROR" ? drop(ws, m) : this.attach(ws, m);
      const r = this.live;
      const seat = r?.members.find(s => this.seats.get(s.number) === ws);
      if (!seat) return drop(ws);
      if (m.type === "ERROR") {
        drop(ws, m);
        return this.leave(seat, false);
      }
      if (m.type === "PING") {
        // Five samples on attach or resample, otherwise one heartbeat per 15 seconds.
        if (received >= seat.burst + 30000) {
          seat.burst = received;
          seat.probes = 0;
        }
        if (received < seat.burst + 5000) {
          if (seat.probes >= 5) return this.throttle(ws, seat);
          seat.probes++;
        } else if (received < seat.ping + 14000) return this.throttle(ws, seat);
        seat.strikes = 0;
        seat.ping = received;
        return send(ws, frame("PONG", { a: m.a, b: received, c: Date.now(), rev: r.timeline.state.rev }));
      }
      if (m.type === "LEAVE" && m.id > seat.last) return this.leave(seat, true);
      if (m.type === "SNAPSHOT" ? limited(seat, "reads", 1, received) :
          limited(seat, "admin", 2, received)) return this.throttle(ws, seat, m.id);
      seat.strikes = 0;
      if (m.id <= seat.last) {
        if (m.type !== "LEAVE") this.snapshot(ws, true);
        return send(ws, frame("ACK", { id: m.id }));
      }
      seat.last = m.id;
      if (m.type === "SNAPSHOT") this.snapshot(ws, true);
      else {
        if (seat.number !== r.host || r.grace) return send(ws, error("forbidden", m.id));
        if (m.term !== r.term || (m.g && m.g !== r.title.g)) return send(ws, error("stale", m.id));
        if (m.type === "END") return this.close("ended");
        const removed = r.members.find(s => s.number === m.member);
        if (m.type === "REMOVE" && (!removed || removed === seat)) return send(ws, error("forbidden", m.id));
        const invite = await this.replace();
        r.version = this.entry.version;
        r.idle = Date.now() + IDLE;
        if (removed) {
          this.evict(removed.number, "removed");
          this.forget(removed);
        }
        this.publish(null, true);
        send(ws, invite);
      }
      send(ws, frame("ACK", { id: m.id }));
    });
  }

  async leave(seat, voluntary) {
    const r = this.live;
    if (voluntary) {
      this.evict(seat.number, "left");
      this.forget(seat);
      if (seat.number === r.host) r.grace = Date.now() + GRACE;
    } else this.disconnect(seat, Date.now());
    if (!this.seats.size) return this.close("empty");
    this.publish(null, seat.number === r.host);
  }

  webSocketClose(ws) {
    return this.run(() => {
      this.pending.delete(ws);
      const seat = this.live?.members.find(s => this.seats.get(s.number) === ws);
      if (seat) return this.leave(seat, false);
    });
  }
  webSocketError(ws) { return this.webSocketClose(ws); }
}
