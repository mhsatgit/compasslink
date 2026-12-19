const net = require("node:net");
const { readFileSync } = require("node:fs");
const path = require("node:path");
const { createController } = require("./controller");
const { WindowsInput } = require("./windows-input");
const { WindowsGamepad } = require("./gamepad/windows-gamepad");
const { normalizeQuaternion, parseMotion } = require("./motion-diagnostics");
const { createInputCapture } = require("./input-capture");
const { createNetworkReceiver } = require("./network/receiver");
const HOST = "127.0.0.1";
const MAX_FRAME = 32768;
const STANDARD_FRAME = 4096;
const FRAME_BURST = 512;
const MAX_SENSOR_CONNECTIONS = 32;
function parsePacket(line) {
  return parseSensorSample(JSON.parse(line));
}

function parseSensorSample(packet, network = false) {
  const motion = packet?.motion == null ? null : parseMotion(packet.motion);
  const q = motion && packet.q === null ? null : normalizeQuaternion(packet?.q);
  return {
    q,
    ...(motion ? { motion } : {}),
    sensor:
      typeof packet.sensor === "string"
        ? packet.sensor.slice(0, 128)
        : "unknown",
    t: Number.isFinite(packet.t) ? packet.t : null,
    timestampNs:
      typeof packet.timestampNs === "string"
        ? packet.timestampNs.slice(0, 32)
        : null,
    accuracy: Number.isInteger(packet.accuracy) ? packet.accuracy : null,
    connectionMode: network
      ? "network"
      : ["usb", "wireless"].includes(packet.connectionMode)
        ? packet.connectionMode
        : "unknown",
  };
}

function readControllerAuthorization() {
  try {
    const authorization = JSON.parse(
      readFileSync(
        path.join(__dirname, "..", ".tools", "controller-authorization.json"),
        "utf8",
      ),
    );
    if (
      typeof authorization?.token === "string" &&
      ["usb", "wireless"].includes(authorization.mode)
    )
      return authorization;
  } catch {
    // A missing or unreadable grant disables controller input. Legacy samples still work.
  }
  return null;
}

