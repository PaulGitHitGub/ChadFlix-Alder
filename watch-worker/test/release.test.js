import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import test from "node:test";
import { options, release, wrangler } from "../release.js";
import { world } from "../test-support/world.js";

const id = n => "00000000-0000-0000-0000-" + String(n).padStart(12, "0");
const args = ["--sha256", "a".repeat(64), "--from", id(1)];
const opts = (...extra) => options("install", [...args, ...extra]);

test("either closed runtime gate refuses CREATE during a rollout without consuming reservations", async t => {
  const w = world(t), h = await w.host();
  const dir = w.env.DIRECTORY.objects.get("v1");
  const probe = async () => (await w.request("drained", { headers: { "If-Match": id(2) } })).json();
  // Pin Directory to the old open snapshot while the edge has switched to stop.
  dir.instance.env = { ...w.env, RELEASE: { id: id(1) } };
  Object.assign(w.env, { ALLOW_CREATES: "false", RELEASE: { id: id(2) } });
  const before = dir.db.get("directory").requests;
  assert.equal((await w.create()).reason, "busy");
  assert.equal(dir.db.get("directory").requests, before);
  assert.deepEqual(await probe(), { closed: false, drained: false });
  const guest = await w.attach(await w.join(h.code), { name: "Guest" });
  await guest.lose();
  assert.equal((await w.resume(h, guest)).type, "OPEN");
  await h.ws.sendFrame("END", { id: 1, term: 1, g: 1 });
  assert.equal((await probe()).drained, false); // empty, but still mismatched
  dir.instance.env = { ...w.env };
  assert.equal((await probe()).drained, true);
  // A stale open edge must still go through the closed Directory.
  Object.assign(w.env, { ALLOW_CREATES: "true", RELEASE: { id: id(1) } });
  assert.equal((await w.create()).reason, "busy");
  assert.equal(dir.db.get("directory").attempts.length, 1);
  assert.equal(dir.db.get("directory").rooms.length, 0);
});

test("closing creates preserves a host-only lobby through hibernation and a clean disconnect", async t => {
  const w = world(t), h = await w.host();
  const code = h.code;
  Object.assign(w.env, { ALLOW_CREATES: "false", RELEASE: { id: id(2) } });
  w.env.DIRECTORY.objects.get("v1").restart();
  h.ws.object.restart(); // hibernation retains authenticated sockets, unlike a forced deployment reset
  assert.equal((await w.create()).reason, "busy");
  const guest = await w.attach(await w.join(code), { name: "Guest" });
  assert.equal(guest.last("HOST").member, 1);
  assert.equal(h.ws.last("PEOPLE").members.length, 2);
  await guest.lose();
  await h.ws.lose(); // normal close handlers persist the 30-second hold
  h.ws.object.restart();
  const back = await w.attach(await w.resume(h, h.ws));
  assert.equal(back.last("HOST").member, 1);
  assert.equal(back.last("STATE").mode, "lobby");
  await back.sendFrame("END", { id: 1, term: back.last("HOST").term, g: 1 });
  const response = await w.request("drained", { headers: { "If-Match": id(2) } });
  assert.deepEqual(await response.json(), { closed: true, drained: true });
});

test("empty proof checks both gates, the exact version, live rooms and reservations without writing", async t => {
  const w = world(t);
  const h = await w.host();
  const db = w.env.DIRECTORY.objects.get("v1").db;
  w.env.RELEASE = { id: id(1) };
  const probe = async (v = id(1)) => {
    const r = await w.request("drained", { headers: { "If-Match": v } });
    assert.equal(r.headers.get("cache-control"), "no-store");
    return r.json();
  };
  assert.equal((await probe()).type, "ERROR");
  w.env.ALLOW_CREATES = "false";
  assert.equal((await w.create("other")).reason, "busy");
  assert.equal((await w.join(h.code)).type, "OPEN");
  assert.equal((await probe(id(2))).type, "ERROR");
  const before = structuredClone(db);
  assert.deepEqual(await probe(), { closed: true, drained: false });
  assert.deepEqual(db, before);
  await h.ws.sendFrame("END", { id: 1, term: 1, g: 1 });
  assert.deepEqual(await probe(), { closed: true, drained: true });
  w.env.ALLOW_CREATES = "true";
  await w.create("other");
  w.env.ALLOW_CREATES = "false";
  assert.deepEqual(await probe(), { closed: true, drained: false });
  w.tick(10000);
  assert.deepEqual(await probe(), { closed: true, drained: true });
});

