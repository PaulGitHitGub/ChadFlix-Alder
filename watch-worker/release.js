import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createInterface } from "node:readline/promises";
import { setTimeout as sleep } from "node:timers/promises";
import { parseArgs } from "node:util";

const pin = "4.175.0", secret = "LOOKUP_SECRET";
const version = id => typeof id === "string" && /^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(id);
class Stop extends Error {}
function requireState(ok, reason = "Unexpected release state. Inspect the deployment before retrying.") {
  if (!ok) throw new Stop(reason);
}

export function options(action, args) {
  const flag = { type: "boolean" }, value = { type: "string" };
  requireState(["install", "rollback"].includes(action));
  const { values: o } = parseArgs({ args, options: {
    production: flag, check: flag, sha256: value, from: value, gate: value, wait: value, "legacy-empty": value,
    ...(action === "install" ? { stop: flag, enable: flag } : { to: value }),
  } });
  o.name = "chadflix-watch" + (o.production ? "" : "-staging");
  if (o.check) return o;
  requireState(((o.stop && !o.sha256) || /^[a-f0-9]{64}$/.test(o.sha256)) && (version(o.from) ||
    (action === "install" && o.from === "new" && !o.stop && !o.gate)), "Supply the reviewed --sha256 and --from version.");
  requireState(action !== "rollback" || version(o.to), "Specify the reviewed stopped --to version.");
  requireState((!o.gate || version(o.gate)) && !(o.stop && o.enable));
  if ("legacy-empty" in o) requireState(version(o["legacy-empty"]) && version(o.from) && !o.stop && !o.gate);
  o.wait = Number(o.wait ?? (o.stop ? 90 : 21720));
  requireState(Number.isInteger(o.wait) && o.wait >= 1 && o.wait <= 21720);
  return o;
}

export function wrangler(cwd, o, spawn = spawnSync) {
  const env = { ...process.env, CI: "true", NO_COLOR: "1", WRANGLER_WRITE_LOGS: "false",
    WRANGLER_SEND_METRICS: "false", WRANGLER_LOG_SANITIZE: "true" };
  for (const key of ["WRANGLER_OUTPUT_FILE_DIRECTORY", "WRANGLER_OUTPUT_FILE_PATH", "CLOUDFLARE_ENV",
    "CLOUDFLARE_API_BASE_URL", "CF_API_BASE_URL", "NODE_DEBUG", "DEBUG", "BASH_ENV", "SHELLOPTS", "BASH_XTRACEFD"]) delete env[key];
  const cli = ["npx", "--offline", "--yes", "--logs-max=0", "--loglevel=silent", "wrangler@" + pin];
  const run = (argv, missing = false) => {
    const r = spawn(argv[0], argv.slice(1), { cwd, env, encoding: "utf8", timeout: 120000,
      stdio: ["ignore", "pipe", "pipe"], killSignal: "SIGKILL" });
    if (missing && r.status === 1 && r.stderr?.includes('Worker "' + o.name + '"' +
        (o.production ? " (env: production)" : "") + " not found.")) return null;
    requireState(r.status === 0, "Wrangler failed. Check the cached version, access and deployment state.");
    return r.stdout;
  };
  requireState(run([...cli, "--version"]).trim() === pin);
  return (...args) => {
    // Wrangler's secret commands append the environment to an explicit --name.
    const cmd = [...cli, ...args, "--env=" + (o.production ? "production" : "")];
    if (args[0] === "secret" && args[1] === "put") {
      // Only the pipe carries the random value. Neither Node nor the command line receives it.
      run(["/bin/bash", "-c", 'set -eo pipefail; openssl rand -base64 32 | "$@"', "generate", ...cmd]);
      return;
    }
    const output = run(cmd, o.from === "new" && args[0] === "secret" && args[1] === "list");
    if (output === null) return null;
    if (args.includes("--json") || args[0] === "secret") return JSON.parse(output);
    if (args[0] === "deploy" || args[1] === "upload") {
      const id = output.match(/^(?:Current|Worker) Version ID:\s+([a-f0-9-]+)\s*$/m)?.[1];
      requireState(version(id));
      return id;
    }
  };
}

async function empty(name, id, gateOnly) {
  const response = await fetch("https://" + name + ".chadflix-watch.workers.dev/drained", {
    headers: { "If-Match": id }, redirect: "error", cache: "no-store", signal: AbortSignal.timeout(8000),
  });
  requireState(response.ok);
  const result = await response.json();
  requireState(typeof result.drained === "boolean");
  // Older versions combined disagreement and occupancy in drained=false.
  return result.drained || (gateOnly && result.closed === true);
}

