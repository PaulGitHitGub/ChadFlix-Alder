import { digest, error, frame, nonce, parse } from "./wire.js";

const verified = seat => ["fileReady", "catching", "watching"].includes(seat.phase) && !seat.lost;

// A phone attachment cannot grant pairing or restore a room.
export class Pairs {
  constructor(room, send, drop) {
    this.room = room;
    this.send = send;
    this.drop = drop;
    this.links = new Map();
  }

  phone(number) {
    const seat = this.room.live?.members.find(s => s.number === number);
    return seat?.pair?.active ? this.links.get(number) : undefined;
  }

  restore(ws, saved) {
    const seat = this.room.live?.members.find(s => s.number === saved.phone);
    if (!seat?.pair?.attached || seat.pair.request !== saved.request || this.links.has(saved.phone))
      return this.drop(ws);
    if (saved.ping) seat.pair.ping = saved.ping;
    this.links.set(saved.phone, ws);
  }

  // All of these calls run inside the room's serialized turn.
  consume(hash, now) {
    const seat = this.room.live.members.find(s => s.pair?.hash === hash);
    if (!hash || !seat || !verified(seat) || now >= seat.pair.until) return;
    delete seat.pair.hash;
    return seat;
  }

  attach(ws, grant, now) {
    const seat = this.room.live.members.find(s => s.number === grant.member);
    const p = seat?.pair;
    if (!p || p.request !== grant.request || seat.lost || p.resume !== grant.resume ||
        (!p.active && (p.attached || !verified(seat) || now >= p.until)))
      return this.drop(ws, error("pairExpired"));
    if (p.active) this.detach(seat, frame("CLOSED", { reason: "replaced" }));
    Object.assign(p, { attached: true, last: 0, ping: now });
    this.links.set(seat.number, ws);
    ws.serializeAttachment({ phone: seat.number, request: p.request });
    if (p.active) return this.send(ws, frame("PAIRED", { member: seat.number, active: true, name: seat.name }));
    const comparison = String(crypto.getRandomValues(new Uint32Array(1))[0] % 10000).padStart(4, "0");
    const check = frame("PAIR_CHECK", { request: p.request, comparison, until: p.until });
    this.send(ws, { ...check, remainingMs: p.until - now });
    this.send(this.room.seats.get(seat.number), check);
  }

  // An approved phone may sleep through a movie. Its socket has a shorter lifetime than its grant.
  detach(seat, message) {
    const p = seat.pair;
    if (!p?.active) return this.end(seat);
    const ws = this.links.get(seat.number);
    this.links.delete(seat.number);
    this.room.dirty = true;
    p.attached = false;
    delete p.enabled;
    if (ws) this.drop(ws, message);
  }

  end(seat) {
    if (!seat?.pair) return;
    const member = seat.number, ws = this.links.get(member);
    delete seat.pair;
    this.links.delete(member);
    this.room.revoke(g => g.kind === "PAIR" && g.member === member);
    const off = frame("PAIRED", { member, active: false });
    if (this.room.seats.has(member)) this.send(this.room.seats.get(member), off);
    if (ws) this.drop(ws, off);
  }

  // Reconcile after restore and on each turn. The countdown has no separate start broadcast.
  sync(now) {
    let next = Infinity;
    const r = this.room.live;
    if (!r.pairSeq) return next;
    for (const seat of r.members) {
      const p = seat.pair;
      if (!p) continue;
      const phone = this.links.get(seat.number);
      const until = Math.min(p.until || Infinity, p.attached ? p.ping + 35000 : Infinity);
      if (p.active && !p.attached) continue;
      if (now >= until || (p.attached && !phone)) {
        this.detach(seat);
        continue;
      }
      // A spent QR must leave Scan as soon as its one-use grant disappears.
      if (!p.active && (!verified(seat) || p.g !== r.title.g || (!p.hash && !p.attached &&
          !this.room.entry.grants.some(g => g.kind === "PAIR" && g.request === p.request)))) {
        this.end(seat);
        continue;
      }
      next = Math.min(next, until);
      if (!p.active) continue;
      const enabled = this.room.canSocial?.(seat, now) ?? false;
      if (enabled !== p.enabled) {
        p.enabled = enabled;
        this.send(phone, frame("CHAT_READY", { value: enabled }));
      }
      const s = r.timeline.state;
      if (s.cause === "start" && s.at > now) next = Math.min(next, s.at);
    }
    return next;
  }

  async tv(seat, m) {
    const p = seat.pair;
    if (m.type === "CONFIRM") return this.confirm(seat, m, "tv");
    if (m.action !== "offer") return this.end(seat);
    if (!verified(seat) || p?.active) return "forbidden";
    this.end(seat);
    const room = this.room, r = room.live;
    const challenge = nonce(), hash = await digest(challenge);
    const until = Math.min(Date.now() + 60000, room.entry.until);
    const request = r.pairSeq = (r.pairSeq ?? 0) + 1;
    seat.pair = { request, hash, until, g: r.title.g };
    this.send(room.seats.get(seat.number), frame("PAIR_OFFER", { id: m.id, challenge, until }));
  }

  async confirm(seat, m, side) {
    const p = seat.pair;
    if (!p?.attached || p.request !== m.request || p.active || Date.now() >= p.until) return "pairExpired";
    if (!m.allow) return this.end(seat);
    p[side] = true;
    if (!p.tv || !p.mobile) return;
    const resume = nonce();
    p.resume = await digest(resume);
    if (Date.now() >= p.until) return this.end(seat);
    p.active = true;
    delete p.until;
    const paired = frame("PAIRED", { member: seat.number, active: true });
    this.send(this.room.seats.get(seat.number), paired);
    this.send(this.links.get(seat.number), { ...paired, name: seat.name, resume });
  }

  async message(ws, seat, data, now) {
    const p = seat.pair;
    let m = parse(data, "phone");
    if (m.type === "ERROR" && p.active && this.room.social) m = parse(data, "social");
    if (m.type === "PING") {
      if (now < p.ping + 10000) return;
      p.ping = now;
      ws.serializeAttachment({ phone: seat.number, request: p.request, ping: now });
      return this.send(ws, frame("PONG", { a: m.a, b: now, c: Date.now(), rev: 0 }));
    }
    if (m.type === "PHONE" && m.action !== "offer") return this.end(seat);
    if (m.type === "ERROR" || m.type === "PHONE" || (p.active && m.type === "CONFIRM")) return this.detach(seat);
    if (m.id <= p.last) return;
    p.last = m.id;
    this.room.dirty = true;
    if (p.active && (m.type === "CHAT" || m.type === "REACT")) return this.room.social(ws, seat, m, now);
    const reason = await this.confirm(seat, m, "mobile");
    if (seat.pair) this.send(ws, reason ? error(reason, m.id) : frame("ACK", { id: m.id }));
  }
}
