const assert = require("node:assert/strict");
const { EventEmitter, once } = require("node:events");
const { mkdtemp, rm } = require("node:fs/promises");
const net = require("node:net");
const os = require("node:os");
const path = require("node:path");
const { createInterface } = require("node:readline");
const { PassThrough } = require("node:stream");
const { test } = require("node:test");
const { setTimeout: delay } = require("node:timers/promises");
const { serveDesktop } = require("../pc/desktop-ipc");
const { WindowsGamepad } = require("../pc/gamepad/windows-gamepad");
const { createCompassServer } = require("../pc/server");

const address = "127.0.0.1";

test(
  "native receiver IPC handles pairing, telemetry, capture and graceful exit",
  { timeout: 12000 },
  async (t) => {
    const directory = await mkdtemp(
      path.join(os.tmpdir(), "compasslink-native-"),
    );
    const token = "b".repeat(64);
    const inputs = [];
    const app = createCompassServer({
      sensorPort: 0,
      readAuthorization: () => ({ mode: "usb", token }),
      engine: Object.assign(new EventEmitter(), {
        ready: true,
        start() {},
        close() {
          inputs.push("close");
        },
        send(cmd) {
          inputs.push(cmd);
          return true;
        },
      }),
      gamepad: new WindowsGamepad({ supported: false }),
      network: {
        directory,
        port: 0,
        interfaces: () => [{ adapter: "Test", host: address }],
        discovery: () => () => {},
        pairWindow: 1000,
      },
    });
    const input = new PassThrough();
    const output = new PassThrough();
    const events = createInterface({ input: output })[Symbol.asyncIterator]();
    const session = serveDesktop(app, input, output);
    t.after(async () => {
      input.end();
      output.end();
      await session;
      await rm(directory, { recursive: true, force: true });
    });
    const next = async () => JSON.parse((await events.next()).value);
    let id = 0;
    async function send(method, args = {}) {
      input.write(
        JSON.stringify({ version: 1, id: ++id, method, args }) + "\n",
      );
      const response = await next();
      assert.equal(response.version, 1);
      assert.equal(response.id, id);
      return response;
    }
    const hello = await next();
    assert.equal(hello.event, "ready");
    assert.equal((await send("snapshot")).result.devices.enabled, false);
    assert.ok((await send("pair")).error);
    assert.ok(
      (await send("configure", { enabled: "true", interfaces: [] })).error,
    );
    assert.deepEqual(
      (await send("configure", { enabled: true, interfaces: ["Test"] })).result,
      {},
    );
    const pair = (await send("pair")).result;
    assert.match(pair.code, /^[A-Za-z0-9]{8}$/);
    assert.ok(pair.expiresAt > Date.now());
    assert.ok(
      Buffer.from(pair.png, "base64")
        .subarray(0, 8)
        .equals(Buffer.from("89504e470d0a1a0a", "hex")),
    );
    assert.deepEqual(Object.keys(pair).sort(), ["code", "expiresAt", "png"]);
    assert.equal(
      (await send("snapshot")).result.devices.expiresAt,
      pair.expiresAt,
    );
    await send("cancel");
    assert.equal((await send("snapshot")).result.devices.expiresAt, undefined);
    const expiring = (await send("pair")).result.expiresAt;
    await delay(Math.max(0, expiring - Date.now()) + 20);
    assert.equal((await send("snapshot")).result.devices.expiresAt, undefined);

    const sensor = net.createConnection(hello.sensorPort, address);
    t.after(() => sensor.destroy());
    await once(sensor, "connect");
    sensor.write('{"q":[0,0,0,2],"sensor":"test"}\n');
    let snapshot;
    for (let attempt = 0; attempt < 20; attempt++) {
      snapshot = (await send("snapshot")).result;
      if (snapshot.telemetry.count > 0) break;
      await delay(10);
    }
    assert.deepEqual(snapshot.telemetry.last.q, [0, 0, 0, 1]);
    assert.equal(snapshot.devices.key, undefined);
    assert.ok(!JSON.stringify(snapshot).includes(token));
    await send("poses", { enabled: true });
    sensor.write(
      '{"q":[0,0,0,1],"sensor":"test"}\n{"q":[0,0,1,0],"sensor":"test"}\n',
    );
    let pose = await next();
    if (pose.sequence === 2) pose = await next();
    assert.equal(pose.event, "pose");
    assert.equal(pose.sequence, 3);
    assert.equal(pose.generation, 1);
    assert.deepEqual(pose.q, [0, 0, 1, 0]);
    await send("poses", { enabled: false });
    sensor.write('{"q":[0,0,0,1]}\n');
    await delay(25);
    await send("snapshot");

    const capture = net.createConnection(hello.sensorPort, address);
    t.after(() => capture.destroy());
    const captureMessages = createInterface({ input: capture })[
      Symbol.asyncIterator
    ]();
    await once(capture, "connect");
    const code = "1234ABCD";
    capture.write(
      JSON.stringify({
        type: "capture.listen",
        version: 1,
        code,
        token,
        mode: "usb",
      }) + "\n",
    );
    assert.equal(
      JSON.parse((await captureMessages.next()).value).type,
      "capture.ready",
    );
    const binding = { type: "KEYBOARD", key: "A", modifiers: ["CTRL"] };
    assert.ok(
      (
        await send("capture", {
          code,
          binding: { ...binding, key: "Unsupported" },
        })
      ).error,
    );
    assert.deepEqual((await send("capture", { code, binding })).result, {});
    assert.deepEqual(JSON.parse((await captureMessages.next()).value), {
      type: "capture.binding",
      binding,
    });
    assert.ok((await send("capture", { code, binding })).error);
    assert.ok((await send("installDriver")).error);
    input.write(
      JSON.stringify({ version: 1, id: ++id, method: "shutdown", args: {} }) +
        "\n",
    );
    await session;
    assert.ok(inputs.includes("close"));
  },
);