function createCompassServer({
  sensorPort = 8765,
  engine = new WindowsInput(),
  gamepad = new WindowsGamepad(),
  readAuthorization = readControllerAuthorization,
  controllerTimeoutMs,
  network: networkOptions = false,
} = {}) {
  const state = { last: null, receivedAt: null, count: 0 };
  let poseSocket = null;
  let poseListener;
  let poseGeneration = 0;
  let poseAt = null;
  let motion = null;
  let motionSocket = null;
  let motionAt = null;
  const network =
    networkOptions === false
      ? null
      : createNetworkReceiver(networkOptions, attachSocket);
  const secureSockets = new WeakSet();
  const authorization = (socket) =>
    secureSockets.has(socket)
      ? network.authorization(socket)
      : readAuthorization();
  const controller = createController({
    engine,
    gamepad,
    readAuthorization: authorization,
    timeoutMs: controllerTimeoutMs,
  });
  const clients = new Set();
  const captures = createInputCapture(authorization);

  function snapshot() {
    const now = performance.now();
    const age = poseAt === null ? null : (now - poseAt) / 1000;
    return {
      ...state,
      age,
      connected: clients.size > 0,
      stale: poseSocket === null || age === null || age > 2,
      motion: motion ? { ...motion, age: (now - motionAt) / 1000 } : null,
      controller: controller.snapshot(),
    };
  }
  function attachSocket(socket, policy) {
    if (policy) secureSockets.add(socket);
    else clients.add(socket);
    socket.setEncoding("utf8");
    socket.setNoDelay(true);
    socket.setTimeout(10000, () => socket.destroy());
    let buffer = "";
    let captureOnly = false;
    let allowance = FRAME_BURST;
    let updatedAt = performance.now();
    socket.on("data", (chunk) => {
      if (captureOnly || socket.writableLength > 65536) {
        if (!captureOnly) policy?.backpressure();
        socket.destroy();
        return;
      }
      const now = performance.now();
      allowance = Math.min(FRAME_BURST, allowance + (now - updatedAt));
      updatedAt = now;
      buffer += chunk;
      let newline;
      while ((newline = buffer.indexOf("\n")) >= 0) {
        if (allowance < 1 || socket.writableLength > 65536) {
          if (allowance >= 1) policy?.backpressure();
          socket.destroy();
          return;
        }
        allowance--;
        const frame = buffer.slice(0, newline);
        buffer = buffer.slice(newline + 1);
        const size = Buffer.byteLength(frame);
        if (size > MAX_FRAME) {
          socket.destroy();
          return;
        }
        const line = frame.trim();
        if (!line) continue;
        let packet;
        try {
          packet = JSON.parse(line);
        } catch {
          if (policy) {
            policy.parseError();
            socket.destroy();
            return;
          }
          continue;
        }
        if (
          size > STANDARD_FRAME &&
          !(
            [2, 3, 4, 5].includes(packet?.version) &&
            packet.type === "controller.profile"
          )
        ) {
          socket.destroy();
          return;
        }
        if (policy) {
          if (socket.writableEnded || socket.destroyed) return;
          if (policy.handle(packet)) {
            if (policy.active()) clients.add(socket);
            continue;
          }
          if (!policy.permit(packet)) {
            socket.destroy();
            return;
          }
          if (!clients.has(socket) && packet?.type !== "capture.listen")
            clients.add(socket);
        }
        if (!policy && packet?.type === "link.check" && packet.version === 1) {
          socket.end('{"type":"link.ready","version":1}\n');
          return;
        }
        if (packet?.type === "capture.listen") {
          captureOnly = true;
          captures.offerCapture(socket, packet);
          return;
        }
        if (packet && Object.hasOwn(packet, "type")) {
          if (!socket.writableEnded) controller.receive(socket, packet);
          continue;
        }
        try {
          const { motion: diagnostics, ...sample } = parseSensorSample(
            packet,
            Boolean(policy),
          );
          if (diagnostics) {
            motion = diagnostics;
            motionAt = now;
            motionSocket = socket;
          } else if (socket === motionSocket) {
            motion = null;
          }
          if (sample.q) {
            policy?.sensor();
            if (socket !== poseSocket) poseGeneration++;
            poseSocket = socket;
            poseAt = now;
            state.last = sample;
            state.receivedAt = Date.now();
            state.count++;
            poseListener?.({
              generation: poseGeneration,
              sequence: state.count,
              sensor: sample.sensor,
              timestampNs: sample.timestampNs,
              receivedAt: state.receivedAt,
              q: sample.q,
            });
          }
        } catch {
          /* Discard malformed samples without dropping subsequent valid samples. */
        }
      }
      if (Buffer.byteLength(buffer) > MAX_FRAME) socket.destroy();
    });
    socket.on("close", () => {
      clients.delete(socket);
      if (socket === poseSocket) poseSocket = null;
      if (socket === motionSocket) {
        motion = null;
        motionSocket = null;
      }
      controller.disconnect(socket);
    });
    socket.on("error", () => socket.destroy());
  }
  const sensors = net.createServer((socket) => attachSocket(socket));
  sensors.maxConnections = MAX_SENSOR_CONNECTIONS;
  async function start() {
    const listen = (server, port) =>
      new Promise((resolve, reject) => {
        server.once("error", reject);
        server.listen(port, HOST, () => {
          server.removeListener("error", reject);
          resolve();
        });
      });
    try {
      await listen(sensors, sensorPort);
      await network?.start();
      engine.start();
      gamepad.start();
    } catch (error) {
      await close();
      throw error;
    }
    return { sensorPort: sensors.address().port };
  }
  let closing;
  function close() {
    return (closing ??= shutdown());
  }
  async function shutdown() {
    poseListener = null;
    controller.stop();
    for (const socket of clients) socket.destroy();
    await Promise.all([
      engine.close(),
      gamepad.close(),
      network?.close(),
      new Promise((resolve) => {
        if (sensors.listening) sensors.close(resolve);
        else resolve();
      }),
    ]);
  }
  return {
    start,
    close,
    snapshot,
    setPoseListener(listener) {
      poseListener = listener;
    },
    releaseInputs: controller.stop,
    submitCapture: captures.deliver,
    devices: network && {
      snapshot: network.snapshot,
      command: network.command,
    },
  };
}
function createLocalReceiver({ network, ...options } = {}) {
  return createCompassServer({
    ...options,
    network: {
      port: Number(process.env.COMPASSLINK_NETWORK_PORT ?? 8766),
      enabledByDefault: true,
      bluetoothEnabled: true,
      broadcastDiscovery: true,
      ...network,
    },
  });
}

if (require.main === module) {
  const app = createLocalReceiver();
  app
    .start()
    .then(({ sensorPort }) => {
      console.log(
        `CompassLink headless receiver ready. Legacy ADB TCP 127.0.0.1:${sensorPort}`,
      );
    })
    .catch((error) => {
      console.error(`Cannot start CompassLink3D: ${error.message}`);
      process.exitCode = 1;
    });
  for (const signal of ["SIGINT", "SIGTERM"])
    process.once(signal, () => app.close());
}
module.exports = { createCompassServer, createLocalReceiver, parsePacket };
