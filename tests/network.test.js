const opaque = require("@serenity-kit/opaque");
const qrCode = require("qrcode");
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { X509Certificate, randomUUID } = require("node:crypto");
const { EventEmitter, once } = require("node:events");
const { mkdtemp, rm } = require("node:fs/promises");
const os = require("node:os");
const path = require("node:path");
const readline = require("node:readline");
const tls = require("node:tls");
const { setTimeout: delay } = require("node:timers/promises");
const { createCompassServer } = require("../pc/server");
const { createNetworkReceiver } = require("../pc/network/receiver");
const { hash, loadIdentity, read } = require("../pc/network/identity");
const { WindowsGamepad } = require("../pc/gamepad/windows-gamepad");

test("disabled receiver caches unfiltered adapters and survives a failed refresh", async (t) => {
  const directory = await mkdtemp(
    path.join(os.tmpdir(), "compasslink-inventory-"),
  );
  let scans = 0,
    fail = false;
  const receiver = createNetworkReceiver({
    directory,
    interfaces() {
      scans++;
      if (fail) throw new Error("scan failed");
      return [
        { adapter: "Wi-Fi", host: "192.168.1." + scans, privateAddress: false },
      ];
    },
  });
  t.after(async () => {
    await receiver.close();
    await rm(directory, { recursive: true, force: true });
  });
  await receiver.start();
  for (let i = 0; i < 1000; i++) {
    assert.equal(receiver.snapshot().available[0].host, "192.168.1.1");
  }
  assert.equal(scans, 1);
  assert.ok(Object.isFrozen(receiver.snapshot().available[0]));
  await receiver.command({
    action: "configure",
    enabled: false,
    interfaces: ["Missing"],
  });
  assert.deepEqual(receiver.snapshot().interfaces, ["Missing"]);
  assert.equal(receiver.snapshot().available[0].host, "192.168.1.2");
  fail = true;
  await receiver.command({ action: "refresh" });
  assert.match(receiver.snapshot().error, /refresh/);
  assert.equal(receiver.snapshot().available[0].host, "192.168.1.2");
  assert.deepEqual(receiver.snapshot().endpoints, []);
  fail = false;
  await receiver.command({ action: "refresh" });
  assert.equal(receiver.snapshot().available[0].host, "192.168.1.4");
  assert.equal(receiver.snapshot().error, null);
});

test("reconciliation retires removed adapters and discards late scans on shutdown", async (t) => {
  const directory = await mkdtemp(
    path.join(os.tmpdir(), "compasslink-reconcile-"),
  );
  let available = [{ adapter: "Test", host: "127.0.0.1" }];
  let stops = 0;
  const receiver = createNetworkReceiver(
    {
      directory,
      port: 0,
      enabledByDefault: true,
      interfaces: () => available,
      discovery: () => () => {
        stops++;
      },
    },
    () => {},
  );
  t.after(async () => {
    await receiver.close();
    await rm(directory, { recursive: true, force: true });
  });
  await receiver.start();
  assert.equal(receiver.snapshot().endpoints.length, 1);
  available = [];
  await receiver.command({ action: "refresh" });
  assert.equal(stops, 1);
  assert.deepEqual(receiver.snapshot().endpoints, []);
  let finish;
  available = new Promise((resolve) => {
    finish = resolve;
  });
  const refresh = receiver.command({ action: "refresh" });
  await new Promise(setImmediate);
  const close = receiver.close();
  finish([{ adapter: "Other", host: "127.0.0.1" }]);
  await Promise.all([refresh, close]);
  assert.deepEqual(receiver.snapshot().available, []);
  assert.deepEqual(receiver.snapshot().endpoints, []);
});

const HOST = "127.0.0.1";
const LEGACY_TOKEN = "a".repeat(64);
const sample = { q: [0, 0, 0, 1], sensor: "test", connectionMode: "usb" };
const frame = (packet) => JSON.stringify(packet) + "\n";
const link = (type, fields) => ({
  type: `link.${type}`,
  version: 1,
  ...fields,
});

class InputEngine extends EventEmitter {
  ready = true;
  commands = [];
  start() {}
  close() {}
  send(command) {
    this.commands.push(command);
    return true;
  }
}

