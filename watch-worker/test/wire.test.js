import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { json, parse } from "../src/wire.js";
import { world } from "../test-support/world.js";

test("accept the Android client's shared serialization fixtures", () => {
  const file = new URL("../../app/src/test/resources/room-wire.json", import.meta.url);
  for (const frame of JSON.parse(readFileSync(file, "utf8"))) {
    const phase = ["CREATE", "JOIN"].includes(frame.type) ? "post" : "command";
    assert.deepEqual(parse(JSON.stringify(frame), phase), frame);
  }
});

test("PAUSE may carry the presser's frame, and only a TV's PAUSE may", () => {
  const pause = { v: 1, type: "PAUSE", id: 3, g: 1, rev: 2 };
  const input = (fields, phase = "command") => parse(JSON.stringify({ ...pause, ...fields }), phase).type;
  assert.equal(input({}), "PAUSE");
  assert.equal(input({ media: 7000 }), "PAUSE");
  for (const media of ["7000", null, 2 ** 53]) assert.equal(input({ media }), "ERROR");
  assert.equal(input({ media: 7000, extra: 1 }), "ERROR");
  assert.equal(input({ media: 7000 }, "phone"), "ERROR");
  assert.equal(parse(JSON.stringify({ ...pause, type: "PLAY", media: 7000 }), "command").type, "ERROR");
});

test("every reply to a TV's POST says which fields this service takes", async t => {
  assert.equal(json({}).headers.get("Wire-Level"), "2");
  const w = world(t);
  const open = await w.request("open", { method: "POST", body: JSON.stringify({ v: 1, type: "CREATE" }),
    headers: { "Content-Type": "application/json", "CF-Connecting-IP": "test" } });
  assert.equal((await open.json()).type, "OPEN");
  assert.equal(open.headers.get("Wire-Level"), "2");
});
