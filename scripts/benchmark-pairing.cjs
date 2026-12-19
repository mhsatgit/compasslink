// Local-only responsiveness probe. No listeners, credentials, real devices or native input.
const { performance } = require("node:perf_hooks");
const { setTimeout: wait } = require("node:timers/promises");
const { backgroundJobs } = require("../pc/network/background");
const {
  createCodeExchange,
  openExchange,
} = require("../pc/network/pairing-code");

async function measure(name, create) {
  const gaps = [];
  const durations = [];
  for (let i = 0; i < 5; i++) {
    let previous = performance.now();
    const timer = setInterval(() => {
      const now = performance.now();
      gaps.push(now - previous);
      previous = now;
    }, 5);
    try {
      await wait(45);
      const start = performance.now();
      await create();
      durations.push(performance.now() - start);
      await wait(45);
    } finally {
      clearInterval(timer);
    }
  }
  durations.sort((a, b) => a - b);
  gaps.sort((a, b) => a - b);
  console.log(
    name,
    "median creation ms",
    durations[2].toFixed(2),
    "timer ticks",
    gaps.length,
    "longest timer gap ms",
    gaps.at(-1).toFixed(2),
  );
}

async function run() {
  const fingerprint = "b".repeat(64),
    value = "c".repeat(64);
  const worker = backgroundJobs();
  const direct = () => createCodeExchange(fingerprint, value);
  const offload = async () =>
    openExchange(await worker.run("register", { fingerprint, value }));
  try {
    await direct();
    await offload();
    await measure("direct", direct);
    await measure("worker", offload);
  } finally {
    await worker.close();
  }
}
run().catch((error) => {
  console.error(error.message);
  process.exitCode = 1;
});
