// Pure timeline. The room supplies server time, authenticated TV member numbers and the
// current roster (including reserved seats). Only connected participants are active.
// Call after the separate START roster/readiness check. A restart retains the room's
// stall limit and command IDs, including the pause that cancelled a previous countdown.
export function scheduleStart({ state: { g, rev }, duration, nextStall = 0, lastId = {} }, now, host) {
  const at = now + 3000;
  return { duration, nextStall, lastId, barrier: null,
    state: { g, rev: rev + 1, mode: "running", media: 0, at, until: at + duration, cause: "start", actor: host } };
}

export function position({ state: s, duration }, now) {
  const elapsed = s.mode === "running" ? Math.max(0, now - s.at) : 0;
  return Math.min(duration, Math.max(0, s.media + elapsed));
}

// Commit the returned timeline even on errors: deadlines come first and IDs are single use.
// Without a command this handles an alarm or a roster change. Only state goes on the wire.
export function reduce(previous, { host, term, members }, now, actor = 0, command = null) {
  const t = { ...previous, lastId: {} };
  const active = [];
  let rtt = 0;
  for (const m of members) {
    t.lastId[m.member] = previous.lastId[m.member] ?? 0;
    if (m.active) {
      active.push(m.member);
      rtt = Math.max(rtt, m.rtt ?? 0);
    }
  }
  const lead = Math.min(1500, Math.max(500, 2 * rtt + 100));
  function commit(mode, media, cause, by, at = now) {
    const until = mode === "running" ? at + t.duration - media : mode === "hold" ? now + 10000 : 0;
    t.state = { g: t.state.g, rev: t.state.rev + 1, mode, media, at, until, cause, actor: by };
    t.barrier = mode === "hold" ? active.map(member => ({ member, ready: false })) : null;
  }
  function release(by = 0) {
    const { media, until } = t.state;
    if (t.barrier.some(m => m.ready)) {
      // Even the resume lead must fit inside the ten-second wait.
      commit("running", media, "continue", by, Math.min(now + lead, until));
    } else commit("paused", media, "pause", by);
  }
  if (t.barrier) {
    t.barrier = t.barrier.filter(m => active.includes(m.member));
    if (now >= t.state.until || t.barrier.every(m => m.ready)) release();
  }
  if (t.state.mode === "running" && now >= t.state.until) commit("finished", t.duration, "finish", 0);
  const result = { timeline: t };
  if (!command) return result;
  const fail = error => ({ ...result, error });
  if (!active.includes(actor)) return fail("forbidden");
  const { id, type, g, rev, media, phase } = command;
  const s = t.state;
  if (!Number.isSafeInteger(id) || id <= 0) return fail("invalid");
  if (g !== s.g) return fail("stale");
  if (id <= t.lastId[actor]) return { ...result, duplicate: true };
  t.lastId[actor] = id;
  if (["SEEK", "SKIP", "CONTINUE"].includes(type)) {
    if (actor !== host) return fail("forbidden");
    if (command.term !== term) return fail("stale");
  }
  if (!Number.isSafeInteger(rev) || rev < 1 || rev > s.rev || (rev !== s.rev && type !== "PAUSE"))
    return fail("stale");
  if (s.mode === "lobby" || s.mode === "finished") return fail("stale");
  const starting = s.cause === "start" && now < s.at;
  const target = position(t, now);
  if (type === "PAUSE") {
    if (starting) commit("lobby", 0, "cancelStart", actor);
    else if (s.mode !== "paused") commit("paused", target, "pause", actor);
    return result;
  }
  if (starting) return fail("stale");
  if (type === "PLAY" && s.mode === "paused") {
    commit("running", target, "play", actor, now + lead);
  } else if (type === "SEEK" || type === "SKIP") {
    if (!Number.isSafeInteger(media)) return fail("invalid");
    const max = Math.max(0, t.duration - 1000);
    if (type === "SKIP" && (media <= target || media > max)) return fail("invalid");
    if (s.mode === "hold") return fail("stale");
    commit(s.mode === "paused" ? "paused" : "hold", Math.min(max, Math.max(0, media)),
      type === "SKIP" ? "skip" : "seek", actor);
  } else if (type === "CONTINUE" && t.barrier) {
    release(actor);
  } else if (type === "STATUS" && t.barrier && (phase === "buffered" || phase === "buffering")) {
    if (!t.barrier.some(m => m.member === actor)) return fail("forbidden");
    t.barrier = t.barrier.map(m => m.member === actor ? { member: actor, ready: phase === "buffered" } : m);
    if (t.barrier.every(m => m.ready)) release();
  } else if (type === "STATUS" && phase === "buffering") {
    // Reported only after 1.5 s continuous rebuffer. Explicit seeks have their own barrier.
    if (s.mode !== "running" || now < s.at || now < t.nextStall) return fail("stale");
    t.nextStall = now + 60000;
    commit("hold", target, "buffer", actor);
  } else if (type === "STATUS" && phase === "finished") {
    if (actor !== host) return fail("forbidden");
    if (s.mode !== "running" || t.duration - target > 1000) return fail("invalid");
    commit("finished", t.duration, "finish", actor);
  } else return fail("stale");
  return result;
}