async function setup(t, overrides = {}) {
  const directory = await mkdtemp(
    path.join(os.tmpdir(), "compasslink-network-"),
  );
  const sockets = new Set();
  const discovery = [];
  const engine = new InputEngine();
  const encodeQr = qrCode.toBuffer;
  let invite;
  t.mock.method(qrCode, "toBuffer", (payload, options) => {
    invite = JSON.parse(payload);
    return encodeQr(payload, options);
  });
  const options = {
    sensorPort: 0,
    controllerTimeoutMs: 400,
    engine,
    gamepad: new WindowsGamepad({ supported: false }),
    readAuthorization: () => ({ mode: "usb", token: LEGACY_TOKEN }),
    network: {
      directory,
      port: 0,
      interfaces: () => [{ adapter: "Test", host: HOST }],
      encodeQr: (payload, options) => qrCode.toBuffer(payload, options),
      discovery(host, port) {
        discovery.push(["start", host, port]);
        return () => discovery.push(["stop", host, port]);
      },
      ...overrides,
    },
  };
  let app;
  let port;
  let identity;
  const get = () => app.devices.snapshot();
  async function command(data) {
    const result = await app.devices.command(data);
    assert.ok(result);
    return data.action === "pair" ? { ...result, invite } : result;
  }
  async function launch() {
    app = createCompassServer(options);
    await app.start();
    port = get().endpoints[0]?.port;
  }
  t.after(async () => {
    for (const socket of sockets) socket.destroy();
    await app?.close();
    await rm(directory, { recursive: true, force: true });
  });
  await launch();
  assert.equal((await get()).enabled, false);
  await command({ action: "configure", enabled: true, interfaces: ["Test"] });
  port = (await get()).endpoints[0].port;
  identity = await loadIdentity(directory);
  async function connect({
    fingerprint = identity.fingerprint,
    ...tlsOptions
  } = {}) {
    const socket = tls.connect({
      host: HOST,
      port,
      ca: identity.cert,
      servername: "compasslink.test",
      checkServerIdentity(_host, certificate) {
        const key = new X509Certificate(certificate.raw).publicKey;
        if (hash(key.export({ type: "spki", format: "der" })) !== fingerprint)
          return new Error("Fingerprint mismatch");
      },
      ...tlsOptions,
    });
    sockets.add(socket);
    socket.on("error", () => {});
    socket.once("close", () => sockets.delete(socket));
    await once(socket, "secureConnect", { signal: AbortSignal.timeout(2000) });
    const reader = readline.createInterface({ input: socket });
    const frames = reader[Symbol.asyncIterator]();
    const read = async () => {
      const result = await frames.next();
      return result.done ? null : JSON.parse(result.value);
    };
    const send = (packet) => socket.write(frame(packet));
    return {
      socket,
      read,
      send,
      request: async (packet) => {
        send(packet);
        return read();
      },
    };
  }
  async function requestPair(phone, ticket, name = "Test phone") {
    return phone.request(link("pair", { serverId: identity.id, name, ticket }));
  }
  async function pair(ticket) {
    const phone = await connect();
    const result = await requestPair(phone, ticket);
    assert.equal(result.type, "link.paired");
    return result;
  }
  const authenticate = (
    phone,
    { deviceId, credential },
    purpose = "controller",
  ) =>
    phone.request(
      link("authenticate", {
        serverId: identity.id,
        deviceId,
        credential,
        purpose,
      }),
    );
  return {
    directory,
    discovery,
    engine,
    identity,
    get,
    state: () => app.snapshot(),
    command,
    connect,
    pair,
    requestPair,
    authenticate,
    restart: async () => {
      await app.close();
      await launch();
    },
  };
}