test("staging by default, production requires a terminal, explicit bounds and rollback destination", () => {
  assert.equal(opts().name, "chadflix-watch-staging");
  assert.equal(opts("--production").name, "chadflix-watch");
  for (const extra of [["--env", "production"], ["--stop", "--enable"], ["--wait", "0"], ["--wait", "21721"]])
    assert.throws(() => opts(...extra));
  assert.throws(() => options("rollback", args));
  for (const script of ["install", "rollback"]) {
    const run = a => spawnSync("./" + script + ".sh", a, { cwd: new URL("../", import.meta.url),
      encoding: "utf8", timeout: 8000 });
    const check = run(["--check"]);
    assert.equal(check.status, 0);
    const a = ["--sha256", check.stdout.trim().split(" ").at(-1), "--from", id(1), "--production"];
    if (script === "rollback") a.push("--to", id(2));
    assert.match(run(a).stderr, /requires a terminal/);
  }
});

test("secret list and generator pipe use exactly the configured name in both environments", () => {
  for (const prod of [false, true]) {
    const calls = [];
    const cli = wrangler(".", prod ? opts("--production") : opts(), (file, args, options) => {
      assert.equal(options.env.WRANGLER_WRITE_LOGS, "false");
      calls.push([file, ...args]);
      return { status: 0, stdout: args.includes("--version") ? "4.175.0" : "[]" };
    });
    cli("secret", "list", "--format", "json");
    cli("secret", "put", "LOOKUP_SECRET");
    const npx = ["npx", "--offline", "--yes", "--logs-max=0", "--loglevel=silent", "wrangler@4.175.0"];
    const env = prod ? "--env=production" : "--env=";
    assert.deepEqual(calls[1], [...npx, "secret", "list", "--format", "json", env]);
    assert.deepEqual(calls[2], ["/bin/bash", "-c", 'set -eo pipefail; openssl rand -base64 32 | "$@"',
      "generate", ...npx, "secret", "put", "LOOKUP_SECRET", env]);
  }
});

// Stub only Wrangler's metadata surface. A generated value never enters this fixture.
function operator({ first = false, split = false, gateCode = "old", legacy = false, missing = false } = {}) {
  const events = [];
  let active = first ? null : id(1), lookup = !(first || missing);
  function cli(cmd, action, param, ...rest) {
    if (cmd === "deployments") return { id: id(9), versions: [{ version_id: active, percentage: split ? 60 : 100 }] };
    if (cmd === "versions" && action === "view") {
      const bindings = [{ name: "ALLOW_CREATES", type: "plain_text", text: String([id(1), id(5)].includes(param)) },
        ...["ROOM", "DIRECTORY"].map(name => ({ name, type: "durable_object_namespace" }))];
      if (lookup) bindings.push({ name: "LOOKUP_SECRET", type: "secret_text" });
      if (!legacy || param !== id(2)) bindings.push({ name: "RELEASE", type: "version_metadata" });
      return { id: param, resources: { bindings, script: { etag: param === id(2) ? gateCode :
        param === id(1) ? "old" : "new" } } };
    }
    if (cmd === "secret" && action === "list") return !active ? null : lookup ? [{ name: "LOOKUP_SECRET" }] : [];
    if (cmd === "secret" && action === "put") {
      assert.ok(!lookup && param === "LOOKUP_SECRET");
      events.push("put");
      lookup = true;
    } else if (cmd === "deploy") {
      assert.equal(param, "ALLOW_CREATES:false");
      events.push("deploy closed");
      return active = id(4);
    } else if (cmd === "versions" && action === "upload") {
      if (rest[0] === "ALLOW_CREATES:false") {
        events.push("upload stop");
        return id(2);
      }
      assert.equal(rest[0], "ALLOW_CREATES:true");
      events.push("upload");
      return id(5);
    } else if (cmd === "versions" && action === "deploy") {
      assert.match(param, /@100%$/);
      assert.ok(!rest.includes("--force"));
      active = param.split("@")[0];
      events.push(active === id(5) ? "enable" : "restore " + active.slice(-1));
    } else assert.fail("unexpected operation");
  }
  return { cli, events };
}

