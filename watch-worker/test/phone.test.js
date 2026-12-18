import test from "node:test";
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { gzipSync } from "node:zlib";

const html = readFileSync(new URL("../public/index.html", import.meta.url), "utf8");
const script = readFileSync(new URL("../public/phone.js", import.meta.url), "utf8");
const css = readFileSync(new URL("../public/phone.css", import.meta.url), "utf8");
const chrome = [process.env.CHROME_BIN, "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
  "/usr/bin/chromium", "/usr/bin/google-chrome"].find(path => path && existsSync(path));

// Run the real markup and script in an isolated browser, without a listener, DNS or packages.
// Stub the HTTPS origin, network and time. Use the browser for DOM,
// history replacement, button and keyboard handling, reaction row, the real stylesheet and lifecycle events.
async function exercise(mount) {
  const $ = id => document.getElementById(id);
  const check = (ok, what) => { if (!ok) throw Error(what); };
  const shown = id => getComputedStyle($(id)).display !== "none";
  const nonce = () => btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(16))))
    .slice(0, 22).replaceAll("+", "-").replaceAll("/", "_");
  const route = nonce(), slot = nonce(), proof = nonce(), challenge = nonce(), resume = nonce();
  const sent = [];
  let ws, timer, beat, calls = 0, resumes = 0, invalid = false, revoked = false;
  Object.defineProperty(document, "hidden", { value: false, writable: true });
  class Socket {
    constructor(url, protocols) {
      check(url === "wss://test.invalid/phone" && protocols.join() === ["wt1", route, slot].join(), "socket");
      ws = this;
      this.protocol = "wt1";
      this.readyState = 1;
    }
    receive(type, fields) { this.onmessage({ data: JSON.stringify({ v: 1, type, ...fields }) }); }
    send(text) { sent.push(JSON.parse(text)); }
    close() { this.closed = true; }
  }
  const post = async (url, options) => {
    calls++;
    check(!location.hash && url === "/pair" && options.credentials === "omit" && options.redirect === "error", "post");
    const m = JSON.parse(options.body);
    if (m.type === "PHONE_RESUME") {
      check(m.proof === resume && m.route === route && !m.challenge, "resume proof");
      resumes++;
    } else check(m.type === "PAIR" && m.challenge === challenge && m.route === route, "challenge");
    if (invalid) return { ok: true, arrayBuffer: async () => new Uint8Array([0xc0, 0x80]) };
    if (revoked) return { ok: true, arrayBuffer: async () => new TextEncoder().encode(JSON.stringify({
      v: 1, type: "ERROR", reason: "pairExpired", retryMs: 0,
    })) };
    const open = { v: 1, type: "OPEN", route, slot, proof, until: Date.now() + 10000 };
    return { ok: true, arrayBuffer: async () => new TextEncoder().encode(JSON.stringify(open)) };
  };
  const flush = () => new Promise(resolve => setTimeout(resolve, 0));
  const start = async fragment => {
    history.replaceState(null, "", "#" + fragment);
    dispatchEvent(new HashChangeEvent("hashchange"));
    check(!location.hash, "clear fragment");
    await flush();
  };
  const scan = async () => {
    await start("1.p." + route + "." + challenge);
    check(ws, "upgrade missing, calls " + calls); ws.onopen();
    check(sent.at(-1).type === "ATTACH" && sent.at(-1).proof === proof, "proof");
    ws.receive("PAIR_CHECK", { request: 2, comparison: "0027", until: Date.now() + 5000, remainingMs: 5000 });
    check(!$("check").hidden && $("comparison").textContent === "0027" && $("comparison").children.length === 4 &&
      shown("check") && $("chat").hidden, "comparison");
  };
  history.replaceState(null, "", "#1.i.0042");
  mount({ protocol: "https:", host: "test.invalid", get hash() { return location.hash; } },
    { replaceState(a, b, path) { check(path === "/", "history path"); history.replaceState(a, b, location.pathname); } },
    post, Socket, {}, fn => { timer = fn; }, fn => { beat = fn; });
  // The TV no longer shows an invite QR: an old invite link opens nothing.
  check(!$("expired").hidden && !$("invite") && !calls, "old invite link");
  dispatchEvent(new PageTransitionEvent("pagehide", { persisted: true }));
  await start("");
  check(!calls && !$("idle").hidden, "bare start");
  await start("1.p.invalid");
  check(!calls && !$("expired").hidden, "malformed");
  invalid = true;
  await start("1.p." + route + "." + challenge);
  check(!ws && !$("expired").hidden, "invalid UTF-8");
  invalid = false;
  await scan();
  ws.onmessage({ data: "{" });
  check(ws.closed && !$("expired").hidden, "malformed frame");
  await scan();
  timer();
  check(ws.closed && !$("expired").hidden && !$("comparison").textContent, "timeout");
  await scan();
  $("cancel").click();
  check(ws.closed && sent.at(-1).action === "cancel", "cancel");
  for (const name of [undefined, "x".repeat(25), "界".repeat(22), "Jo\u202e", { id: 1 }]) {
    await scan();
    $("approve").click();
    ws.receive("PAIRED", { active: true, member: 7, name, resume });
    check(ws.closed && !sessionStorage.length && $("chat").hidden, "reject invalid display name");
  }
  const name = "界".repeat(20) + "😃";
  await scan();
  $("approve").click();
  check(sent.at(-1).type === "CONFIRM" && sent.at(-1).request === 2 && $("chat").hidden, "approve");
  ws.receive("PAIRED", { active: true, member: 7, name, resume });
  check(!$("chat").hidden && shown("chat") && !shown("picker") && !shown("messages") && $("send").disabled && !$("comparison").textContent, "waiting");
  const look = id => getComputedStyle($(id)).color;
  check($("profile").textContent === name && look("react") !== look("disconnect") && look("react") === look("send"), "profile name, disabled look");
  ws.receive("PONG", { a: 100, b: 200, c: 300, rev: 0 });
  ws.receive("MESSAGE", { name: "Jo", member: 2, seq: 4, text: "late" });
  check(!ws.closed && !$("messages").textContent, "late events");
  ws.receive("CHAT_READY", { value: true });
  check(!$("react").disabled && look("react") === look("disconnect") && look("send") !== look("react"), "enabled look");
  // The live region must be rendered before the first line arrives, or a screen reader skips that line.
  check(shown("messages") && !$("messages").textContent, "live region ready");
  for (const [text, hint] of [[" ", "Enter"], ["www.example.invalid", "Remove"], ["界".repeat(51), "Keep"], ["😃".repeat(41), "Keep"]]) {
    $("draft").value = text;
    $("send").click();
    check($("error").textContent.startsWith(hint) && sent.at(-1).type === "CONFIRM", "draft validation");
  }
  // 50 characters at most; from 30 on, how many are left.
  check($("draft").maxLength === 50, "maxlength");
  for (const [n, left] of [[29, null], [30, "20 left"], [47, "3 left"]]) {
    $("draft").value = "a".repeat(n);
    $("draft").dispatchEvent(new Event("input"));
    check(left === null ? $("left").hidden : !$("left").hidden && $("left").textContent === left, "left " + n);
  }
  $("draft").value = "Hello";
  $("draft").dispatchEvent(new Event("input"));
  check($("left").hidden, "left hidden again");
  $("draft").focus();
  $("draft").dispatchEvent(new KeyboardEvent("keydown", { key: "Enter" }));
  check(document.activeElement !== $("draft") && sent.at(-1).type === "CONFIRM", "done");
  $("send").click();
  check(sent.at(-1).text === "Hello", "send");
  ws.receive("ERROR", { id: sent.at(-1).id, reason: "throttled", retryMs: 1000 });
  check($("draft").value === "Hello" && $("error").textContent.startsWith("Please wait"), "keep draft");
  $("send").click();
  ws.receive("ERROR", { id: sent.at(-1).id, reason: "tooLong", retryMs: 0 });
  check($("draft").value === "Hello" && $("error").textContent === "Keep it to 50 characters and 160 bytes.", "too long, said as such");
  $("draft").value = "a".repeat(40);
  $("draft").dispatchEvent(new Event("input"));
  check(!$("left").hidden, "left before sending");
  $("send").click();
  ws.receive("ACK", { id: sent.at(-1).id });
  check(!$("draft").value && $("left").hidden, "ack clears the field and its count");
  $("draft").value = "😃".repeat(20);
  $("draft").dispatchEvent(new Event("input"));
  check($("left").textContent === "10 left", "counted as maxlength counts");
  $("draft").value = "";
  $("draft").dispatchEvent(new Event("input"));
  ws.receive("MESSAGE", { name: "Jo", member: 2, seq: 5, text: "<b>literal</b>" });
  check(!$("messages").querySelector("b") && $("messages").textContent.includes("<b>literal</b>"), "literal");
  ws.receive("MESSAGE", { name: "pat", member: 7, seq: 5, text: "mine" });
  const row = $("messages").lastElementChild;
  check(row.querySelector(".who").textContent === "You" && row.querySelector(".said").textContent === "mine" &&
    row.querySelector(".face").textContent === "P" && row.querySelector(".face").getAttribute("aria-hidden") === "true" &&
    row.className === "m c1" &&
    row.querySelector(".said").dir === "auto" && shown("messages"), "row");
  // Seats take the profile colours in the design's order (D2692B, 2E9A62, 3D76D6, 8B5FD1, CE4C76): 1 to 5 one each, 6 starts again.
  const faces = [1, 2, 3, 4, 5, 6].map(member => {
    ws.receive("MESSAGE", { name: "Al", member, seq: 5, text: "x" });
    return getComputedStyle($("messages").lastElementChild.querySelector(".face")).backgroundColor;
  });
  check(faces.join() === ["rgb(210, 105, 43)", "rgb(46, 154, 98)", "rgb(61, 118, 214)", "rgb(139, 95, 209)",
    "rgb(206, 76, 118)", "rgb(210, 105, 43)"].join(), "seat colours");
  const expanded = () => $("react").getAttribute("aria-expanded");
  check(expanded() === "false" && $("react").getAttribute("aria-controls") === "picker", "react collapsed");
  $("react").click();
  check(shown("picker") && $("picker").children.length === 6 && expanded() === "true", "picker");
  $("react").click();
  check(!shown("picker") && expanded() === "false", "picker toggle");
  $("react").click();
  $("picker").children[3].click();
  check(sent.at(-1).emoji === 3 && $("picker").hidden && expanded() === "false", "reaction");
  // Apple's artwork, as on the TV: an image in each picker button and on a reaction row, never the emoji text.
  check([...$("picker").querySelectorAll("img")].map(i => i.getAttribute("src")).join() ===
    ["like", "love", "laugh", "surprised", "sad", "applause"].map(n => "emoji/" + n + ".png").join(), "picker art");
  ws.receive("REACTION", { name: "Jo", member: 2, seq: 7, emoji: 1 });
  const art = $("messages").lastElementChild.querySelector(".said img");
  check(art && art.getAttribute("src") === "emoji/love.png" && art.alt === "Love" && !$("messages").lastElementChild.querySelector(".said").textContent.includes("❤"), "reaction art");
  $("draft").value = "new draft";
  document.hidden = true;
  document.dispatchEvent(new Event("visibilitychange"));
  ws.receive("MESSAGE", { name: "Jo", member: 2, seq: 6, text: "late" });
  check(!$("draft").value && !$("messages").textContent && ws.closed && sent.at(-1).action !== "revoke" && !$("profile").textContent, "lock");
  check(sessionStorage.length === 1 && sessionStorage.getItem("watch.phone") === route + "." + resume &&
    !localStorage.length && !history.state && !location.hash, "tab only");
  const recover = async expected => {
    await flush();
    check(resumes === expected && !ws.closed, "resume attempt " + expected);
    ws.onopen();
    ws.receive("PAIRED", { active: true, member: 7, name });
    ws.receive("CHAT_READY", { value: true });
    check(!$("chat").hidden && !$("send").disabled && !$("messages").textContent && $("profile").textContent === name, "silent resume");
  };
  document.hidden = false;
  document.dispatchEvent(new Event("visibilitychange"));
  await recover(1);
  dispatchEvent(new PageTransitionEvent("pagehide", { persisted: true }));
  dispatchEvent(new PageTransitionEvent("pageshow", { persisted: true }));
  await recover(2);
  beat(); // lost reply
  beat();
  check(!ws.closed && sent.at(-1).type === "PING", "second chance after one missed heartbeat");
  ws.receive("PONG", { a: sent.at(-1).a, b: 200, c: 300, rev: 0 });
  beat();
  check(!ws.closed && resumes === 2, "matching reply clears consecutive misses");
  beat(); beat();
  check(ws.closed && !$("reconnecting").hidden, "missed heartbeats");
  timer();
  await recover(3);
  ws.receive("CLOSED", { reason: "ended" });
  check(ws.closed && !$("disconnected").hidden && !$("tvStopped").hidden && !sessionStorage.length, "room ended");
  await scan();
  $("approve").click();
  ws.receive("PAIRED", { active: true, member: 7, name, resume });
  $("disconnect").click();
  check(ws.closed && sent.at(-1).action === "revoke" && !sessionStorage.length, "disconnect");
  check(!$("disconnected").hidden && $("tvStopped").hidden, "own disconnect is not blamed on the TV");
  // Without tab storage the phone cannot resume, so a lost connection ends the pairing, again not blamed on the TV.
  const setItem = Storage.prototype.setItem;
  Storage.prototype.setItem = () => { throw Error("blocked"); };
  await scan();
  $("approve").click();
  ws.receive("PAIRED", { active: true, member: 7, name, resume });
  check(!$("chat").hidden && !sessionStorage.length, "storage blocked");
  ws.onclose();
  check(!$("disconnected").hidden && $("tvStopped").hidden, "connection lost");
  Storage.prototype.setItem = setItem;
  await scan();
  $("approve").click();
  ws.receive("PAIRED", { active: true, member: 7, name, resume });
  revoked = true;
  await start("");
  check(!$("disconnected").hidden && !$("tvStopped").hidden && resumes === 4, "revoked during sleep");
  check(!localStorage.length && !sessionStorage.length && !document.cookie, "storage");
}

