const { once } = require("node:events");

const REQUEST_BYTES = 8192;
const RESPONSE_BYTES = 512 * 1024;

function fail(message) {
  throw new Error(message);
}

async function dispatch(app, request) {
  const args = request.args;
  switch (request.method) {
    case "snapshot":
      return { devices: app.devices.snapshot(), telemetry: app.snapshot() };
    case "pair":
    case "cancel":
    case "configure":
    case "refresh":
    case "rename":
    case "revoke": {
      const result = await app.devices.command({
        ...args,
        action: request.method,
      });
      return (
        result ??
        fail(
          "The receiver cannot perform this action. Check its status and try again.",
        )
      );
    }
    case "capture": {
      const result = app.submitCapture(args);
      if (result !== "accepted")
        fail(
          result === "invalid"
            ? "Unsupported binding or invalid code."
            : "The phone’s capture request is unavailable. Open capture on Android and check the code.",
        );
      return {};
    }
    case "release":
      app.releaseInputs();
      return {};
    default:
      return fail("Unknown desktop request.");
  }
}

async function* frames(input) {
  const empty = Buffer.alloc(0);
  let pending = empty;
  for await (const chunk of input) {
    let start = 0;
    for (
      let end = chunk.indexOf(10);
      end >= 0;
      end = chunk.indexOf(10, start)
    ) {
      if (pending.length + end - start > REQUEST_BYTES)
        fail("Desktop request exceeded its size limit.");
      yield pending.length
        ? Buffer.concat([pending, chunk.subarray(start, end)]).toString("utf8")
        : chunk.toString("utf8", start, end);
      pending = empty;
      start = end + 1;
    }
    if (pending.length + chunk.length - start > REQUEST_BYTES)
      fail("Desktop request exceeded its size limit.");
    if (start < chunk.length)
      pending = pending.length
        ? Buffer.concat([pending, chunk.subarray(start)])
        : chunk.subarray(start);
  }
}

async function serveDesktop(app, input, output) {
  let draining, latest, scheduled;
  let stopping = false;
  const pending = new Set();

  async function send(message) {
    while (draining) await draining;
    if (stopping) return;
    const line = JSON.stringify({ version: 1, ...message }) + "\n";
    if (Buffer.byteLength(line) > RESPONSE_BYTES)
      fail("Desktop response exceeded its size limit.");
    if (!output.write(line)) {
      draining = once(output, "drain").finally(() => {
        draining = null;
      });
      await draining;
    }
  }

  // A busy pipe or a burst of frames retains just one replaceable pose.
  function offerPose(pose) {
    latest = pose;
    if (scheduled) return;
    scheduled = setImmediate(async () => {
      try {
        while (draining) await draining;
        if (latest && !stopping) {
          const pose = latest;
          latest = null;
          await send({ event: "pose", ...pose });
        }
      } catch (error) {
        input.destroy(error);
      } finally {
        scheduled = null;
        if (latest && !stopping) offerPose(latest);
      }
    });
  }

  async function respond(request) {
    const { id } = request;
    try {
      if (request.method === "poses") {
        if (typeof request.args.enabled !== "boolean")
          fail("Invalid pose subscription.");
        latest = null;
        app.setPoseListener(request.args.enabled ? offerPose : null);
        await send({ id, result: {} });
      } else await send({ id, result: await dispatch(app, request) });
    } catch (error) {
      await send({
        id,
        error: error.code
          ? "Receiver operation failed. Check the application log."
          : error.message,
      });
    }
  }

  try {
    try {
      const { sensorPort } = await app.start();
      await send({ event: "ready", sensorPort });
    } catch (error) {
      await send({
        event: "failure",
        error:
          error.code === "EADDRINUSE"
            ? `Port ${error.port} is in use. Close the other receiver and choose Restart receiver.`
            : "Receiver initialization failed. See the CompassLink log.",
      });
      throw error;
    }

    for await (const line of frames(input)) {
      const request = JSON.parse(line);
      if (
        request?.version !== 1 ||
        !Number.isSafeInteger(request.id) ||
        request.id < 1 ||
        typeof request.method !== "string" ||
        !request.args ||
        typeof request.args !== "object" ||
        Array.isArray(request.args)
      ) {
        fail("Invalid desktop request envelope.");
      }
      const { id } = request;
      if (request.method === "shutdown") break;
      // The receiver serializes mutations. Keep command IDs independent so a
      // slow pairing job never holds up a release or shutdown.
      if (pending.size >= 8 && request.method !== "release") {
        await send({ id, error: "Receiver busy. Try again." });
      } else if (request.method === "release") {
        await respond(request);
      } else {
        const job = respond(request)
          .catch((error) => input.destroy(error))
          .finally(() => pending.delete(job));
        pending.add(job);
      }
    }
  } finally {
    stopping = true;
    clearImmediate(scheduled);
    app.setPoseListener?.(null);
    input.destroy();
    await app.close();
  }
}

module.exports = { serveDesktop };
