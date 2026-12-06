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
  let pending = Buffer.alloc(0);
  for await (const chunk of input) {
    let start = 0;
    for (
      let end = chunk.indexOf(10);
      end >= 0;
      end = chunk.indexOf(10, start)
    ) {
      if (pending.length + end - start > REQUEST_BYTES)
        fail("Desktop request exceeded its size limit.");
      yield Buffer.concat([pending, chunk.subarray(start, end)]).toString(
        "utf8",
      );
      pending = Buffer.alloc(0);
      start = end + 1;
    }
    if (pending.length + chunk.length - start > REQUEST_BYTES)
      fail("Desktop request exceeded its size limit.");
    pending = Buffer.concat([pending, chunk.subarray(start)]);
  }
}

async function serveDesktop(app, input, output) {
  async function send(message) {
    const line = JSON.stringify({ version: 1, ...message }) + "\n";
    if (Buffer.byteLength(line) > RESPONSE_BYTES)
      fail("Desktop response exceeded its size limit.");
    if (!output.write(line)) await once(output, "drain");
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
      try {
        const result = await dispatch(app, request);
        await send({ id, result });
      } catch (error) {
        await send({
          id,
          error: error.code
            ? "Receiver operation failed. Check the application log."
            : error.message,
        });
      }
    }
  } finally {
    input.destroy();
    await app.close();
  }
}

module.exports = { serveDesktop };