test("only a confirmed absent worker bootstraps, generator used once and never on lookup errors", async () => {
  const o = options("install", ["--sha256", "a".repeat(64), "--from", "new", "--enable"]);
  const { cli, events } = operator({ first: true });
  await release(o, cli, async () => true);
  assert.deepEqual(events, ["deploy closed", "put", "upload", "enable"]);
  await assert.rejects(release(o, cli));
  await assert.rejects(release(o, () => { throw Error(); }));
  assert.equal(events.length, 4);
});

test("restore identical stopped code first, then drain before replacing, never rotate an existing secret", async () => {
  const { cli, events } = operator();
  let clock = 0;
  await release(opts("--gate", id(2)), cli, async (_, v) => {
    assert.equal(v, id(2));
    events.push("check");
    if (clock === 0) throw Error("transient network failure");
    return true;
  }, async ms => { clock += ms; }, () => clock);
  assert.deepEqual(events, ["restore 2", "check", "check", "deploy closed"]);
});

test("a partial rollout, unexpected gate, failed proof or elapsed deadline cannot switch code", async () => {
  for (const config of [{ split: true }, { gateCode: "wrong" }, { missing: true }]) {
    const { cli, events } = operator(config);
    await assert.rejects(release(opts("--gate", id(2)), cli, async () => true));
    assert.deepEqual(events, []);
  }
  for (const probe of [async () => false, async () => { throw Error(); }]) {
    const { cli, events } = operator();
    let clock = 0;
    await assert.rejects(release(opts("--gate", id(2), "--wait", "2"), cli, probe,
      async ms => { clock += ms; }, () => clock), /timed out/);
    assert.deepEqual(events, ["restore 2"]);
  }
});

test("a hand-opened build gets a verified stopped twin without a hash or unsafe routing", async () => {
  const stop = options("install", ["--from", id(1), "--stop"]);
  const trial = operator();
  await release(stop, trial.cli, async () => true);
  assert.deepEqual(trial.events, ["upload stop", "restore 2"]);
  const wrong = operator({ gateCode: "other" });
  await assert.rejects(release(stop, wrong.cli));
  assert.deepEqual(wrong.events, ["upload stop"]);
});

test("an empty legacy handoff binds to one stopped deployment, never overrides a live gate or proof", async () => {
  const old = operator({ legacy: true });
  const legacy = v => options("install", ["--sha256", "a".repeat(64), "--from", id(2), "--legacy-empty", id(v)]);
  await assert.rejects(release(opts("--legacy-empty", id(9)), old.cli));
  await release(opts("--gate", id(2), "--stop"), old.cli);
  await assert.rejects(release(legacy(8), old.cli));
  await release(legacy(9), old.cli, async () => assert.fail(), async () => assert.fail());
  assert.deepEqual(old.events, ["restore 2", "deploy closed"]);
  const aware = operator();
  await release(opts("--gate", id(2), "--stop"), aware.cli, async () => true);
  await assert.rejects(release(legacy(9), aware.cli));
});

test("operator stop leaves the same code off and rollback restores only an explicit closed target", async () => {
  const off = operator();
  await release(opts("--gate", id(2), "--stop"), off.cli, async () => true);
  assert.deepEqual(off.events, ["restore 2"]);
  const undo = operator();
  const rollback = target => options("rollback", [...args, "--gate", id(2), "--to", id(target)]);
  await assert.rejects(release(rollback(5), undo.cli, async () => true));
  await release(rollback(3), undo.cli, async () => true);
  assert.deepEqual(undo.events, ["restore 2", "restore 3"]);
});

test("stop reports local closure only after both gates agree, even with active rooms", async t => {
  let clock = 0;
  const printed = [];
  t.mock.method(console, "log", (...args) => printed.push(args.join(" ")));
  t.mock.method(globalThis, "fetch", async (_, options) => {
    assert.equal(options.headers["If-Match"], id(2));
    return Response.json({ drained: false, closed: clock >= 60000 });
  });
  const stop = opts("--gate", id(2), "--stop");
  const run = o => release(o, operator().cli, undefined, async ms => { clock += ms; }, () => clock);
  await assert.rejects(run({ ...stop, wait: 1 }), /unconfirmed/);
  await release(stop, operator({ legacy: true }).cli);
  assert.equal(printed.some(s => s.includes("Creates off")), false);
  clock = 0;
  await run(stop);
  assert.equal(clock, 60000);
  assert.match(printed.at(-1), /Creates off.*lag/);
});