test(
  "secure listener configuration, discovery and pinned TLS survive a receiver restart",
  { timeout: 8000 },
  async (t) => {
    const fixture = await setup(t);
    assert.equal(fixture.discovery[0][0], "start");
    await assert.rejects(
      fixture.connect({ fingerprint: "0".repeat(64) }),
      /Fingerprint mismatch/,
    );
    await assert.rejects(fixture.connect({ ca: [] }), /self-signed/i);
    await assert.rejects(
      fixture.connect({ minVersion: "TLSv1", maxVersion: "TLSv1.1" }),
    );
    const tls12 = await fixture.connect({ maxVersion: "TLSv1.2" });
    assert.equal(tls12.socket.getProtocol(), "TLSv1.2");
    tls12.socket.destroy();

    const qr = await fixture.command({ action: "pair" });
    assert.ok(qr.png.startsWith("iVBORw0KGgo"));
    assert.equal(qr.invite.fingerprint, fixture.identity.fingerprint);
    assert.ok(qr.expiresAt > Date.now());
    const device = await fixture.pair(qr.invite.ticket);
    const stored = read(fixture.directory, "devices.json", []);
    assert.equal(stored[0].verifier, hash(device.credential));
    assert.ok(
      !JSON.stringify(await fixture.get()).includes(stored[0].verifier),
    );

    await fixture.restart();
    const state = await fixture.get();
    assert.deepEqual(state.interfaces, ["Test"]);
    assert.equal(
      (await loadIdentity(fixture.directory)).id,
      fixture.identity.id,
    );
    assert.deepEqual(
      fixture.discovery.map((event) => event[0]),
      ["start", "stop", "start"],
    );
    const phone = await fixture.connect();
    assert.equal(
      (await fixture.authenticate(phone, device)).type,
      "link.authenticated",
    );
    await fixture.command({
      action: "configure",
      enabled: false,
      interfaces: [],
    });
    assert.equal(await phone.read(), null);
    assert.equal((await fixture.get()).endpoints.length, 0);
    assert.equal(fixture.discovery.at(-1)[0], "stop");
  },
);

test(
  "an eight-character OPAQUE code pairs automatically and invalidates the QR",
  { timeout: 15000 },
  async (t) => {
    await opaque.ready;
    const fixture = await setup(t);
    const { invite, code } = await fixture.command({ action: "pair" });
    assert.match(code, /^(?=.*[a-z])(?=.*[A-Z])(?=.*[0-9])[A-Za-z0-9]{8}$/);
    async function start(password) {
      const phone = await fixture.connect();
      const first = opaque.client.startLogin({ password });
      const challenge = await phone.request(
        link("code.start", {
          serverId: fixture.identity.id,
          name: "Test phone",
          startLoginRequest: first.startLoginRequest,
        }),
      );
      assert.equal(challenge.type, "link.code.challenge");
      return { phone, first, challenge };
    }
    function finish({ first, challenge }, password, fingerprint) {
      return opaque.client.finishLogin({
        password,
        clientLoginState: first.clientLoginState,
        loginResponse: challenge.loginResponse,
        identifiers: { server: fingerprint },
        keyStretching: "memory-constrained",
      });
    }
    const wrong = code[0] === "A" ? "B" + code.slice(1) : "A" + code.slice(1);
    const wrongAttempt = await start(wrong);
    assert.equal(finish(wrongAttempt, wrong, invite.fingerprint), undefined);
    const relayAttempt = await start(code);
    assert.equal(finish(relayAttempt, code, "0".repeat(64)), undefined);
    const oldManual = await fixture.requestPair(await fixture.connect());
    assert.equal(oldManual.code, "pairing-unavailable");
    const correct = await start(code);
    const confirmation = finish(correct, code, invite.fingerprint);
    assert.ok(confirmation);
    const request = link("code.finish", {
      serverId: fixture.identity.id,
      finishLoginRequest: confirmation.finishLoginRequest,
    });
    const newDevice = await correct.phone.request(request);
    assert.equal(newDevice.type, "link.paired");
    assert.equal(
      (await fixture.requestPair(await fixture.connect(), invite.ticket)).code,
      "pairing-unavailable",
    );
    assert.equal(
      (await (await fixture.connect()).request(request)).type,
      "link.error",
    );
    assert.equal(
      (await fixture.authenticate(await fixture.connect(), newDevice)).type,
      "link.authenticated",
    );
  },
);

test(
  "QR pairing approves itself exactly once",
  { timeout: 8000 },
  async (t) => {
    const fixture = await setup(t);
    const { invite } = await fixture.command({ action: "pair" });
    const phones = await Promise.all([fixture.connect(), fixture.connect()]);
    const responses = await Promise.all(
      phones.map((phone) => fixture.requestPair(phone, invite.ticket)),
    );
    assert.equal(
      responses.filter(({ type }) => type === "link.paired").length,
      1,
    );
    assert.equal((await fixture.get()).devices.length, 1);
  },
);

test(
  "pending pairing, unused tickets and TLS negotiation expire",
  { timeout: 8000 },
  async (t) => {
    const fixture = await setup(t, { pairWindow: 700, handshakeTimeout: 350 });
    const { invite } = await fixture.command({ action: "pair" });
    const abandoned = await fixture.connect();
    assert.equal(await abandoned.read(), null);
    await delay(Math.max(0, invite.expiresAt - Date.now() + 10));
    const expired = await fixture.connect();
    assert.equal(
      (await fixture.requestPair(expired, invite.ticket)).code,
      "pairing-unavailable",
    );
    assert.equal((await fixture.get()).devices.length, 0);
  },
);

