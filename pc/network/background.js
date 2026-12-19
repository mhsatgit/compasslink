const { Worker, parentPort, workerData } = require("node:worker_threads");

// A receiver has one reconciliation and one serialized administration job at
// most. Keep the worker lazy so local, test and ADB sessions pay no startup cost.
function backgroundJobs() {
  let worker;
  let sequence = 0;
  const pending = new Map();
  function start() {
    const thread = new Worker(__filename, { workerData: "receiver" });
    const failed = () => {
      if (worker !== thread) return;
      worker = null;
      for (const job of pending.values())
        job.reject(new Error("Receiver task interrupted"));
      pending.clear();
    };
    thread.once("error", failed);
    thread.once("exit", failed);
    thread.on("message", ({ id, value, failed }) => {
      const job = pending.get(id);
      if (!job) return;
      pending.delete(id);
      if (failed) job.reject(new Error("Receiver task failed"));
      else job.resolve(value);
    });
    return thread;
  }
  return {
    run(task, data) {
      return new Promise((resolve, reject) => {
        if (pending.size >= 2) throw new Error("Receiver busy");
        worker ??= start();
        const id = ++sequence;
        worker.postMessage({ id, task, data });
        pending.set(id, { resolve, reject });
      });
    },
    close() {
      return worker?.terminate();
    },
  };
}

if (parentPort && workerData === "receiver") {
  parentPort.on("message", async ({ id, task, data }) => {
    try {
      let value;
      switch (task) {
        case "interfaces":
          value = require("./interfaces").localInterfaces();
          break;
        case "register":
          value = await require("./pairing-code").registerCode(
            data.fingerprint,
            data.value,
          );
          break;
        case "qr":
          value = await require("qrcode").toBuffer(data.payload, data.options);
          break;
        default:
          throw new Error("Unknown task");
      }
      parentPort.postMessage({ id, value });
    } catch {
      parentPort.postMessage({ id, failed: true });
    }
  });
}
module.exports = { backgroundJobs };
