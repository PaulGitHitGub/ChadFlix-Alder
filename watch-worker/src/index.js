import { bootstrap, digest, error, json, validRoute } from "./wire.js";
import { directory, stub } from "./directory.js";
import { recap } from "./recap.js";
export { Directory } from "./directory.js";
export { Room } from "./room.js";

// Parse locally to normalize compressed, mixed-case and embedded IPv4 forms.
function addressGroup(ip, bits = 64) {
  if (!ip.includes(":")) return ip;
  const normalized = new URL("https://[" + ip + "]/").hostname.slice(1, -1);
  const [start, end] = normalized.split("::");
  const left = start ? start.split(":") : [], right = end ? end.split(":") : [];
  const groups = [...left, ...Array(8 - left.length - right.length).fill("0"), ...right];
  return groups.slice(0, bits / 16).join(":") + "::/" + bits;
}

export default {
  async fetch(request, env, ctx) {
    try {
      const url = new URL(request.url), h = request.headers;
      // Older Safari needs the explicit wss origin. Never authorize arbitrary socket hosts.
      if (request.method === "GET" && (url.pathname === "/" || url.pathname === "/index.html") &&
          url.protocol === "https:" && env.ASSETS) {
        const asset = await env.ASSETS.fetch(request);
        const page = new Response(asset.body, asset);
        page.headers.set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; " +
          "connect-src 'self' wss://" + url.host + "; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
        return page;
      }
      const phone = url.pathname === "/pair" || url.pathname === "/phone";
      if (url.protocol !== "https:" || url.search || h.has("Cookie") ||
          (phone ? h.get("Origin") !== url.origin : h.has("Origin"))) return json(error("forbidden"));
      const address = h.get("CF-Connecting-IP") ?? "unknown";
      const ip = await digest(addressGroup(address));
      if (!(await env.EDGE.limit({ key: ip })).success) return json(error("throttled"));
      // Read-only drain proof for the exact stopped version. No roster, count or switch on HTTP.
      if (request.method === "GET" && url.pathname === "/drained" && env.ALLOW_CREATES === "false" &&
          env.RELEASE?.id && h.get("If-Match") === env.RELEASE.id) {
        return json(await directory(env, "drained", { version: env.RELEASE.id }));
      }
      const posted = request.method === "POST" && h.get("Content-Type")?.split(";")[0].trim().toLowerCase() === "application/json";
      // The Story So Far: the TV's subtitle text with its room's single-use proof (level 5).
      if (posted && url.pathname === "/recap") return await recap(request, env, ip, ctx);
      if (posted && (url.pathname === "/open" || url.pathname === "/pair")) {
        if (phone && !(await env.PAIR.limit({ key: ip })).success) return json(error("throttled", undefined, 60000));
        const m = await bootstrap(request, phone ? "pair" : "post");
        if (m.type === "ERROR") return json(m);
        // Edge and Directory may see different versions during rollout. Either can veto a reservation.
        if (m.type === "CREATE" && env.ALLOW_CREATES !== "true") return json(error("busy"));
        const found = m.type === "CREATE" ? await directory(env, "create", { ip }) :
          m.type === "JOIN" ? await directory(env, "join", { ip: await digest(addressGroup(address, 48)), hash: await digest(m.code) }) :
          await directory(env, "route", { route: m.route });
        if (!found.route) return json(found);
        const resume = m.type === "PHONE_RESUME" ? { resume: await digest(m.proof) } :
          phone ? { challenge: await digest(m.challenge) } :
          m.type === "RESUME" ? { member: m.member, resume: await digest(m.proof) } : {};
        return await stub(env.ROOM, found.route).fetch("https://internal/open", {
          method: "POST", body: JSON.stringify({ kind: m.type, ...found, ...resume }),
        });
      }
      if (request.method === "GET" && (url.pathname === "/socket" || url.pathname === "/phone") &&
          h.get("Upgrade")?.toLowerCase() === "websocket") {
        const protocols = h.get("Sec-WebSocket-Protocol")?.split(",").map(p => p.trim());
        if (protocols?.length !== 3 || protocols[0] !== "wt1" ||
            !validRoute(protocols[1]) || !validRoute(protocols[2])) return json(error("version"));
        const found = await directory(env, "route", { route: protocols[1] });
        if (!found.route) return json(found);
        return await stub(env.ROOM, found.route).fetch(request);
      }
      return json(error("invalid"));
    } catch { return json(error("unavailable")); }
  },
};
