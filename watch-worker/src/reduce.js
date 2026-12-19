// Pure timeline. The room supplies server time, authenticated TV member numbers and the
// current roster (including reserved seats). Only connected participants are active.
// Route transport, buffering, buffered, finished and source rechecks here.
// Actor zero is an automatic change. Omit "by" and the name for those pauses.
export const COUNTDOWN = 10000;
// The others stand still for one TV's buffering this often. After that the TV catches up alone.
const WAITS = 3, WINDOW = 300000;

export function lobby(duration, actor, previous) {
  const { state, waits = {}, lastId = {} } = previous ?? {};
  return { duration, waits, lastId, barrier: null, wakeAt: 0,
    state: { g: (state?.g ?? 0) + 1, rev: (state?.rev ?? 0) + 1, mode: "lobby",
      media: 0, at: 0, until: 0, cause: previous ? "title" : "create", actor } };
}

// Confirm the exact seats the host saw. Even a held seat counts toward occupancy.
export function canStart({ members, host, seq }, command) {
  if (members.length < 2 || seq !== command.seq) return false;
  const waiting = members.filter(m => !m.ready || m.lost || m.phase !== "fileReady");
  return waiting.length === command.exclude.length &&
    waiting.every(m => m.number !== host && command.exclude.includes(m.number));
}

// Call after the separate START roster/readiness check. A restart retains each TV's
// waits and command IDs, including the pause that cancelled a previous countdown.
export function scheduleStart(previous, now, host) {
  const { state: { g, rev, mode }, duration, waits = {}, lastId = {} } = previous;
  if (mode !== "lobby") return previous;
  const at = now + COUNTDOWN;
  return { duration, waits, lastId, barrier: null, wakeAt: at + duration,
    state: { g, rev: rev + 1, mode: "running", media: 0, at, until: at + duration, cause: "start", actor: host } };
}

export function position({ state: s, duration }, now) {
  const elapsed = s.mode === "running" ? Math.max(0, now - s.at) : 0;
  return Math.min(duration, Math.max(0, s.media + elapsed));
}

