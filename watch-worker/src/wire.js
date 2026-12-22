const utf8 = new TextEncoder();
export const LIMIT = 2048;
export const LIFE = 6 * 3600000;
export const random = n => crypto.getRandomValues(new Uint8Array(n));
const base64 = bytes => btoa(String.fromCharCode(...bytes)).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
export const nonce = () => base64(random(16));
export const digest = async value => base64(new Uint8Array(await crypto.subtle.digest("SHA-256", utf8.encode(value))));
export async function keyedDigest(secret, value) {
  const key = await crypto.subtle.importKey("raw", utf8.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return base64(new Uint8Array(await crypto.subtle.sign("HMAC", key, utf8.encode(value))));
}
export const validRoute = v => typeof v === "string" && /^[\w-]{21}[AQgw]$/.test(v);
export const frame = (type, fields = {}) => ({ v: 1, type, ...fields });
export const error = (reason, id, retryMs = 1000) => frame("ERROR", { reason, id, retryMs: reason === "throttled" ? retryMs : 0 });
// What this service accepts, so a newer TV never sends an older one a frame it drops the seat
// for. Level 2 takes the presser's frame on PAUSE. Level 3 takes the TV's own level on ATTACH
// and the host's languages on START (subtitles: a language, that language with ":foreign"
// for the host's Foreign Only, or "" for off). Level 4 takes TRACKS: the host's languages now,
// mid-film, for a TV that joins the film later. Level 5 takes COPIES: the cuts a guest in the
// lobby can play, passed on to a level 5 host only; and RECAP: a late joiner's ask for The Story So
// Far (WELCOME says recap only to a level 5 seat when the service has a model key). A reply without the header is level 1.
export const LEVEL = 5;
export const json = data => Response.json(data, { headers: { "Cache-Control": "no-store", "Wire-Level": String(LEVEL) } });

const positive = n => Number.isSafeInteger(n) && n > 0 && n < Number.MAX_SAFE_INTEGER;
const name = s => typeof s === "string" && s.trim() === s && [...s].length <= 24 && utf8.encode(s).length <= 64 &&
  /[\p{L}\p{N}\p{S}]/u.test(s) && !/[\p{Cc}\p{Cs}\p{Cf}\p{Zl}\p{Zp}]/u.test(s) &&
  !/^(host|you|system|server|admin)$|:\/\/|www\./i.test(s.normalize("NFKC"));
const social = { CHAT: "id text", REACT: "id emoji" };
// One cut a guest's TV can play: [duration, fpsMilli, fit], fit 2 fits its line, 1 unknown, 0 too slow.
const cut = c => Array.isArray(c) && c.length === 3 && positive(c[0]) && c[0] <= LIFE &&
  positive(c[1]) && c[1] <= 1000000 && [0, 1, 2].includes(c[2]);
export const language = s => typeof s === "string" && /^[a-z]{2,3}(-[A-Z]{2})?$/.test(s);
const fields = {
  level: positive, audio: language, lang: language,
  subs: s => s === "" || (typeof s === "string" && language(s.replace(/:foreign$/, ""))),
  emoji: n => Number.isInteger(n) && n >= 0 && n < 6, text: s => typeof s === "string",
  route: validRoute, member: positive, proof: validRoute, g: positive, rev: positive, id: positive, term: positive,
  code: s => typeof s === "string" && /^[0-9]{4}$/.test(s),
  name, movie: s => typeof s === "string" && /^tt[0-9]{7,10}$/.test(s),
  duration: n => positive(n) && n <= LIFE, fpsMilli: n => positive(n) && n <= 1000000,
  value: b => typeof b === "boolean", media: Number.isSafeInteger,
  seq: positive, exclude: list => Array.isArray(list) && list.length <= 5 &&
    list.every(positive) && new Set(list).size === list.length,
  copies: list => Array.isArray(list) && list.length <= 5 && list.every(cut) &&
    new Set(list.map(([d, f]) => d + "/" + f)).size === list.length,
  rtt: n => Number.isSafeInteger(n) && n >= 0 && n <= 1500,
  phase: s => ["checking", "loading", "fileReady", "watching", "catching",
    "buffered", "buffering", "finished"].includes(s),
  a: n => Number.isSafeInteger(n) && n >= 0, action: (s, type) =>
    type === "PHONE" ? ["offer", "cancel", "revoke"].includes(s) : s === "new",
  challenge: validRoute, request: positive, allow: b => typeof b === "boolean",
};
const post = { CREATE: "", JOIN: "code", RESUME: "route member proof g rev" };
const pairing = { PHONE: "id action", CONFIRM: "id request allow" };
const tvCommands = {
  ...pairing,
  PING: "a rev", SNAPSHOT: "id g rev", INVITE: "id term action", REMOVE: "id term member",
  LEAVE: "id", END: "id term g",
  SET_TITLE: "id g rev term movie duration fpsMilli", READY: "id g rev value", STATUS: "id g rev phase rtt",
  PAUSE: "id g rev", PLAY: "id g rev", SEEK: "id g rev term media", SKIP: "id g rev term media",
  CONTINUE: "id g rev term",
  REACT: social.REACT,
  START: "id g rev term seq exclude", CANCEL_START: "id g rev term", TRACKS: "id g term audio subs",
  COPIES: "id g copies",
  RECAP: "id g lang",
};

// Count separators outside strings before JSON.parse can mask a repeated key,
// even one spelled with Unicode escapes. Numeric fields use plain decimal integers.
export function parse(text, phase) {
  if (typeof text !== "string" || text.length > LIMIT || utf8.encode(text).length > LIMIT) return error("invalid");
  const syntax = text.replace(/"(?:[^"\\]|\\.)*"/g, "");
  if (/\.|\d[eE]/.test(syntax)) return error("invalid");
  let m;
  try { m = JSON.parse(text); } catch { return error("invalid"); }
  if (!m || typeof m.type !== "string" || Object.keys(m).length !== syntax.split(":").length - 1) return error("invalid");
  if (m.v !== 1) return error("version");
  const commands = phase === "command" ? tvCommands : {};
  const schemas = phase === "pair" ? { PAIR: "route challenge", PHONE_RESUME: "route proof" } :
    phase === "phone" ? { ...pairing, PING: "a" } : phase === "post" ? post : phase === "attach" ?
    { ATTACH: "movie" in m ? "proof movie duration fpsMilli name" : "name" in m ? "proof name" : "proof" } : commands;
  const allowed = phase === "social" ? social : schemas;
  if (!Object.hasOwn(allowed, m.type)) return error("invalid");
  const keys = allowed[m.type] ? allowed[m.type].split(" ") : [];
  // The presser's own frame. Optional, so a TV from before this field still pauses.
  if (m.type === "PAUSE" && allowed === tvCommands && Object.hasOwn(m, "media")) keys.push("media");
  // What the TV itself takes, and the languages the host's film starts in. Optional the same way.
  if (m.type === "ATTACH" && Object.hasOwn(m, "level")) keys.push("level");
  if (m.type === "START" && Object.hasOwn(m, "audio")) keys.push("audio", "subs");
  if (Object.keys(m).length !== keys.length + 2) return error("invalid");
  for (const k of keys) {
    if (!Object.hasOwn(m, k) || !fields[k](m[k], m.type)) return error(k === "name" ? "badName" : "invalid");
  }
  return m;
}

