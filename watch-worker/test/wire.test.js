import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { parse } from "../src/wire.js";

test("accept the Android client's shared serialization fixtures", () => {
  const file = new URL("../../app/src/test/resources/room-wire.json", import.meta.url);
  for (const frame of JSON.parse(readFileSync(file, "utf8"))) {
    const phase = ["CREATE", "JOIN"].includes(frame.type) ? "post" : "command";
    assert.deepEqual(parse(JSON.stringify(frame), phase), frame);
  }
});