// Commit the returned timeline even on errors: deadlines come first and IDs are single use.
// Without a command this handles an alarm or a roster change. Only state goes on the wire.
export function reduce(previous, { host, term, members, rosterChanged, rebind }, now, actor = 0, command = null) {
  const t = { ...previous, lastId: {}, waits: {} };
  const result = { timeline: t };
  const watching = [], included = [];
  let rtt = 0;
  for (const m of members) {
    t.lastId[m.member] = previous.lastId[m.member] ?? 0;
    t.waits[m.member] = (previous.waits?.[m.member] ?? []).filter(at => now - at < WINDOW);
    // Joined and checking seats still owe a landing after file verification.
    if (m.active || m.checking) included.push(m.member);
    if (m.active && !m.catching) {
      watching.push(m.member);
      rtt = Math.max(rtt, m.rtt ?? 0);
    }
  }
  const lead = Math.min(1500, Math.max(500, 2 * rtt + 100));
  function commit(mode, media, cause, by, at = now, until, rounds = 0) {
    if (mode === "lobby") at = 0;
    t.rounds = rounds;
    until ??= mode === "running" ? at + t.duration - media :
      mode === "hold" ? now + (cause === "buffer" ? 10000 : 15000) : 0;
    t.state = { g: t.state.g, rev: t.state.rev + 1, mode, media, at, until, cause, actor: by };
    const seats = cause === "buffer" ? watching : included;
    const pending = t.barrier?.filter(m => m.missing) ?? [];
    t.barrier = mode === "hold" ? seats.map(member => ({ member, ready: false })).concat(pending) : null;
    t.wakeAt = until;
  }
  function release(by = 0) {
    const { media, until, cause, actor: owner } = t.state;
    const landing = cause !== "buffer";
    // A landing somebody waited out to its cap counts as a wait for each TV that missed it.
    if (landing && now >= until && t.barrier.some(m => m.ready))
      for (const m of t.barrier) if (!m.ready) t.waits[m.member]?.push(now);
    // An answer given more than one lead ago says nothing about that TV's link now: a TV
    // that has stood ready through a buffering wait can hear of the restart a second late.
    // Ask every seat again on a fresh revision, same target and deadline, so the
    // scheduled start only goes to TVs that answered within the last lead. Twice at
    // most: a link that stays jittery must not bounce the room until the deadline.
    // The host's Continue goes at once.
    const rounds = t.rounds ?? 0;
    if (!by && rounds < 2 && now + lead < until && t.barrier.some(m => now - m.at > lead))
      return commit("hold", media, landing ? "continue" : cause, owner, now, until, rounds + 1);
    if (landing && t.barrier.length) {
      result.late = t.barrier.filter(m => !m.ready).map(m => m.member);
      // Reserve the whole landing window, then give every TV the same future anchor.
      commit("running", media, "continue", by, now + lead);
    } else if (t.barrier.some(m => m.ready)) {
      commit("running", media, "continue", by, Math.max(now, Math.min(now + lead, until)));
    // Nobody is ready and nobody pressed anything: the buffering wait becomes a landing
    // for the TVs still in the film, and the room plays on by itself when they are back.
    } else if (!by && included.length) commit("hold", media, "continue", owner);
    else commit("paused", media, "pause", by);
  }
  // The room arms its alarm for wakeAt. Keep the full wait deadline in STATE.
  function checkHold() {
    t.wakeAt = t.state.until - (t.state.cause === "buffer" && t.barrier.some(m => m.ready) ? lead : 0);
    if (now >= t.wakeAt || t.barrier.every(m => m.ready)) release();
  }
  if (rosterChanged && t.state.cause === "start" && now < t.state.at) commit("lobby", 0, "cancelStart", 0);
  // One TV returning or rechecking never stops the others. It lands ahead of the room on its
  // own and starts when the room arrives. Only when nobody else is in the film, as after a
  // deployment dropped every link, does it freeze the room so they restart together.
  // A room that paused itself (actor zero) had no TV left in the film, and nobody to press
  // Play: the first TV back in the film, however it comes, restarts it the same way.
  const parked = t.state.mode === "paused" && !t.state.actor;
  if (parked ? included.length : rebind && t.state.mode === "running" && included.every(m => m === rebind))
    commit("hold", position(t, now), "continue", rebind || included[0]);
  if (t.barrier) {
    if (t.state.cause === "buffer") t.barrier = t.barrier.filter(m => watching.includes(m.member));
    else {
      // Preserve a deployment-wide loss even mid-jump. A lone disconnected
      // seat leaves the barrier, and a returning seat owes a fresh landing.
      const sharedLoss = !included.length || (rebind && included.length === 1);
      const pending = members.filter(p => p.missing && (sharedLoss ||
        t.barrier.some(m => m.missing && m.member === p.member)))
        .map(p => ({ member: p.member, ready: false, missing: true }));
      t.barrier = included.map(member => {
        const was = t.barrier.find(m => m.member === member);
        return { member, ready: !!was?.ready && members.some(p => p.member === member && p.active), at: was?.at };
      }).concat(pending);
    }
    checkHold();
  }
  if (t.state.mode === "running" && now >= t.state.until) commit("finished", t.duration, "finish", 0);
  if (!command) return result;
  const fail = error => ({ ...result, error });
  if (!members.some(m => m.member === actor && m.active)) return fail("forbidden");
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
    else if (s.mode !== "paused") {
      // The presser stopped first. Anchor on its own frame when it was in step, so it
      // never seeks to its own pause and the others only wait for the room at Play.
      const own = s.mode === "running" && Number.isSafeInteger(media) && Math.abs(media - target) <= 250;
      commit("paused", own ? Math.min(t.duration, Math.max(0, media)) : target, "pause", actor);
    }
    return result;
  }
  if (starting) return fail("stale");
  // A landing hold already has start intent. Never move its deadline or discard reports.
  if (type === "PLAY" && t.barrier && s.cause !== "buffer") return result;
  // Every Play is a landing hold. Aligned TVs answer at once, a TV still landing is waited for.
  if (type === "PLAY" && s.mode === "paused") commit("hold", target, "play", actor);
  else if (type === "SEEK" || type === "SKIP") {
    if (!Number.isSafeInteger(media)) return fail("invalid");
    const max = Math.max(0, t.duration - 1000);
    if (type === "SKIP" && (media <= target || media > max)) return fail("invalid");
    commit(s.mode === "paused" ? "paused" : "hold", Math.min(max, Math.max(0, media)),
      type === "SKIP" ? "skip" : "seek", actor);
  } else if (type === "CONTINUE" && t.barrier && s.cause === "buffer") {
    release(actor);
  } else if (type === "STATUS" && t.barrier && (phase === "buffered" || phase === "buffering")) {
    if (!t.barrier.some(m => m.member === actor)) return result;
    t.barrier = t.barrier.map(m => m.member === actor ? { member: actor, ready: phase === "buffered", at: now } : m);
    checkHold();
  } else if (type === "STATUS" && phase === "buffering") {
    // Reported only after 1.5 s continuous rebuffer. Explicit seeks have their own barrier.
    // Alone in the film it stops nobody: every stall is waited for, and none is counted.
    const others = watching.length > 1;
    if (!watching.includes(actor) || s.mode !== "running" || now < s.at || (others && t.waits[actor].length >= WAITS))
      return fail("stale");
    if (others) t.waits[actor].push(now);
    commit("hold", target, "buffer", actor);
  } else if (type === "STATUS" && phase === "finished") {
    if (actor !== host) return fail("forbidden");
    if (s.mode !== "running" || t.duration - target > 1000) return fail("invalid");
    commit("finished", t.duration, "finish", actor);
  } else return fail("stale");
  return result;
}
