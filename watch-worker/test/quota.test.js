import assert from "node:assert/strict";
import test from "node:test";
import { setImmediate as flush } from "node:timers/promises";
import { guardedTrial } from "../fixtures/quota.js";

const snapshot = () => ({ worker: { requests: 131 }, do: [{ sum: { requests: 2681 } }],
  periodic: { duration: 1.93, rowsRead: 338, rowsWritten: 287 }, storedBytes: 1024 });

test("a slow metrics response spans a heartbeat without delaying it or overlapping samples", async t => {
  t.mock.timers.enable({ apis: ["setTimeout", "setInterval"] });
  const slow = Promise.withResolvers(), done = Promise.withResolvers();
  let calls = 0, beats = 0, closes = 0;
  const trial = guardedTrial(() => ++calls === 2 ? slow.promise : snapshot(), () => {
    const beat = setInterval(() => beats++, 15000);
    return done.promise.finally(() => clearInterval(beat));
  }, () => closes++);
  await flush();
  t.mock.timers.tick(30000);
  await flush();
  t.mock.timers.tick(17000); // the original 10 s timeout would have stopped this run
  assert.deepEqual([calls, beats, closes], [2, 3, 0]);
  slow.resolve(snapshot());
  await flush();
  t.mock.timers.tick(13000);
  await flush();
  done.resolve();
  await trial;
  t.mock.timers.tick(60000);
  assert.deepEqual([calls, beats, closes], [3, 4, 1]);
});

test("stuck reader stops even blocked traffic at 28 seconds and ignores late results", async t => {
  t.mock.timers.enable({ apis: ["setTimeout", "setInterval"] });
  const late = Promise.withResolvers();
  let calls = 0, closes = 0, signal;
  const trial = guardedTrial(() => ++calls === 1 ? snapshot() : late.promise,
    async s => { signal = s; await new Promise(resolve => s.onabort = resolve); }, () => closes++);
  await flush();
  t.mock.timers.tick(30000);
  await flush();
  t.mock.timers.tick(27999);
  assert.equal(signal.aborted, false);
  t.mock.timers.tick(1);
  await assert.rejects(trial, /metrics timeout/);
  assert.equal(signal.aborted, true);
  late.resolve(snapshot());
  await flush();
  t.mock.timers.tick(60000);
  assert.deepEqual([calls, closes], [2, 1]);
});

test("missing data, reader failures and the inclusive 30% boundary fail closed", async () => {
  for (const read of [() => ({ ...snapshot(), periodic: {} }), () => { throw Error("offline"); },
    () => ({ ...snapshot(), do: [{ sum: { requests: 29999 } }, { sum: { requests: 1 } }] })]) {
    let started = false, closed = false;
    await assert.rejects(guardedTrial(read, () => started = true, () => closed = true), /unavailable|offline|quota/);
    assert.ok(closed && !started);
  }
});

test("a pending last sample can still reject an otherwise successful trial", async t => {
  t.mock.timers.enable({ apis: ["setTimeout", "setInterval"] });
  const last = Promise.withResolvers(), done = Promise.withResolvers();
  let calls = 0, closed = false;
  const trial = guardedTrial(() => ++calls === 1 ? snapshot() : last.promise,
    () => done.promise, () => closed = true);
  await flush();
  t.mock.timers.tick(30000);
  done.resolve();
  await flush();
  last.resolve({ ...snapshot(), periodic: { ...snapshot().periodic, rowsWritten: 30000 } });
  await assert.rejects(trial, /quota/);
  assert.ok(closed);
});