// Only a paired phone can supply text. Reject obvious links and credentials, never
// interpret markup. The TV checks again and renders the original as literal text.
// Same explicit ASCII classes as RoomWire. Android's shorthand classes include other scripts.
const privateText = new RegExp(
  String.raw`://|www\.|(?:javascript|mailto|magnet):|(?:data|file):[^ ]|(?:[0-9]{1,3}\.){3}[0-9]{1,3}|` +
  String.raw`[a-z0-9-]\.(?:(?:com|org|net|edu|gov|io|co|uk|ca|de|app|dev|tv|me|gg|xyz|info|biz|site|link|ai|us|invalid)(?![a-z0-9_-])|[a-z]{2,}/)|` +
  String.raw`(?:^|[^a-z0-9_])(?:bearer +|api[_ -]?key *[:=]|(?:token|password|secret)(?:[:=][^ ]| *[:=] *[a-z0-9_-]{8,}))|` +
  String.raw`(?=[a-z0-9_-]*[0-9])(?=[a-z0-9_-]*[a-z])[a-z0-9_-]{32,}|</?[a-z][^>]*>`);
// Two lines on the TV: 50 characters and 160 bytes at most.
export const chatTooLong = raw => [...raw.trim()].length > 50 || utf8.encode(raw.trim()).length > 160;
export function chatText(raw) {
  const text = raw.trim();
  if (!text || chatTooLong(text) ||
      /[\p{Cc}\p{Cs}\p{Cf}\p{Zl}\p{Zp}]/u.test(text) ||
      privateText.test(text.normalize("NFKC").toLowerCase())) return null;
  return text;
}

// A missing or false Content-Length cannot lift the body limit.
export async function readText(request, max) {
  if (!request.body || Number(request.headers.get("Content-Length")) > max) return error("invalid");
  const reader = request.body.getReader();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let size = 0, text = "", expired = false;
  const timer = setTimeout(() => {
    expired = true;
    reader.cancel().catch(() => {});
  }, 10000);
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (expired) return error("timeout");
      if (done) return text + decoder.decode();
      size += value.byteLength;
      if (size > max) return error("invalid");
      text += decoder.decode(value, { stream: true });
    }
  } catch { return error("invalid"); }
  finally {
    clearTimeout(timer);
    reader.cancel().catch(() => {});
  }
}

export async function bootstrap(request, phase = "post") {
  const text = await readText(request, LIMIT);
  return typeof text === "string" ? parse(text, phase) : text;
}