export async function release(o, cli, probe = empty, wait = sleep, now = () => performance.now()) {
  const deployment = () => {
    const { id, versions } = cli("deployments", "status", "--json");
    requireState(versions.length === 1 && versions[0].percentage === 100 && version(versions[0].version_id));
    requireState(version(id));
    return { id, active: versions[0].version_id };
  };
  const current = () => deployment().active;
  const inspect = id => {
    const v = cli("versions", "view", id, "--json");
    const { script, bindings } = v.resources;
    const binding = name => bindings.find(b => b.name === name);
    const gate = binding("ALLOW_CREATES");
    requireState(id === v.id && script.etag && gate?.type === "plain_text" && ["true", "false"].includes(gate.text));
    for (const name of ["ROOM", "DIRECTORY"]) requireState(binding(name)?.type === "durable_object_namespace");
    return { id, etag: script.etag, off: gate.text === "false", lookup: binding(secret)?.type === "secret_text",
      aware: binding("RELEASE")?.type === "version_metadata" };
  };
  const secrets = () => {
    const list = cli("secret", "list", "--format", "json");
    if (list === null) return null;
    requireState(Array.isArray(list) && list.every(s => typeof s?.name === "string" && s.name.length));
    return list.some(s => s.name === secret);
  };
  const activate = id => {
    // Unlike rollback in CI, versions deploy never retries a changed-secret refusal with force.
    cli("versions", "deploy", id + "@100%", "--yes", "--durable-objects-code-update-mode", "immediate");
    requireState(current() === id);
  };
  async function drain(id) {
    const deadline = now() + o.wait * 1000;
    for (;;) {
      const ready = await probe(o.name, id, !!o.stop).catch(() => false);
      const left = deadline - now();
      if (ready === true && left >= 0) return;
      requireState(left > 0, o.stop ? "Stop selected but closure unconfirmed. Check propagation." :
        "Drain timed out. Check runtime gate propagation and outstanding rooms.");
      await wait(Math.min(30000, left));
    }
  }
  let live;
  if (o.from === "new") {
    requireState(secrets() === null, "First install requires a confirmed missing Worker.");
  } else {
    requireState(current() === o.from);
    live = inspect(o.from);
    const target = o.to && inspect(o.to);
    if (target) requireState(target.off && target.lookup, "Rollback requires a protected, stopped version.");
    if (!live.off) {
      requireState(live.lookup && !o["legacy-empty"] && (o.gate || o.stop),
        "Use --stop from the running source or supply the matching --gate version.");
      // A hand-opened build may not have a stopped twin. Upload without routing traffic first.
      const gate = inspect(o.gate || cli("versions", "upload", "--var", "ALLOW_CREATES:false",
        "--message", "Watch Together stop for " + live.id));
      requireState(gate.off && gate.lookup && live.etag === gate.etag,
        "The stop version must have the same script and a protected, closed admission gate.");
      requireState(current() === live.id);
      activate(gate.id);
      live = gate;
    }
    console.log("Selected stop version", live.id, "Check runtime propagation before relying on the gate.");
    if (o.stop) {
      if (!live.aware) return console.log("Legacy version cannot prove runtime closure. Verify independently.");
      await drain(live.id);
      requireState(current() === live.id);
      console.log("Creates off at the checked location for", live.id, "Other locations can lag by a minute or more.");
      return;
    }
    const closed = deployment();
    requireState(closed.active === live.id);
    if (live.aware) {
      requireState(!o["legacy-empty"]);
      await drain(live.id);
    } else {
      // Old versions cannot answer /drained. Require independent proof for this stopped deployment.
      requireState(o["legacy-empty"] === closed.id,
        "Legacy deployment. Confirm no remaining rooms or reservations before supplying --legacy-empty DEPLOYMENT_ID.");
    }
    const after = deployment();
    requireState(after.id === closed.id && after.active === live.id);
    if (target) {
      activate(target.id);
      console.log("Selected stopped rollback version", target.id);
      return;
    }
  }
  const message = "Watch Together " + o.sha256;
  const stopped = cli("deploy", "--var", "ALLOW_CREATES:false",
    "--durable-objects-code-update-mode", "immediate", "--message", message);
  requireState(current() === stopped);
  let base = inspect(stopped);
  requireState(base.off && base.aware);
  const present = secrets();
  requireState(present === base.lookup && (!live?.lookup || present));
  if (!present) {
    requireState(current() === base.id);
    cli("secret", "put", secret);
    base = inspect(current());
    requireState(base.off && base.lookup && base.aware && secrets());
  }
  console.log("Protected stop version", base.id);
  if (!o.enable) return;
  const active = inspect(cli("versions", "upload", "--var", "ALLOW_CREATES:true", "--message", message));
  requireState(!active.off && active.lookup && active.etag === base.etag && active.aware);
  await drain(base.id);
  requireState(current() === base.id);
  activate(active.id);
  console.log("Selected open version", active.id, "stop version", base.id);
}

async function main() {
  const o = options(process.argv[2], process.argv.slice(3));
  const archive = spawnSync("git", ["-C", "..", "archive", "HEAD", "watch-worker"], { maxBuffer: 16 * 1024 * 1024 });
  requireState(archive.status === 0);
  const hash = createHash("sha256").update(archive.stdout).digest("hex");
  console.log(o.name, "HEAD archive SHA-256", hash);
  if (o.check) return;
  requireState(o.stop && !o.sha256 || hash === o.sha256, "Wrong source archive.");
  if (o.production) {
    requireState(process.stdin.isTTY && process.stdout.isTTY, "Production requires a terminal.");
    const rl = createInterface({ input: process.stdin, output: process.stdout });
    const phrase = "production " + o.name + " " + (o.to ?? (o.stop ? "stop" : o.enable ? "enable" : "install"));
    try {
      requireState(await rl.question("Type " + phrase + " to continue: ",
        { signal: AbortSignal.timeout(60000) }) === phrase, "Confirmation refused.");
    } finally { rl.close(); }
  }
  const dir = mkdtempSync(join(tmpdir(), "watch-release-"));
  try {
    requireState(spawnSync("tar", ["-xf", "-", "-C", dir], { input: archive.stdout }).status === 0);
    const cwd = join(dir, "watch-worker");
    const config = JSON.parse(readFileSync(join(cwd, "wrangler.jsonc"), "utf8"));
    requireState((o.production ? config.env.production : config).name === o.name, "Unexpected configured Worker.");
    await release(o, wrangler(cwd, o));
  } finally { rmSync(dir, { recursive: true, force: true }); }
}

if (import.meta.main) main().catch(e => {
  console.error(e instanceof Stop ? e.message : "Release stopped. Check arguments and remote state before retrying.");
  process.exitCode = 1;
});