test(
  "secure frames are bounded and unauthenticated sensors and input cannot enter the receiver",
  { timeout: 8000 },
  async (t) => {
    const fixture = await setup(t);
    assert.equal(
      (await (await fixture.connect()).request(sample)).code,
      "invalid-request",
    );
    assert.equal(
      (
        await (
          await fixture.connect()
        ).request({
          type: "controller.start",
          version: 5,
          sequence: 0,
          sessionId: randomUUID(),
          token: LEGACY_TOKEN,
        })
      ).code,
      "invalid-request",
    );
    const malformed = await fixture.connect();
    malformed.socket.write("{bad}\n");
    assert.equal(await malformed.read(), null);
    const tooLarge = await fixture.connect();
    tooLarge.socket.write("x".repeat(32769));
    assert.equal(await tooLarge.read(), null);
    const burst = await fixture.connect();
    burst.socket.write("\n".repeat(2048));
    assert.equal(await burst.read(), null);
    const badDevice = await fixture.connect();
    assert.equal(
      (
        await fixture.authenticate(badDevice, {
          deviceId: randomUUID(),
          credential: LEGACY_TOKEN,
        })
      ).code,
      "authorization",
    );
    const state = await fixture.state();
    assert.equal(state.count, 0);
    assert.equal(state.controller.active, false);
    assert.equal(fixture.engine.commands.length, 0);
  },
);

test("a resumed sensor stream starts a new rate window", async (t) => {
  const fixture = await setup(t);
  const { invite } = await fixture.command({ action: "pair" });
  const device = await fixture.pair(invite.ticket);
  const phone = await fixture.connect();
  await fixture.authenticate(phone, device);
  for (const nonce of [1, 2]) {
    phone.socket.write(frame(sample) + frame(link("ping", { nonce })));
    assert.equal((await phone.read()).nonce, nonce);
    assert.equal((await fixture.get()).active.sensorHz, null);
    if (nonce === 1) await new Promise((resolve) => setTimeout(resolve, 1050));
  }
  assert.equal(fixture.state().count, 2);
});

test(
  "authenticated frames, controller profiles and native release use the shared receiver",
  { timeout: 8000 },
  async (t) => {
    const fixture = await setup(t);
    const { invite } = await fixture.command({ action: "pair" });
    const device = await fixture.pair(invite.ticket);
    const phone = await fixture.connect();
    const auth = await fixture.authenticate(phone, device);
    assert.equal(auth.type, "link.authenticated");
    const sequence = 123;
    const sensor = frame(sample);
    phone.socket.write(sensor.slice(0, 5));
    phone.socket.write(
      sensor.slice(5) +
        sensor +
        frame(link("ping", { nonce: sequence, rttMs: 3 })),
    );
    assert.equal((await phone.read()).nonce, sequence);
    const state = await fixture.state();
    assert.equal(state.count, 2);
    assert.equal(state.last.connectionMode, "network");
    assert.equal((await fixture.get()).active.rttMs, 3);

    const controller = (type, sequence, extra) => ({
      type: `controller.${type}`,
      version: 5,
      sessionId: auth.sessionId,
      sequence,
      ...extra,
    });
    assert.equal(
      (
        await phone.request(
          controller("start", 0, {
            token: LEGACY_TOKEN,
            outputMode: "hybrid",
          }),
        )
      ).code,
      "authorization",
    );
    assert.equal(
      (
        await phone.request(
          controller("start", 0, {
            token: auth.token,
            outputMode: "hybrid",
          }),
        )
      ).type,
      "controller.ready",
    );
    const profile = {
      id: "test",
      name: "Test",
      outputMode: "keyboard",
      orientationPolicy: "SYSTEM",
      haptics: "OFF",
      quickSwitch: [],
      motions: [],
      gyroActivation: null,
      controls: [
        {
          id: "jump",
          label: "Jump",
          type: "BUTTON",
          bindings: { press: { type: "KEYBOARD", key: "SPACE" } },
        },
      ],
    };
    const ready = await phone.request(
      controller("profile", 1, { revision: 1, profile }),
    );
    assert.equal(ready.type, "controller.profile.ready");
    phone.send(
      controller("input", 2, {
        revision: 1,
        control: "jump",
        slot: "press",
        action: "DOWN",
      }),
    );
    await phone.request(link("ping", { nonce: 124 }));
    assert.equal((await fixture.state()).controller.held[0].key, "SPACE");
    const replacement = await fixture.connect();
    const newAuth = await fixture.authenticate(replacement, device);
    assert.notEqual(newAuth.token, auth.token);
    assert.equal(await phone.read(), null);
    for (
      let attempt = 0;
      attempt < 30 && fixture.state().controller.active;
      attempt++
    )
      await delay(10);
    assert.equal(fixture.state().controller.active, false);
    assert.deepEqual(fixture.state().controller.held, []);
    assert.ok(fixture.engine.commands.includes("reset"));

    await fixture.command({ action: "revoke", id: device.deviceId });
    assert.equal(await replacement.read(), null);
    const revoked = await fixture.connect();
    assert.equal(
      (await fixture.authenticate(revoked, device)).code,
      "authorization",
    );
  },
);