test(
  "a stalled preview pipe retains only the latest waiting pose",
  { timeout: 3000 },
  async () => {
    const input = new PassThrough();
    const output = new EventEmitter();
    const frames = [];
    let listener;
    output.write = (line) => {
      const frame = JSON.parse(line);
      frames.push(frame);
      if (frame.event === "pose") output.emit("pose");
      return frame.sequence !== 1;
    };
    const app = {
      async start() {
        return { sensorPort: 1 };
      },
      async close() {},
      setPoseListener(value) {
        listener = value;
      },
    };
    const session = serveDesktop(app, input, output);
    input.write(
      JSON.stringify({
        version: 1,
        id: 1,
        method: "poses",
        args: { enabled: true },
      }) + "\n",
    );
    await new Promise(setImmediate);
    listener({ sequence: 1 });
    await new Promise(setImmediate);
    for (let sequence = 2; sequence <= 1000; sequence++) listener({ sequence });
    assert.equal(frames.at(-1).sequence, 1);
    const resumed = once(output, "pose");
    output.emit("drain");
    await resumed;
    assert.deepEqual(
      frames
        .filter((frame) => frame.event === "pose")
        .map((frame) => frame.sequence),
      [1, 1000],
    );
    input.end();
    await session;
    assert.equal(listener, null);
  },
);

test("an oversized unterminated IPC frame stops the owned receiver", async () => {
  const input = new PassThrough(),
    output = new PassThrough();
  let closed = false;
  const app = {
    start: async () => ({ sensorPort: 1 }),
    close: async () => {
      closed = true;
    },
  };
  const session = serveDesktop(app, input, output);
  input.write(Buffer.alloc(4096, 65));
  input.write(Buffer.alloc(4097, 65));
  await assert.rejects(session, /size limit/);
  assert.equal(closed, true);
});

test(
  "release bypasses slow work and responses retain IDs across UTF-8 fragments",
  { timeout: 3000 },
  async () => {
    const input = new PassThrough(),
      output = new PassThrough();
    const events = createInterface({ input: output })[Symbol.asyncIterator]();
    let finish,
      received,
      released = false;
    const app = {
      async start() {
        return { sensorPort: 1 };
      },
      async close() {},
      releaseInputs() {
        released = true;
      },
      devices: {
        command(data) {
          received = data;
          return new Promise((resolve) => {
            finish = resolve;
          });
        },
      },
    };
    const session = serveDesktop(app, input, output);
    await events.next();
    const frame = (id, method, args = {}) =>
      JSON.stringify({ version: 1, id, method, args }) + "\n";
    const bytes = Buffer.from(frame(1, "pair", { name: "📱" }));
    const cut = bytes.indexOf(240) + 1;
    input.write(bytes.subarray(0, cut));
    await new Promise(setImmediate);
    input.write(bytes.subarray(cut));
    input.write(frame(2, "release"));
    assert.equal(JSON.parse((await events.next()).value).id, 2);
    assert.equal(released, true);
    assert.equal(received.name, "📱");
    finish({});
    assert.equal(JSON.parse((await events.next()).value).id, 1);
    input.end(frame(3, "shutdown"));
    await session;
    output.end();
  },
);
