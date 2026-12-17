import { bootstrap, digest, error, json, validRoute } from "./wire.js";
import { directory, stub } from "./directory.js";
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
  async fetch(request, env) {
    try {
      const url = new URL(request.url), h = request.headers;
      // Native TV endpoints only. A missing Origin grants no room permissions.
      if (url.protocol !== "https:" || url.search || h.has("Origin") || h.has("Cookie")) return json(error("forbidden"));
      const address = h.get("CF-Connecting-IP") ?? "unknown";
      const ip = await digest(addressGroup(address));
      if (!(await env.EDGE.limit({ key: ip })).success) return json(error("throttled"));
      // Read-only drain proof for the exact stopped version. No roster, count or switch on HTTP.
      if (request.method === "GET" && url.pathname === "/drained" && env.ALLOW_CREATES === "false" &&
          env.RELEASE?.id && h.get("If-Match") === env.RELEASE.id) {
        return json(await directory(env, "drained", { version: env.RELEASE.id }));
      }
      if (request.method === "POST" && url.pathname === "/open" &&
          h.get("Content-Type")?.split(";")[0].trim().toLowerCase() === "application/json") {
        const m = await bootstrap(request);
        if (m.type === "ERROR") return json(m);
        const found = m.type === "CREATE" ? await directory(env, "create", { ip }) :
          m.type === "JOIN" ? await directory(env, "join", { ip: await digest(addressGroup(address, 48)), hash: await digest(m.code) }) :
          await directory(env, "route", { route: m.route });
        if (!found.route) return json(found);
        const resume = m.type === "RESUME" ? { member: m.member, resume: await digest(m.proof) } : {};
        return await stub(env.ROOM, found.route).fetch("https://internal/open", {
          method: "POST", body: JSON.stringify({ kind: m.type, ...found, ...resume }),
        });
      }
      if (request.method === "GET" && url.pathname === "/socket" && h.get("Upgrade")?.toLowerCase() === "websocket") {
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