test("offline browser pairing, chat, expiry, history and Back cleanup", { skip: chrome ? false : "Set CHROME_BIN to a local Chromium executable" }, () => {
  const dir = mkdtempSync(join(tmpdir(), "watch-phone-"));
  try {
    const path = join(dir, "test.html");
    const harness = "<script>(" + exercise + ")(function(location, history, fetch, WebSocket, navigator, setTimeout, setInterval) {" +
      script + "}).then(() => document.body.textContent = 'passed', e => document.body.textContent = e.message)</script>";
    writeFileSync(path, html.replace(/<script defer.*<\/script>/, "").replace(/<link rel="stylesheet".*>/, () => "<style>" + css + "</style>")
      .replace("</body>", () => harness + "</body>"));
    const output = execFileSync(chrome, ["--headless", "--user-data-dir=" + dir, "--no-first-run",
      "--disable-background-networking", "--disable-component-update", "--disable-extensions", "--disable-sync",
      "--host-resolver-rules=MAP * ~NOTFOUND", "--dump-dom", "--virtual-time-budget=2000", pathToFileURL(path).href],
      { timeout: 20000, encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] });
    assert.ok(output.includes("<body>passed</body>"), output.match(/<body>([^<]{1,100})<\/body>/)?.[1] || "browser fixture failed");
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test("phone assets stay within the page budget and the security header", () => {
  const assets = [["index.html", html], ["phone.css", css], ["phone.js", script]];
  const total = assets.reduce((sum, [, text]) => sum + gzipSync(text, { level: 9 }).length, 0);
  assert.ok(total < 50 * 1024, "compressed page is " + total + " bytes");
  // The header allows no inline styles or scripts, fonts, images or other hosts.
  assert.ok(html.includes('<link rel="stylesheet" href="/phone.css">'));
  assert.ok(!/\sstyle=|<style|<script(?![^>]*\ssrc=)|\bon[a-z]+=/i.test(html), "inline code in the page");
  assert.ok(!/url\(|@import|@font-face/.test(css), "the stylesheet loads something");
  for (const [name, text] of assets) assert.ok(!/https?:\/\//.test(text), name + " names another host");
});
