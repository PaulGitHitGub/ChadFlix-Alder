// Trial harness only. The caller supplies the aggregate reader and owns every socket.
// Never treat a missing counter as spare capacity.
function check({ worker, do: calls, periodic, storedBytes }) {
  if (!calls?.length) throw Error("metrics unavailable");
  const sum = calls.reduce((n, row) => n + row.sum.requests, 0);
  for (const [value, stop] of [[worker?.requests, 30000], [sum, 30000], [periodic?.duration, 3900],
    [periodic?.rowsRead, 1500000], [periodic?.rowsWritten, 30000], [storedBytes, 1500000000]]) {
    if (!Number.isFinite(value) || value < 0) throw Error("metrics unavailable");
    if (value >= stop) throw Error("quota");
  }
}

// Keep the sample deadline below the 30 s cadence. A stuck reader cannot stall heartbeats
// or defer shutdown. Traffic must observe the signal before opening or replacing a client.
export async function guardedTrial(read, traffic, closeClients) {
  const controller = new AbortController();
  const { signal } = controller;
  const failure = Promise.withResolvers();
  let interval, deadline, pending;
  function sample() {
    if (pending) return failure.reject(Error("metrics overlap"));
    deadline = setTimeout(() => failure.reject(Error("metrics timeout")), 28000);
    pending = Promise.resolve().then(() => read(signal)).then(check).catch(failure.reject).finally(() => {
      clearTimeout(deadline);
      pending = null;
    });
  }
  try {
    sample();
    await Promise.race([failure.promise, pending]);
    interval = setInterval(sample, 30000);
    await Promise.race([failure.promise, traffic(signal)]);
    clearInterval(interval);
    if (pending) await Promise.race([failure.promise, pending]);
  } finally {
    clearInterval(interval);
    clearTimeout(deadline);
    controller.abort();
    closeClients();
  }
}
