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
  assert.equal(json({}).headers.get("Wire-Level"), "4");
  const w = world(t);
  const open = await w.request("open", { method: "POST", body: JSON.stringify({ v: 1, type: "CREATE" }),
    headers: { "Content-Type": "application/json", "CF-Connecting-IP": "test" } });
  assert.equal((await open.json()).type, "OPEN");
  assert.equal(open.headers.get("Wire-Level"), "4");
});

test("START may carry the host's two languages, both or neither, and ATTACH the TV's level", () => {
  const start = { v: 1, type: "START", id: 3, g: 1, rev: 2, term: 1, seq: 4, exclude: [] };
  const input = (m, phase = "command") => parse(JSON.stringify(m), phase).type;
  assert.equal(input(start), "START");
  for (const subs of ["", "en", "pt-BR", "en:foreign", "pt-BR:foreign"]) assert.equal(input({ ...start, audio: "ja", subs }), "START");
  assert.equal(input({ ...start, audio: "ja" }), "ERROR");
  assert.equal(input({ ...start, subs: "en" }), "ERROR");
  for (const audio of ["", "English", "EN", "e", 7, null, "en-us", "en\n", "en:foreign"]) assert.equal(input({ ...start, audio, subs: "" }), "ERROR");
  for (const subs of ["Spanish", "EN", 0, null, " ", ":foreign", "en:forced", "en:foreign:foreign", "en:foreign "]) assert.equal(input({ ...start, audio: "en", subs }), "ERROR");
  assert.equal(input({ ...start, type: "CANCEL_START", audio: "en", subs: "" }), "ERROR");
  // Level 4: the host's languages now, mid-film, both always.
  const tracks = { v: 1, type: "TRACKS", id: 5, g: 1, term: 1 };
  for (const subs of ["", "it", "en:foreign"]) assert.equal(input({ ...tracks, audio: "it", subs }), "TRACKS");
  assert.equal(input(tracks), "ERROR");
  assert.equal(input({ ...tracks, audio: "it" }), "ERROR");
  assert.equal(input({ ...tracks, subs: "" }), "ERROR");
  assert.equal(input({ ...tracks, audio: "Italian", subs: "" }), "ERROR");
  assert.equal(input({ ...tracks, audio: "it", subs: "", rev: 2 }), "ERROR");
  const attach = { v: 1, type: "ATTACH", proof: "A".repeat(22) };
  for (const fields of [{}, { name: "Jo" }, { name: "Jo", movie: "tt1234567", duration: 5000, fpsMilli: 24000 }]) {
    assert.equal(input({ ...attach, ...fields }, "attach"), "ATTACH");
    assert.equal(input({ ...attach, ...fields, level: 3 }, "attach"), "ATTACH");
    for (const level of [0, "3", null, 2.5]) assert.equal(input({ ...attach, ...fields, level }, "attach"), "ERROR");
  }
});
