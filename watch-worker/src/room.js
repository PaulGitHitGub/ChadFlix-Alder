import { chatText, chatTooLong, digest, error, frame, json, nonce, parse } from "./wire.js";
import { directory } from "./directory.js";
import { Pairs } from "./pair.js";
import { canStart, COUNTDOWN, lobby, position, reduce, scheduleStart } from "./reduce.js";

const IDLE = 600000, SILENT = 35000, GRACE = 30000, SHOWN = 10000, LATE_WITHDRAW = 3000; // a withdrawal sent just before the start still pauses
// The Story So Far: from ten minutes in, cut at the room's position floored to five minutes, six per room per hour.
const RECAP_FROM = 600000, RECAP_STEP = 300000, RECAPS = 6, HOUR = 3600000, RECAP_LIFE = 60000;
const recapCut = (r, now) => Math.floor(position(r.timeline, now) / RECAP_STEP) * RECAP_STEP;
const transport = new Set(["PAUSE", "PLAY", "SEEK", "SKIP", "CONTINUE"]);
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

function overLimit(seat, m, now, ready, state) {
  if (m.type === "SNAPSHOT") return limited(seat, "reads", 1, now);
  if (m.type === "STATUS") return limited(seat, "status", 4, now);
  if (m.type === "COPIES") return limited(seat, "copies", 1, now);
  if (m.type === "READY") return limited(seat, "toggles", 2, now) && (m.value || !ready);
  if (m.type === "PLAY" && state.mode === "paused" && (state.cause === "seek" || state.cause === "skip") &&
      !limited(seat, "afterSeek", 1, now)) return false;
  if (transport.has(m.type))
    return (m.type !== "PAUSE" || limited(seat, "pauses", 1, now)) && limited(seat, "controls", 2, now);
  return limited(seat, "admin", 2, now);
}

