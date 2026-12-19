(() => {
  "use strict";
  const $ = id => document.getElementById(id);
  const handle = /^[\w-]{21}[AQgw]$/;
  const positive = n => Number.isSafeInteger(n) && n > 0;
  const encoder = new TextEncoder();
  const storageKey = "watch.phone";
  let abort, route, resuming = false, retryMs = 2000;
  let socket, deadline, beat, request, member, ping, missed = 0, id = 0, pending = 0, stopped = false;
  const draft = $("draft"), picker = $("picker"), messages = $("messages");
  const piece = (tag, className = "", text = "") => Object.assign(document.createElement(tag), { className, textContent: text });
  const digits = (output, text) => output.replaceChildren(...[...text].map(digit => piece("span", "", digit)));

  // Opening the reaction row is the one state a screen reader needs told: React says whether it is expanded.
  const pick = open => { picker.hidden = !open; $("react").setAttribute("aria-expanded", open); };

  function show(page) {
    for (const section of document.querySelectorAll("section")) section.hidden = section.id !== page;
  }

  // byTv: the TV (or the room) ended the pairing, as opposed to this phone's own Disconnect or a lost connection.
  function finish(page, byTv = false) {
    stopped = true;
    clearTimeout(deadline);
    clearInterval(beat);
    abort?.abort();
    if (socket) socket.close();
    socket = null;
    request = member = ping = undefined;
    missed = pending = id = 0;
    draft.readOnly = $("approve").disabled = false;
    pick(false);
    draft.value = "";
    $("left").hidden = true;
    messages.replaceChildren();
    for (const key of ["comparison", "error", "profile"]) $(key).textContent = "";
    $("tvStopped").hidden = !byTv;
    show(page);
  }

  function forget(byTv) {
    try { sessionStorage.removeItem(storageKey); } catch { /* storage unavailable */ }
    resuming = false;
    finish("disconnected", byTv);
  }

  function fail() {
    if (stopped) return;
    if (!resuming) return finish(member ? "disconnected" : "expired");
    finish("reconnecting");
    if (!document.hidden) {
      deadline = setTimeout(resume, retryMs);
      retryMs = Math.min(30000, retryMs * 2);
    }
  }

  function send(type, fields) {
    if (!socket || socket.readyState !== 1 || socket.bufferedAmount > 16384) return fail();
    try { socket.send(JSON.stringify({ v: 1, type, ...fields })); }
    catch { fail(); }
  }

  function disconnect() {
    if (!stopped && socket?.readyState === 1) send("PHONE", { id: ++id, action: member ? "revoke" : "cancel" });
    if (resuming) forget();
    else finish("idle");
  }

  // Closing a transport must not revoke the seat's permission. Only this tab can resume it.
  function suspend() { finish(resuming ? "reconnecting" : "idle"); }
  function wake() {
    if (resuming && stopped && !document.hidden) resume();
  }
  // iOS Safari shows :active (the pressed look of the buttons) only where a touch listener exists.
  document.addEventListener("touchstart", () => {}, { passive: true });
  addEventListener("pagehide", suspend);
  addEventListener("pageshow", wake);
  addEventListener("online", wake);
  document.addEventListener("visibilitychange", () => {
    if (document.hidden && resuming) suspend();
    else wake();
  });
  addEventListener("hashchange", start);
  $("closePage").onclick = $("dismiss").onclick = () => {
    finish("idle");
    window.close();
  };
  $("retry").onclick = () => {
    $("retryHint").textContent = "Select Try Again on your TV and scan the new code.";
  };
  $("cancel").onclick = $("disconnect").onclick = disconnect;
  $("approve").onclick = () => {
    if (!request || $("approve").disabled) return;
    $("approve").disabled = true;
    send("CONFIRM", { id: ++id, request, allow: true });
  };

  function ready(enabled) {
    $("waiting").hidden = enabled;
    $("send").disabled = !enabled || !!pending;
    $("react").disabled = !enabled;
    if (!enabled) {
      pick(false);
      messages.replaceChildren();
    }
  }

  $("react").onclick = () => {
    pick(picker.hidden);
    messages.scrollTop = messages.scrollHeight; // The list shrinks or grows. Keep the newest line in view.
  };
  for (let emoji = 0; emoji < 6; emoji++) picker.children[emoji].onclick = () => {
    pick(false);
    if (!$("react").disabled) send("REACT", { id: ++id, emoji });
  };
  // From 30 characters on, how many are left (the field stops at 50, two lines on the TV), counted as the field's
  // maxlength counts them (UTF-16 units), so an emoji takes two and the line reaches 0 where the field stops.
  draft.oninput = () => {
    const n = draft.value.length;
    $("left").hidden = n < 30;
    $("left").textContent = `${Math.max(0, 50 - n)} left`;
  };
  draft.onkeydown = e => {
    if (e.key === "Enter" && !e.isComposing) { e.preventDefault(); draft.blur(); }
  };
  $("send").onclick = () => {
    if ($("send").disabled) return;
    const text = draft.value.trim();
    const message = !text ? "Enter a message." :
      [...text].length > 50 || encoder.encode(text).length > 160 ? "Keep it to 50 characters and 160 bytes." :
      /[\p{Cc}\p{Cs}\p{Cf}\p{Zl}\p{Zp}]|:\/\/|www\.|[\p{L}\d-]+\.[a-z]{2,}\b|(?:token|password|secret)\s*[:=]/iu.test(text.normalize("NFKC"))
        ? "Remove links and private information." : "";
    $("error").textContent = message;
    if (message) return;
    pending = ++id;
    draft.readOnly = $("send").disabled = true;
    send("CHAT", { id, text });
  };

  function decode(data) {
    if (typeof data !== "string" || data.length > 2048 || encoder.encode(data).length > 2048) return;
    const syntax = data.replace(/"(?:[^"\\]|\\.)*"/g, "");
    let m;
    try { m = JSON.parse(data); } catch { return; }
    if (m?.v !== 1 || /\.|\d[eE]/.test(syntax) || Object.keys(m).length !== syntax.split(":").length - 1) return;
    const schema = {
      OPEN: "route slot proof until", PAIR_CHECK: "request comparison until remainingMs",
      PAIRED: !m.active ? "member active" : resuming ? "member active name" : "member active name resume",
      CHAT_READY: "value", ACK: "id", CLOSED: "reason", ERROR: "id" in m ? "id reason retryMs" : "reason retryMs", PONG: "a b c rev",
      MESSAGE: "seq member name text", REACTION: "seq member name emoji",
    };
    if (typeof m.type !== "string" || !Object.prototype.hasOwnProperty.call(schema, m.type)) return;
    const keys = schema[m.type].split(" ");
    if (Object.keys(m).length === keys.length + 2 && keys.every(key => Object.prototype.hasOwnProperty.call(m, key))) return m;
  }

  function heartbeat() {
    beat = setInterval(() => {
      if (missed >= 2) return fail();
      missed++;
      ping = Math.floor(performance.now());
      send("PING", { a: ping });
    }, 15000);
  }

  function receive(data) {
    if (stopped) return;
    const m = decode(data);
    if (!m) return fail();
    if (m.type === "CLOSED" || (m.type === "PAIRED" && m.active === false))
      return resuming ? forget(true) : finish("disconnected", true);
    if (m.type === "PAIR_CHECK" && !resuming && !request && positive(m.request) && positive(m.until) &&
        positive(m.remainingMs) && m.remainingMs <= 60000 &&
        typeof m.comparison === "string" && /^\d{4}$/.test(m.comparison)) {
      request = m.request;
      clearTimeout(deadline);
      // Use the remainder of the TV offer, independent of the phone's wall clock.
      deadline = setTimeout(fail, m.remainingMs);
      digits($("comparison"), m.comparison);
      show("check");
      heartbeat();
    } else if (m.type === "PONG" && m.rev === 0) {
      if (m.a === ping) missed = 0;
    } else if (m.type === "PAIRED" && !member && m.active === true && positive(m.member)) {
      if (typeof m.name !== "string" || !m.name || [...m.name].length > 24 || encoder.encode(m.name).length > 64 ||
          /[\p{Cc}\p{Cs}\p{Cf}\p{Zl}\p{Zp}]/u.test(m.name)) return fail();
      if (resuming) heartbeat();
      else {
        if (!request || !$("approve").disabled || typeof m.resume !== "string" || !handle.test(m.resume)) return fail();
        try {
          sessionStorage.setItem(storageKey, route + "." + m.resume);
          resuming = true;
        } catch { /* Keep the live connection if this browser blocks tab storage. */ }
      }
      retryMs = 2000;
      member = m.member;
      clearTimeout(deadline);
      $("profile").textContent = m.name;
      $("comparison").textContent = "";
      ready(false);
      show("chat");
    } else if (member && m.type === "CHAT_READY" && typeof m.value === "boolean") {
      ready(m.value);
    } else if (member && ["MESSAGE", "REACTION"].includes(m.type) &&
        typeof m.name === "string" && positive(m.member) && positive(m.seq)) {
      if (!$("waiting").hidden) return;
      if (m.type === "REACTION" && !Number.isInteger(m.emoji)) return fail();
      // A reaction is Apple's artwork, as on the TV: the picker's own image, its word for a screen reader.
      const art = m.type === "REACTION" ? picker.children[m.emoji] : null;
      const content = m.type === "MESSAGE" ? m.text : art?.getAttribute("aria-label");
      if (typeof content !== "string") return fail();
      // Seat 1 takes the first profile colour of the design's list, seat 5 the fifth, seat 6 the first again.
      const row = piece("div", "m c" + ((m.member - 1) % 5)), lines = piece("div");
      const who = piece("span", "who", m.member === member ? "You" : m.name), said = piece("span", "said", art ? "" : content);
      if (art) said.append(Object.assign(document.createElement("img"), { src: art.firstElementChild.getAttribute("src"), alt: content, className: "emoji" }));
      who.dir = said.dir = "auto"; // A name can never reorder the text beside it.
      lines.append(who, said);
      const face = piece("span", "face", [...m.name][0]?.toUpperCase() ?? "");
      face.setAttribute("aria-hidden", "true"); // The letter only decorates the name beside it.
      row.append(face, lines);
      messages.append(row);
      if (messages.childElementCount > 30) messages.firstElementChild.remove();
      messages.scrollTop = messages.scrollHeight;
    } else if ((request || member) && positive(m.id) && (m.type === "ACK" || m.type === "ERROR")) {
      if (m.id === pending) {
        pending = 0;
        draft.readOnly = false;
        if (m.type === "ACK") { draft.value = ""; $("left").hidden = true; } // a script's change fires no input event
        ready($("waiting").hidden);
      }
      if (m.type === "ERROR") {
        if (!member) return fail();
        $("error").textContent = m.reason === "badText" ? "Remove links and private information." :
          m.reason === "tooLong" ? "Keep it to 50 characters and 160 bytes." : "Please wait before sending again.";
      }
    } else fail();
  }

  async function connect(fields) {
    clearTimeout(deadline);
    stopped = false;
    const current = abort = new AbortController();
    deadline = setTimeout(fail, 10000);
    try {
      const response = await fetch("/pair", { method: "POST", credentials: "omit", redirect: "error",
        cache: "no-store", signal: abort.signal, headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ v: 1, route, ...fields }) });
      const open = decode(new TextDecoder("utf-8", { fatal: true }).decode(await response.arrayBuffer()));
      if (current.signal.aborted) return;
      if (resuming && open?.type === "ERROR" && ["expired", "pairExpired"].includes(open.reason)) return forget(true);
      if (resuming && open?.reason === "throttled" && positive(open.retryMs))
        retryMs = Math.max(retryMs, Math.min(open.retryMs, 60000));
      if (stopped || !response.ok || open?.type !== "OPEN" || open.route !== route || !positive(open.until) ||
          typeof open.slot !== "string" || typeof open.proof !== "string" ||
          !handle.test(open.slot) || !handle.test(open.proof)) return fail();
      socket = new WebSocket("wss://" + location.host + "/phone", ["wt1", route, open.slot]);
      socket.onopen = () => {
        if (current.signal.aborted) return;
        if (stopped || socket.protocol !== "wt1") return fail();
        socket.onopen = null;
        clearTimeout(deadline);
        deadline = setTimeout(fail, 5000);
        send("ATTACH", { proof: open.proof });
      };
      socket.onmessage = event => { if (!current.signal.aborted) receive(event.data); };
      socket.onerror = socket.onclose = () => { if (!current.signal.aborted) fail(); };
    } catch { if (!current.signal.aborted) fail(); }
  }

  function resume() {
    let saved;
    try { saved = sessionStorage.getItem(storageKey); } catch { /* storage unavailable */ }
    if (!saved) return finish("idle");
    const parts = saved.split(".");
    if (parts.length !== 2 || !parts.every(p => handle.test(p))) return forget();
    route = parts[0];
    resuming = true;
    show("reconnecting");
    if (!document.hidden) connect({ type: "PHONE_RESUME", proof: parts[1] });
  }

  function start() {
    const parts = location.hash.slice(1).split(".");
    history.replaceState(null, "", "/");
    finish("idle");
    resuming = false;
    if (location.protocol !== "https:") return;
    if (parts.length === 1 && !parts[0]) return resume();
    if (parts[0] !== "1") return;
    if (parts.length === 4 && parts[1] === "p" && handle.test(parts[2]) && handle.test(parts[3])) {
      route = parts[2];
      connect({ type: "PAIR", challenge: parts[3] });
    } else finish("expired");
  }
  start();
})();