test(
  "secure drag bursts preserve edges through profile switches and release on disconnect",
  { timeout: 15000 },
  async (t) => {
    const fixture = await setup(t);
    const { invite } = await fixture.command({ action: "pair" });
    const device = await fixture.pair(invite.ticket);
    const phone = await fixture.connect();
    const auth = await fixture.authenticate(phone, device);
    let sequence = 0;
    const packet = (type, extra) => ({
      type: `controller.${type}`,
      version: 5,
      sessionId: auth.sessionId,
      sequence: sequence++,
      ...extra,
    });
    assert.equal(
      (
        await phone.request(
          packet("start", {
            token: auth.token,
            outputMode: "hybrid",
          }),
        )
      ).type,
      "controller.ready",
    );
    const rtts = [];
    const started = performance.now();
    let reports = 0;
    let revision;
    const input = (control, action) =>
      phone.send(
        packet("input", {
          revision,
          control,
          slot: "press",
          action,
        }),
      );
    const move = () =>
      phone.send(
        packet("pointer", { revision, control: "drag", dx: 3, dy: -2 }),
      );
    for (const [index, button] of [
      "LEFT",
      "RIGHT",
      "LEFT",
      "RIGHT",
    ].entries()) {
      const profile = {
        id: `drag-${index}`,
        name: `Drag ${index}`,
        outputMode: "keyboard",
        orientationPolicy: "SYSTEM",
        haptics: "OFF",
        quickSwitch: [],
        motions: [],
        gyroActivation: null,
        controls: [
          {
            id: "drag",
            label: "Drag",
            type: "BUTTON",
            bindings: {
              press: { type: "MOUSE_BUTTON", button },
              pointer: { type: "POINTER" },
            },
          },
          {
            id: "clutch",
            label: "Clutch",
            type: "BUTTON",
            bindings: {
              press: { type: "KEYBOARD", key: "SHIFT" },
            },
          },
        ],
      };
      const ready = await phone.request(packet("profile", { profile }));
      assert.equal(ready.type, "controller.profile.ready");
      revision = ready.revision;
      if (index > 0)
        assert.deepEqual((await fixture.state()).controller.held, []);
      const commandStart = fixture.engine.commands.length;
      input("clutch", "DOWN");
      const expected = [];
      for (let stroke = 0; stroke < 8; stroke++) {
        input("drag", "DOWN");
        for (let sample = 0; sample < 12; sample++) move();
        input("drag", "UP");
        expected.push(
          `mouse-down ${button}`,
          ...Array(12).fill("move 3 -2"),
          `mouse-up ${button}`,
        );
        reports += 12;
        const sentAt = performance.now();
        const pong = await phone.request(link("ping", { nonce: reports }));
        assert.equal(pong.type, "link.pong");
        assert.equal(pong.nonce, reports);
        rtts.push(performance.now() - sentAt);
        if (stroke === 3 || stroke === 7) {
          assert.equal(
            (await phone.request(packet("heartbeat", { freshMotion: [] })))
              .type,
            "controller.heartbeat",
          );
        }
        await delay(34);
      }
      assert.deepEqual(
        fixture.engine.commands
          .slice(commandStart)
          .filter((command) => /^(mouse-|move )/.test(command)),
        expected,
      );
      assert.deepEqual(
        (await fixture.state()).controller.held.map(({ key }) => key),
        ["SHIFT"],
      );
    }
    const elapsed = performance.now() - started;
    rtts.sort((a, b) => a - b);
    const percentile = (p) => rtts[Math.ceil(p * rtts.length) - 1].toFixed(2);
    t.diagnostic(
      `TLS loopback, recording backend: ${reports} drag reports in ${elapsed.toFixed(0)} ms (${((reports * 1000) / elapsed).toFixed(0)} reports/s); ${rtts.length} ping RTTs p50=${percentile(0.5)} ms, p95=${percentile(0.95)} ms.`,
    );

    input("drag", "DOWN");
    move();
    await phone.request(link("ping", { nonce: reports + 1 }));
    phone.socket.destroy();
    let controller;
    for (let attempt = 0; attempt < 20; attempt++) {
      ({ controller } = await fixture.state());
      if (!controller.active) break;
      await delay(25);
    }
    assert.equal(controller.active, false);
    assert.deepEqual(controller.held, []);
    assert.equal(fixture.engine.commands.at(-1), "reset");

    const replacement = await fixture.connect();
    const nextAuth = await fixture.authenticate(replacement, device);
    assert.equal(nextAuth.type, "link.authenticated");
    assert.notEqual(nextAuth.token, auth.token);
    assert.equal((await fixture.state()).controller.synchronized, false);
  },
);

