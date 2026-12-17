import test from "node:test";
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { pathToFileURL } from "node:url";

const html = readFileSync(new URL("../public/index.html", import.meta.url), "utf8");
const script = readFileSync(new URL("../public/phone.js", import.meta.url), "utf8");
const chrome = [process.env.CHROME_BIN, "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
  "/usr/bin/chromium", "/usr/bin/google-chrome"].find(path => path && existsSync(path));

// Run the real markup and script in an isolated browser, without a listener, DNS or packages.
// Stub the HTTPS origin, network, time and system share sheet. Use the browser for DOM,
// history replacement, button and keyboard handling, modal dialog and lifecycle events.
async function exercise(mount) {
  const $ = id => document.getElementById(id);
  const check = (ok, what) => { if (!ok) throw Error(what); };
  const nonce = () => btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(16))))
    .slice(0, 22).replaceAll("+", "-").replaceAll("/", "_");
  const route = nonce(), slot = nonce(), proof = nonce(), challenge = nonce();
  const sent = [], shares = [];
  let ws, timer, calls = 0;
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
    check(m.type === "PAIR" && m.challenge === challenge && m.route === route, "challenge");
    const open = { v: 1, type: "OPEN", route, slot, proof, until: Date.now() + 10000 };
    return { ok: true, arrayBuffer: async () => new TextEncoder().encode(JSON.stringify(open)) };
  };
  const start = async fragment => {
    history.replaceState(null, "", "#" + fragment);
    mount({ protocol: "https:", host: "test.invalid", hash: location.hash },
      { replaceState(a, b, path) { check(path === "/", "history path"); history.replaceState(a, b, location.pathname); } },
      post, Socket, { share: async data => shares.push(data) }, fn => { timer = fn; });
    check(!location.hash, "clear fragment");
    await new Promise(resolve => setTimeout(resolve, 0));
  };
  const scan = async () => {
    await start("1.p." + route + "." + challenge);
    check(ws, "upgrade missing, calls " + calls); ws.onopen();
    check(sent.at(-1).type === "ATTACH" && sent.at(-1).proof === proof, "proof");
    ws.receive("PAIR_CHECK", { request: 2, comparison: "0027", until: Date.now() + 5000, remainingMs: 5000 });
    check(!$("check").hidden && $("comparison").textContent === "0027" && $("chat").hidden, "comparison");
  };
  await start("1.i.0042");
  check(!$("invite").hidden && $("code").textContent === "0042" && !shares.length && !calls, "invite");
  $("share").click();
  check(shares.length === 1 && shares[0].text === "Room Code: 0042", "explicit share");
  dispatchEvent(new PageTransitionEvent("pagehide", { persisted: true }));
  check(!$("code").textContent, "clear invite");
  await start("");
  check(!calls && !$("disconnected").hidden, "reload");
  await start("1.p.invalid");
  check(!calls && !$("expired").hidden, "malformed");
  await scan();
  timer();
  check(ws.closed && !$("expired").hidden && !$("comparison").textContent, "timeout");
  await scan();
  $("cancel").click();
  check(ws.closed && sent.at(-1).action === "cancel", "cancel");
  await scan();
  $("approve").click();
  check(sent.at(-1).type === "CONFIRM" && sent.at(-1).request === 2 && $("chat").hidden, "approve");
  ws.receive("PAIRED", { active: true, member: 7 });
  check(!$("chat").hidden && $("send").disabled && !$("comparison").textContent, "waiting");
  ws.receive("CHAT_READY", { value: true });
  for (const [text, hint] of [[" ", "Enter"], ["www.example.invalid", "Remove"], ["界".repeat(161), "Keep"], ["😃".repeat(129), "Keep"]]) {
    $("draft").value = text;
    $("send").click();
    check($("error").textContent.startsWith(hint) && sent.at(-1).type === "CONFIRM", "draft validation");
  }
  $("draft").value = "Hello";
  $("draft").focus();
  $("draft").dispatchEvent(new KeyboardEvent("keydown", { key: "Enter" }));
  check(document.activeElement !== $("draft") && sent.at(-1).type === "CONFIRM", "done");
  $("send").click();
  check(sent.at(-1).text === "Hello", "send");
  ws.receive("ERROR", { id: sent.at(-1).id, reason: "throttled", retryMs: 1000 });
  check($("draft").value === "Hello" && $("error").textContent.startsWith("Please wait"), "keep draft");
  $("send").click();
  ws.receive("ACK", { id: sent.at(-1).id });
  check(!$("draft").value, "ack");
  ws.receive("MESSAGE", { name: "Jo", member: 2, seq: 5, text: "<b>literal</b>" });
  check(!$("messages").querySelector("b") && $("messages").textContent.includes("<b>literal</b>"), "literal");
  $("react").click();
  $("picker").children[3].click();
  check(sent.at(-1).emoji === 3 && !$("picker").open, "reaction");
  $("draft").value = "new draft";
  dispatchEvent(new PageTransitionEvent("pagehide", { persisted: true }));
  ws.receive("MESSAGE", { name: "Jo", member: 2, seq: 6, text: "late" });
  check(!$("draft").value && !$("messages").textContent && ws.closed && sent.at(-1).action === "revoke", "pagehide");
  check(!localStorage.length && !sessionStorage.length && !document.cookie, "storage");
}

test("offline browser invite, pairing, chat, expiry, history and Back cleanup", { skip: chrome ? false : "Set CHROME_BIN to a local Chromium executable" }, () => {
  const dir = mkdtempSync(join(tmpdir(), "watch-phone-"));
  try {
    const path = join(dir, "test.html");
    const harness = "<script>(" + exercise + ")(function(location, history, fetch, WebSocket, navigator, setTimeout) {" +
      script + "}).then(() => document.body.textContent = 'passed', e => document.body.textContent = e.message)</script>";
    writeFileSync(path, html.replace(/<script defer.*<\/script>/, "").replace("</body>", () => harness + "</body>"));
    const output = execFileSync(chrome, ["--headless", "--user-data-dir=" + dir, "--no-first-run",
      "--disable-background-networking", "--disable-component-update", "--disable-extensions", "--disable-sync",
      "--host-resolver-rules=MAP * ~NOTFOUND", "--dump-dom", "--virtual-time-budget=2000", pathToFileURL(path).href],
      { timeout: 20000, encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] });
    assert.ok(output.includes("<body>passed</body>"), output.match(/<body>([^<]{1,100})<\/body>/)?.[1] || "browser fixture failed");
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