export class Room {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    this.pending = new Map();
    this.pairs = new Pairs(this, send, drop);
    this.seats = new Map(); // authenticated sockets only
    this.rates = new WeakMap(); // per connection, never persisted or copied into attachments
  }

  // Only the probe window needs to survive hibernation without a room write.
  heartbeat(ws, { number: member, resume, ping, sampleAt, samples, extra }) {
    ws.serializeAttachment({ member, resume, ping, sampleAt, samples, extra });
  }

  async restore() {
    this.entry = await this.ctx.storage.get("entry") ?? null;
    if (this.entry?.rotating) throw Error();
    this.live = this.entry?.live;
    if (this.live) this.live.away ??= [];
    if (this.entry?.version && (this.live?.version !== this.entry.version || !this.live.members.length))
      return this.close("server");
    this.wake = await this.ctx.storage.getAlarm();
    for (const ws of this.ctx.getWebSockets()) {
      const saved = ws.deserializeAttachment();
      if (!saved) continue;
      if (saved.phone) this.pairs.restore(ws, saved);
      else if (saved.until) this.pending.set(ws, saved);
      else {
        const { member, resume, ping, sampleAt, samples, extra } = saved;
        const seat = this.live?.members.find(m => m.number === member);
        if (!seat || seat.lost || seat.resume !== resume || this.seats.has(member)) throw Error();
        Object.assign(seat, { ping, sampleAt, samples, extra });
        this.seats.set(member, ws);
      }
    }
    // expire() gives missing sockets the normal grace, preserving existing loss deadlines.
  }

  // Admission, including the last seat and changes to the directory, is one serialized turn.
  run(action, alarm = false) {
    return this.ctx.blockConcurrencyWhile(async () => {
      try {
        if (this.entry === undefined) await this.restore();
        if (alarm) this.wake = null;
        await this.expire(Date.now());
        const result = await action();
        if (this.live) this.pairWake = this.pairs.sync(Date.now());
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
    const next = Math.min(this.entry?.until ?? Infinity, r?.idle || Infinity, r?.grace || Infinity,
      r?.timeline.wakeAt || Infinity, r ? this.pairWake : Infinity,
      ...Array.from(this.pending.values(), p => p.until), ...(this.entry?.grants ?? []).map(g => g.until),
      ...(r?.members ?? []).map(m => m.lost || m.ping + SILENT));
    if (!Number.isFinite(next)) {
      if (this.wake) await this.ctx.storage.deleteAlarm();
      this.wake = null;
    } else if (!this.wake || next < this.wake || (r && !this.seats.size && next !== this.wake)) {
      // A heartbeat may defer the real deadline. Keep an earlier alarm and recheck on wake.
      await this.ctx.storage.setAlarm(next);
      this.wake = next;
    }
  }

  alarm() { return this.run(() => {}, true); }

  async close(reason) {
    for (const ws of this.ctx.getWebSockets()) drop(ws, this.pending.has(ws) ? undefined : frame("CLOSED", { reason }));
    this.seats.clear();
    this.pairs.links.clear();
    this.pending.clear();
    const route = this.entry?.route;
    this.entry = this.live = null;
    this.dirty = true;
    if (route) {
      try { await directory(this.env, "close", { route }); } catch { /* Directory hard expiry still applies. */ }
    }
  }

  async expire(now) {
    for (const [ws, { until }] of this.pending) if (now >= until) {
      this.abandon(ws);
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
    if (r.idle && now >= r.idle) return this.close("idle");
    this.pairs.sync(now);
    // Filter silent seats before choosing, even when the alarm and heartbeat are due together.
    const election = r.grace && now >= r.grace;
    const next = election && r.members.find(m => this.seats.has(m.number) && now < m.ping + SILENT);
    if (election && !next) return this.close("noSuccessor");
    let changed = false, outside = true;
    for (const m of [...r.members]) {
      if (m.lost ? now >= m.lost : !this.seats.has(m.number) || now >= m.ping + SILENT) {
        outside &&= !m.included;
        // A guest's link that only went silent has been gone since its last heartbeat, 35 s by now: its place is
        // held 10 s more, enough for the others to see it reconnecting, not 30. A host keeps 30 s for its handover.
        if (m.lost) this.forget(m, m.number !== r.host);
        else this.disconnect(m, this.seats.has(m.number) && m.number !== r.host ? now - GRACE + SHOWN : now);
        changed = true;
      }
    }
    // Members stay in original join order even when sockets resume in a different order.
    if (next) {
      this.assignHost(next);
      changed = true;
      outside = false;
    }
    if (!r.members.length) return this.close("empty");
    if (changed) this.rosterChanged(now, null, 0, outside);
    else if (r.timeline.wakeAt && now >= r.timeline.wakeAt) this.advance(now);
    if (next) this.handOver();
    if (r.idle && now >= r.idle) return this.close("idle");
  }

  assignHost(seat) {
    const r = this.live;
    r.previous = r.host;
    r.host = seat.number;
    r.term++;
    r.grace = 0;
    if (r.timeline.state.mode === "lobby") seat.ready = seat.phase === "fileReady";
  }

  // A guest whose link stayed down past the grace gives up its place and its part in the
  // room's waits, not its seat: away, it can still resume for as long as the room lives
  // (a resume already on its way in stays good). The six lost last are kept. A TV that left
  // or was removed, and a host whose room went to the next TV, is forgotten for good.
  forget(seat, away = false) {
    const r = this.live;
    this.pairs.end(seat);
    r.members.splice(r.members.indexOf(seat), 1);
    delete seat.copies;
    this.revoke(g => g.member === seat.number && !(away && g.kind === "RESUME"));
    if (away) r.away = [...r.away, seat].slice(-6);
  }

  // The film ended, went back to the lobby or changed: nobody is in it, a kept seat included.
  outside() {
    for (const m of [...this.live.members, ...this.live.away]) { m.included = false; delete m.late; }
    delete this.live.tracks;
  }

  revoke(matches) {
    const e = this.entry;
    e.grants = e.grants.filter(g => !matches(g));
    this.dirty = true;
    for (const [ws, p] of this.pending) if (!e.grants.some(g => g.slot === p.slot)) {
      this.pending.delete(ws);
      drop(ws, error("expired"));
    }
  }

  disconnect(m, now) {
    // A held seat may resume. Only revoked seats receive a terminal CLOSED frame.
    this.evict(m.number);
    m.lost = now + GRACE;
    m.ready = false;
    m.phase = "reconnecting";
    if (m.number === this.live.host) this.live.grace = m.lost;
  }

  evict(number, reason) {
    const seat = this.live.members.find(m => m.number === number);
    if (reason === "removed" || reason === "left") this.pairs.end(seat);
    else if (!reason || !seat.pair?.active) this.pairs.detach(seat);
    const ws = this.seats.get(number);
    this.seats.delete(number);
    if (ws) drop(ws, reason && frame("CLOSED", { reason }));
  }

  throttle(ws, seat, id) {
    send(ws, error("throttled", id));
    if (++this.rates.get(ws).strikes >= 3) return this.leave(seat, false);
  }

  fetch(request) {
    return this.run(async () => {
      if (request.method === "POST") {
        const body = await request.json();
        return json(new URL(request.url).pathname === "/recap" ? this.redeem(body) : await this.open(body));
      }
      if (!this.entry) return json(error("expired"));
      // Public selectors only. The matching private proof still has to arrive in ATTACH.
      const slot = request.headers.get("Sec-WebSocket-Protocol").split(",")[2].trim();
      const grant = this.entry.grants.find(g => g.slot === slot);
      if (!grant || (grant.kind === "PAIR") !== (new URL(request.url).pathname === "/phone"))
        return json(error("expired"));
      for (const p of this.pending.values()) if (p.slot === slot) return json(error("busy"));
      const [client, ws] = Object.values(new WebSocketPair());
      const pending = { slot, until: Math.min(grant.until, Date.now() + 5000) };
      this.ctx.acceptWebSocket(ws);
      ws.serializeAttachment(pending);
      this.pending.set(ws, pending);
      return new Response(null, { status: 101, webSocket: client, headers: { "Sec-WebSocket-Protocol": "wt1" } });
    });
  }

  async open({ kind, route, version, member, resume, until, challenge }) {
    const now = Date.now();
    let request;
    if (kind === "CREATE") {
      if (this.entry || now >= until) return error("expired");
      this.entry = { route, until, version: 0, grants: [] };
    } else {
      if (!this.live || route !== this.entry.route) return error("expired");
      if (kind === "PHONE_RESUME") {
        const seat = this.live.members.find(s => s.pair?.active && s.pair.resume === resume);
        if (!seat || !resume) return error("pairExpired");
        if (seat.lost) return error("busy");
        member = seat.number;
        request = seat.pair.request;
        kind = "PAIR";
        this.revoke(g => g.kind === "PAIR" && g.member === member);
      } else if (kind === "PAIR") {
        const seat = this.pairs.consume(challenge, now);
        if (!seat) return error("pairExpired");
        member = seat.number;
        request = seat.pair.request;
        until = seat.pair.until;
      } else if (kind === "JOIN") {
        if (version !== this.live.version) return error("expired");
        if (this.live.members.length >= 6) return error("full");
        if (this.entry.grants.filter(g => g.kind === "JOIN").length >= 10) return error("busy");
      } else {
        const held = m => m.number === member && m.resume === resume;
        if (!this.live.members.some(held)) {
          if (!this.live.away.some(held)) return error("expired");
          if (this.live.members.length >= 6) return error("full"); // told before it opens a socket; attach decides
        }
        // One outstanding resume per seat, independent of the ten JOIN grants.
        this.revoke(g => g.kind === "RESUME" && g.member === member);
      }
    }
    const proof = nonce(), slot = nonce();
    until = Math.min(this.entry.until, now + 10000, until ?? Infinity);
    this.entry.grants.push({ kind, version, member, resume, request, slot, hash: await digest(proof), until });
    this.dirty = true;
    return frame("OPEN", { route, slot, proof, until });
  }

  // A new code. For a host that has none (keep: a guest made host) the earlier ones stay good while the room lives,
  // since guests still hold them; a removal voids them all.
  async replace(keep) {
    const e = this.entry;
    if (e.version >= 31) return error("busy");
    if (Date.now() < e.rotateAt) return error("throttled", undefined, e.rotateAt - Date.now());
    // If the isolate is lost between the two objects' commits, never recover a
    // removed seat or an obsolete grant from a pre-rotation snapshot.
    if (e.version) await this.ctx.storage.put("entry", { ...e, rotating: true });
    const result = await directory(this.env, "replace", { route: e.route, version: e.version, keep });
    if (result.reason === "busy") {
      this.dirty = true; // Clear the rotation fence. No mapping or grant has changed.
      return result;
    }
    if (result.version !== e.version + 1) throw Error();
    if (e.version) e.rotateAt = Date.now() + 10000;
    e.version = result.version;
    e.until = result.until;
    this.revoke(g => g.kind === "JOIN");
    return frame("INVITATION", { code: result.code, until: e.until });
  }

  async attach(ws, m, slot) {
    const e = this.entry;
    const index = e.grants.findIndex(g => g.slot === slot);
    if (index < 0) return drop(ws, error("expired"));
    const [grant] = e.grants.splice(index, 1);
    this.dirty = true;
    if (m.type === "ERROR") return drop(ws, m);
    if (grant.hash !== await digest(m.proof)) return drop(ws, error("expired"));
    const now = Date.now();
    if (now >= grant.until || now >= e.until) return drop(ws, error("expired"));
    if (grant.kind === "PAIR" && !m.name) return this.pairs.attach(ws, grant, now);
    const kind = m.movie ? "CREATE" : m.name ? "JOIN" : "RESUME";
    if (kind !== grant.kind) return drop(ws, error("forbidden"));
    let invite;
    if (kind === "CREATE") {
      if (this.live) return drop(ws, error("expired"));
      const { movie, duration, fpsMilli } = m;
      invite = await this.replace();
      if (invite.type === "ERROR") {
        drop(ws, invite);
        return this.close("cancelled");
      }
      if (Date.now() + duration + COUNTDOWN > e.until) {
        drop(ws, error("tooLong"));
        return this.close("cancelled");
      }
      this.live = e.live = { version: e.version, host: 1, term: 1, grace: 0, idle: now + IDLE, next: 1, seq: 0,
        members: [], away: [], timeline: lobby(duration, 1), title: frame("TITLE", { g: 1, movie, duration, fpsMilli }) };
    }
    const r = this.live;
    const resume = nonce();
    const resumeHash = await digest(resume);
    let seat;
    if (kind === "RESUME") {
      const held = s => s.number === grant.member && s.resume === grant.resume;
      seat = r.members.find(held);
      if (seat) {
        this.evict(seat.number, "replaced");
        if (seat.number === r.host) this.assignHost(seat);
      } else {
        // Its place went with the grace. The seat takes one again, in join order, if one is free.
        const index = r.away.findIndex(held);
        if (index < 0) return drop(ws, error("expired"));
        if (r.members.length >= 6) return drop(ws, error("full"));
        [seat] = r.away.splice(index, 1);
        r.members.push(seat);
        r.members.sort((a, b) => a.number - b.number);
      }
    } else {
      if (kind === "JOIN" && grant.version !== r.version) return drop(ws, error("expired"));
      if (r.members.length >= 6) return drop(ws, error("full"));
      seat = { number: r.next++, name: m.name, last: 0 };
      r.members.push(seat);
    }
    Object.assign(seat, { resume: resumeHash, ping: now, sampleAt: now, samples: 0, extra: false,
      lost: 0, ready: !!invite, phase: invite ? "fileReady" : "joined", level: m.level });
    this.seats.set(seat.number, ws);
    this.heartbeat(ws, seat);
    send(ws, frame("WELCOME", { member: seat.number, until: e.until, resume, nextId: seat.last + 1,
      ...(seat.pair?.active && { paired: true }),
      // Level 5, and only while the service has a model key: a late joiner may ask for The Story So Far.
      ...(seat.level >= 5 && this.env.ANTHROPIC_API_KEY && { recap: true }) }));
    this.rosterChanged(now, ws, seat.included && !seat.late && seat.number, !seat.included);
    delete seat.late;
    if (seat.number === r.host) this.handOver();
    if (invite) send(ws, invite);
  }

  snapshot(ws, full) {
    const r = this.live;
    if (full) send(ws, r.title);
    send(ws, frame("HOST", { term: r.term, member: r.grace ? 0 : r.host,
      previous: r.grace ? r.host : r.previous ?? r.host, until: r.grace }));
    send(ws, frame("PEOPLE", { g: r.title.g, seq: r.seq,
      members: r.members.map(m => [m.number, m.name, m.phase, m.ready, !!m.included]) }));
    this.state(ws);
  }

  // The languages the host's film started in go only to a TV that said it takes them: an
  // older one drops its seat for a field it does not know.
  state(ws) {
    const { timeline, idle, tracks, members } = this.live;
    const takes = tracks && members.find(m => this.seats.get(m.number) === ws)?.level >= 3;
    send(ws, frame("STATE", { ...timeline.state, until: idle || timeline.state.until, ...(takes && tracks) }));
  }

  rosterChanged(now, newcomer, rebind, outside) {
    const { mode, cause, at } = this.live.timeline.state;
    // Only a TV that is part of the start can stop it. One outside it (it arrived during the
    // countdown, or the host started without it) changes nobody's start by arriving, leaving,
    // dropping its link or being removed: it joins the film late.
    if (outside && cause === "start" && now < at) return this.publish(newcomer);
    if (mode === "hold" || mode === "running" || mode === "paused" || rebind) this.advance(now, null, null, true, rebind);
    this.publish(newcomer);
  }

  publish(newcomer, title = false) {
    this.dirty = true;
    this.live.seq++;
    for (const ws of this.seats.values()) this.snapshot(ws, title || ws === newcomer);
  }

  start(seat, m, now) {
    const r = this.live, s = r.timeline.state;
    if (m.rev !== s.rev) return "stale";
    if (m.type === "CANCEL_START") {
      if (s.cause !== "start" || now >= s.at) return "stale";
      return this.advance(now, seat, { ...m, type: "PAUSE" });
    }
    if (s.mode !== "lobby" || !canStart(r, m)) return "stale";
    if (now + r.title.duration + COUNTDOWN > this.entry.until) return "tooLong";
    r.timeline = scheduleStart(r.timeline, now, r.host);
    r.idle = 0;
    this.outside();
    if ("audio" in m) r.tracks = { audio: m.audio, subs: m.subs };
    for (const p of r.members) p.included = !m.exclude.includes(p.number);
    this.publish();
  }

  advance(now, seat, command, rosterChanged = false, rebind) {
    const r = this.live, old = r.timeline.state;
    const members = r.members.map(m => ({ member: m.number, active: m.included && m.ready && !m.lost,
      checking: m.included && !m.lost && (m.phase === "checking" || m.phase === "joined"),
      missing: m.included && !!m.lost, catching: m.phase === "catching", rtt: m.rtt }));
    const result = reduce(r.timeline, { host: r.grace ? 0 : r.host, term: r.term, members, rosterChanged, rebind },
      now, seat?.number, command);
    r.timeline = result.timeline;
    const s = r.timeline.state;
    if (result.late?.length) {
      for (const m of r.members) if (result.late.includes(m.number)) {
        if (m.ready) m.phase = "catching";
        if (m.lost) m.late = true;
      }
      if (!rosterChanged) this.publish();
    } else if (s !== old) {
      this.dirty = true;
      if (s.mode === "finished" || s.mode === "lobby") {
        r.idle = (s.mode === "finished" ? Math.min(old.until, now) : now) + IDLE;
        this.outside();
        if (!rosterChanged) this.publish();
      } else if (!rosterChanged) {
        for (const ws of this.seats.values()) this.state(ws);
      }
    }
    return result.error;
  }

  setTitle({ rev, movie, duration, fpsMilli }, now) {
    const r = this.live, s = r.timeline.state;
    const sameLobbyMovie = s.mode === "lobby" && movie === r.title.movie;
    if (rev !== s.rev || (s.mode !== "finished" && !sameLobbyMovie)) return "stale";
    if (now + duration + COUNTDOWN > this.entry.until) return "tooLong";
    r.timeline = lobby(duration, r.host, r.timeline);
    r.title = frame("TITLE", { g: r.timeline.state.g, movie, duration, fpsMilli });
    r.idle = now + IDLE;
    this.outside();
    for (const m of r.members) {
      delete m.copies;
      m.ready = m.number === r.host;
      m.phase = m.lost ? "reconnecting" : m.ready ? "fileReady" : "joined";
    }
    this.publish(null, true);
  }

  // Level 5: the cuts a guest in the lobby can play, for the host's TV alone to pick the copy most of the room
  // can watch. Kept with the seat for this film only. Unavailable tells the guest nobody takes them.
  copies(seat, m) {
    const r = this.live;
    if (seat.number === r.host || !(seat.level >= 5)) return "forbidden";
    if (r.timeline.state.mode !== "lobby") return "stale";
    const sent = seat.copies?.g === r.title.g ? seat.copies.sent : 0;
    // The same cuts again (a guest's new link sends them from memory) cost nothing: the one a second still bounds them.
    const same = sent && JSON.stringify(seat.copies.list) === JSON.stringify(m.copies);
    if (sent >= 4 && !same) return "throttled";
    seat.copies = { g: r.title.g, list: m.copies, sent: same ? sent : sent + 1 };
    return this.relayCopies(seat) ? undefined : "unavailable";
  }

  relayCopies(seat) {
    const r = this.live, host = r.members.find(p => p.number === r.host), ws = host && this.seats.get(host.number);
    if (r.grace || !ws || !(host.level >= 5)) return false;
    send(ws, frame("COPIES", { member: seat.number, g: r.title.g, copies: seat.copies.list }));
    return true;
  }

  // A level 5 host that comes back or takes over hears every guest's cuts for the film in the lobby again.
  handOver() {
    const r = this.live;
    if (r.timeline.state.mode !== "lobby") return;
    for (const m of r.members) if (m.number !== r.host && m.copies?.g === r.title.g && !this.relayCopies(m)) break;
  }

  preparation(seat, m, now) {
    const r = this.live, s = r.timeline.state;
    const starting = s.cause === "start" && now < s.at;
    const invalidating = seat.included && m.type === "STATUS" && seat.phase === "fileReady" &&
      ["checking", "loading"].includes(m.phase);
    // A waiting guest verifies this file generation independently of transport revisions.
    // Generation, connection and command order were checked before dispatch.
    const waiting = !seat.included && !seat.ready && seat.number !== r.host && m.type === "STATUS" &&
      m.rev < s.rev && ["checking", "loading", "fileReady"].includes(m.phase);
    // A loss of consent or file can cross START in flight with the previous lobby revision.
    const crossed = s.cause === "start" && m.rev === s.rev - 1 &&
      ((m.type === "READY" && !m.value) || (starting && invalidating));
    if (s.mode === "finished" || (m.rev !== s.rev && !crossed && !waiting)) return "stale";
    const host = seat.number === r.host;
    // RESUME already accounted for this seat. Its first check must not reset the cap.
    const reopen = seat.included && m.phase === "checking" && seat.phase !== "joined";
    const outside = !seat.included;
    if (m.type === "READY") {
      // Ready from outside a start under way waits for the film: it must not undo the others' start.
      if ((host && (s.mode === "lobby" || seat.included)) || (m.value && (seat.phase !== "fileReady" || (starting && outside))))
        return "forbidden";
      if (seat.ready === m.value) return;
      if (!m.value && seat.included) {
        if (s.cause !== "start" || now >= s.at + LATE_WITHDRAW) return "stale";
        if (now >= s.at) this.advance(now, seat, { ...m, type: "PAUSE" });
      }
      seat.ready = m.value;
      if (!m.value) {
        seat.included = false;
        seat.phase = "fileReady";
      }
      if (s.mode === "lobby") r.idle = now + IDLE;
      else if (m.value && !starting) {
        seat.included = true;
        seat.phase = "catching";
      }
    } else {
      if (seat.phase === m.phase) {
        seat.rtt = m.rtt;
        return;
      }
      if (m.phase === "watching" || m.phase === "catching") {
        if (!seat.included || !seat.ready || starting) return "forbidden";
      } else seat.ready = m.phase === "fileReady" && (seat.included || (host && s.mode === "lobby"));
      seat.rtt = m.rtt;
      seat.phase = m.phase === "fileReady" && seat.included ? "catching" : m.phase;
      // Progress on a waiting TV doesn't change consent or the countdown.
      if (starting && !invalidating) return this.publish();
    }
    this.rosterChanged(now, null, reopen && seat.number, outside);
  }

  // A TV that came in while the film plays (outside it, not the host) asks once per film for The Story So Far: a single-use
  // proof for one POST /recap, good for a minute, for the room's own film up to its position floored to five minutes.
  async recap(ws, seat, m, now) {
    const r = this.live, s = r.timeline.state;
    const at = recapCut(r, now);
    if (!this.env.ANTHROPIC_API_KEY || !(seat.level >= 5) || seat.included || seat.number === r.host ||
        !["running", "paused", "hold"].includes(s.mode) || (s.cause === "start" && now < s.at) ||
        at < RECAP_FROM || seat.recap === r.title.g) return send(ws, error("forbidden", m.id));
    const recent = (r.recaps ?? []).filter(t => t > now - HOUR);
    if (recent.length >= RECAPS) return send(ws, error("throttled", m.id, recent[0] + HOUR - now));
    r.recaps = [...recent, now];
    seat.recap = r.title.g;
    const proof = nonce(), until = Math.min(this.entry.until, now + RECAP_LIFE);
    this.entry.grants.push({ kind: "RECAP", member: seat.number, g: r.title.g, at, hash: await digest(proof), until });
    send(ws, frame("RECAP_GRANT", { id: m.id, proof, at, until }));
    send(ws, frame("ACK", { id: m.id }));
  }

  // The edge's POST /recap, with the proof's digest: used once, it names the film and the cut, never the TV.
  redeem({ hash }) {
    const e = this.entry, r = this.live, now = Date.now();
    const grant = e?.grants.find(g => g.kind === "RECAP" && g.hash === hash);
    if (!grant) return error("expired");
    e.grants.splice(e.grants.indexOf(grant), 1);
    this.dirty = true;
    const mode = r?.timeline.state.mode;
    if (now >= grant.until || grant.g !== r?.title.g || mode === "lobby" || mode === "finished" ||
        !r.members.some(m => m.number === grant.member) || grant.at > recapCut(r, now)) return error("expired"); // rewound since
    return { movie: r.title.movie, at: grant.at };
  }

  canSocial(seat, now) {
    const s = this.live.timeline.state;
    return !!seat.included && seat.ready && !seat.lost && ["running", "paused", "hold"].includes(s.mode) &&
      !(s.cause === "start" && now < s.at);
  }

  // Only authenticated callers. The pairing handler orders phone ids independently.
  // Keep bounded rate deadlines and a sequence, never a social frame or its content.
  social(ws, seat, m, now) {
    const r = this.live, tv = this.seats.get(seat.number), phone = ws !== tv;
    if (!tv || !r.members.includes(seat) || (phone && this.pairs?.phone(seat.number) !== ws) ||
        (m.type !== "REACT" && !(phone && m.type === "CHAT"))) return send(ws, error("forbidden", m.id));
    // Count even replayed TV ids, waiting seats and full-room attempts. Allow a
    // stalled remote to catch up, and a phone to send five chats plus a reaction.
    if (!this.rates.has(ws)) this.rates.set(ws, { strikes: 0 });
    const rates = this.rates.get(ws);
    if (limited(rates, "social", phone ? 6 : 4, now)) {
      if (!phone) return this.throttle(ws, seat, m.id);
      send(ws, error("throttled", m.id));
      if (++rates.strikes >= 3) this.pairs.end(seat);
      return;
    }
    rates.strikes = 0;
    const ack = frame("ACK", { id: m.id });
    if (!phone) {
      if (m.id <= seat.last) return send(ws, ack);
      seat.last = m.id;
      this.dirty = true;
    }
    if (!this.canSocial(seat, now)) return send(ws, error("forbidden", m.id));
    const chat = m.type === "CHAT";
    const key = chat ? "chatSlots" : "reactSlots";
    const slots = (seat[key] ?? []).filter(t => t > now);
    if (slots.length >= (chat ? 5 : 1)) return send(ws, error("throttled", m.id, slots[0] - now));
    const room = (r.socialSlots ?? []).filter(t => t > now);
    if (room.length >= 6) return send(ws, error("throttled", m.id, room[0] - now));
    if (chat) seat.chatSlots = [...slots, now + 10000];
    const text = chat && chatText(m.text);
    if (chat && !text) return send(ws, error(chatTooLong(m.text) ? "tooLong" : "badText", m.id)); // a page from before a limit change says why
    if (!chat) {
      if (limited(r, "reactionSlots", 4, now))
        return send(ws, error("throttled", m.id, r.reactionSlots[0] + 1000 - now));
      seat.reactSlots = [now + 1000];
    }
    r.socialSlots = [...room, now + 1000];
    r.socialSeq = (r.socialSeq ?? 0) + 1;
    this.dirty = true;
    const event = frame(chat ? "MESSAGE" : "REACTION", { seq: r.socialSeq, member: seat.number,
      name: seat.name, ...(chat ? { text } : { emoji: m.emoji }) });
    for (const member of r.members) {
      const client = this.seats.get(member.number);
      if (!client || !this.canSocial(member, now)) continue;
      send(client, event);
      const paired = this.pairs?.phone(member.number);
      if (paired) send(paired, event);
    }
    send(ws, ack);
  }

  webSocketMessage(ws, data) {
    const received = Date.now();
    return this.run(async () => {
      const waiting = this.pending.get(ws);
      if (waiting) {
        this.pending.delete(ws);
        return this.attach(ws, parse(data, "attach"), waiting.slot);
      }
      const r = this.live;
      const owner = r?.members.find(s => this.pairs.links.get(s.number) === ws);
      if (owner) return this.pairs.message(ws, owner, data, received);
      const m = parse(data, "command");
      const seat = r?.members.find(s => this.seats.get(s.number) === ws);
      if (!seat) return drop(ws);
      if (m.type === "ERROR") {
        drop(ws, m);
        return this.leave(seat, false);
      }
      if (m.type === "LEAVE") return this.leave(seat, true);
      if (m.type === "REACT") return this.social(ws, seat, m, received);
      if (!this.rates.has(ws)) this.rates.set(ws, { strikes: 0 });
      const rates = this.rates.get(ws);
      if (m.type === "PING") {
        // Keep the sample window through object sleep. Allow one liveness check after a missed heartbeat.
        if (received < seat.sampleAt + 5000 && seat.samples < 5) seat.samples++;
        else if (received >= seat.ping + 14000) seat.extra = false;
        else if (!seat.extra && received >= seat.ping + 2500) seat.extra = true;
        else if (received >= seat.sampleAt + 30000) {
          seat.sampleAt = received;
          seat.samples = 1;
        } else return this.throttle(ws, seat);
        rates.strikes = 0;
        seat.ping = received;
        this.heartbeat(ws, seat);
        return send(ws, frame("PONG", { a: m.a, b: received, c: Date.now(), rev: r.timeline.state.rev }));
      }
      const cancelling = m.type === "PHONE" && m.action !== "offer" && seat.pair;
      if (!cancelling && overLimit(rates, m, received, seat.ready, r.timeline.state)) return this.throttle(ws, seat, m.id);
      rates.strikes = 0;
      if (m.id <= seat.last) {
        this.snapshot(ws, true);
        return send(ws, frame("ACK", { id: m.id }));
      }
      seat.last = m.id;
      this.dirty = true; // WELCOME.nextId must fence even a rejected or read-only command.
      if (m.type === "PHONE" || m.type === "CONFIRM") {
        const reason = await this.pairs.tv(seat, m);
        return send(ws, reason ? error(reason, m.id) : frame("ACK", { id: m.id }));
      }
      if (m.type === "SNAPSHOT") this.snapshot(ws, true);
      else if (m.g && m.g !== r.title.g) return send(ws, error("stale", m.id));
      else if (m.type === "COPIES") {
        const reason = this.copies(seat, m);
        return send(ws, reason ? error(reason, m.id) : frame("ACK", { id: m.id }));
      }
      else if (m.type === "RECAP") return this.recap(ws, seat, m, Date.now());
      else if (m.type === "READY" || m.type === "STATUS" || transport.has(m.type)) {
        const reason = transport.has(m.type) || ["buffering", "buffered", "finished"].includes(m.phase)
          ? this.advance(Date.now(), seat, m) : this.preparation(seat, m, Date.now());
        if (reason) return send(ws, error(reason, m.id));
      } else {
        if (seat.number !== r.host || r.grace) return send(ws, error("forbidden", m.id));
        if (m.term !== r.term) return send(ws, error("stale", m.id));
        if (m.type === "END") return this.close("ended");
        if (m.type === "TRACKS") {
          // The host's languages now: a TV that joins the film from here on starts in them (STATE). Nobody's
          // player changes for them, so nothing is sent; they go with the film like START's.
          if (["lobby", "finished"].includes(r.timeline.state.mode)) return send(ws, error("stale", m.id));
          r.tracks = { audio: m.audio, subs: m.subs };
          return send(ws, frame("ACK", { id: m.id }));
        }
        if (m.type === "SET_TITLE" || m.type === "START" || m.type === "CANCEL_START") {
          const reason = m.type === "SET_TITLE" ? this.setTitle(m, Date.now()) : this.start(seat, m, Date.now());
          return send(ws, reason ? error(reason, m.id) : frame("ACK", { id: m.id }));
        }
        const removed = r.members.find(s => s.number === m.member);
        if (m.type === "REMOVE" && (!removed || removed === seat)) return send(ws, error("forbidden", m.id));
        const invite = await this.replace(m.type === "INVITE");
        if (invite.type === "ERROR") return send(ws, { ...invite, id: m.id });
        r.version = this.entry.version;
        if (r.idle) r.idle = Date.now() + IDLE;
        if (removed) {
          this.evict(removed.number, "removed");
          this.forget(removed);
          this.rosterChanged(received, null, 0, !removed.included);
        } else for (const socket of this.seats.values()) this.state(socket);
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
    if (!r.members.length) return this.close("empty");
    this.rosterChanged(Date.now(), null, 0, !seat.included);
  }

  abandon(ws) {
    const pending = this.pending.get(ws);
    if (!pending) return;
    this.pending.delete(ws);
    if (this.entry?.grants.some(g => g.slot === pending.slot && g.kind === "PAIR"))
      this.revoke(g => g.slot === pending.slot);
  }

  webSocketClose(ws) {
    return this.run(() => {
      this.abandon(ws);
      const owner = this.live?.members.find(s => this.pairs.links.get(s.number) === ws);
      if (owner) return this.pairs.detach(owner);
      const seat = this.live?.members.find(s => this.seats.get(s.number) === ws);
      if (seat) return this.leave(seat, false);
    });
  }
  webSocketError(ws) { return this.webSocketClose(ws); }
}