test(
  "authenticated phones cannot issue desktop device administration commands",
  { timeout: 8000 },
  async (t) => {
    const fixture = await setup(t);
    const { invite } = await fixture.command({ action: "pair" });
    const device = await fixture.pair(invite.ticket);
    const phone = await fixture.connect();
    assert.equal(
      (await fixture.authenticate(phone, device)).type,
      "link.authenticated",
    );
    phone.send({
      version: 1,
      id: 1,
      method: "configure",
      args: { enabled: false, interfaces: [] },
    });
    phone.send({ type: "desktop.configure", version: 1, enabled: false });
    assert.equal(await phone.read(), null);
    assert.equal(fixture.get().enabled, true);
  },
);

test(
  "secure controller timeout and capture use independent authorization scopes",
  { timeout: 8000 },
  async (t) => {
    const fixture = await setup(t);
    const { invite } = await fixture.command({ action: "pair" });
    const device = await fixture.pair(invite.ticket);
    const phone = await fixture.connect();
    const auth = await fixture.authenticate(phone, device);
    const capture = await fixture.connect();
    const captureAuth = await fixture.authenticate(capture, device, "capture");
    assert.notEqual(auth.token, captureAuth.token);
    assert.equal(
      (
        await capture.request({
          type: "capture.listen",
          version: 1,
          mode: "network",
          token: captureAuth.token,
          code: "ABCDEF12",
        })
      ).type,
      "capture.ready",
    );
    const unauthorized = await fixture.connect();
    await fixture.authenticate(unauthorized, device, "capture");
    unauthorized.send(sample);
    assert.equal(await unauthorized.read(), null);
    assert.equal((await fixture.state()).count, 0);
    assert.equal((await fixture.get()).active.deviceId, device.deviceId);

    assert.equal(
      (
        await phone.request({
          type: "controller.start",
          version: 5,
          sequence: 0,
          sessionId: randomUUID(),
          token: auth.token,
          outputMode: "hybrid",
        })
      ).type,
      "controller.ready",
    );
    assert.match((await phone.read()).message, /heartbeat timed out/i);
    assert.equal(await phone.read(), null);
    const state = fixture.state();
    assert.equal(state.controller.active, false);
    await fixture.command({ action: "revoke", id: device.deviceId });
    assert.equal(await capture.read(), null);
  },
);

test(
  "code attempts are capped without disabling the QR invitation",
  { timeout: 8000 },
  async (t) => {
    await opaque.ready;
    const fixture = await setup(t);
    const { invite } = await fixture.command({ action: "pair" });
    for (let attempt = 0; attempt < 9; attempt++) {
      const phone = await fixture.connect();
      const first = opaque.client.startLogin({ password: "Wrong12x" });
      const result = await phone.request(
        link("code.start", {
          serverId: fixture.identity.id,
          name: "Test phone",
          startLoginRequest: first.startLoginRequest,
        }),
      );
      if (attempt < 8) assert.equal(result.type, "link.code.challenge");
      else assert.equal(result.code, "code-locked");
      phone.socket.destroy();
    }
    assert.equal((await fixture.get()).devices.length, 0);
    await fixture.pair(invite.ticket);
  },
);
