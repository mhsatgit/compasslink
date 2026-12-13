const tls = require("node:tls");
const net = require("node:net");
const os = require("node:os");
const crypto = require("node:crypto");
const QRCode = require("qrcode");
const { advertise, listenForPairingDiscovery } = require("./discovery");
const { startBluetooth } = require("./bluetooth");
const { createCodeExchange, wireMessage } = require("./pairing-code");
const {
  dataDirectory,
  loadIdentity,
  read,
  writeAtomic,
  secret,
  hash,
  uuid,
  hex,
} = require("./identity");

const VERSION = 1;
const PAIR_WINDOW = 120_000;
const HANDSHAKE_TIMEOUT = 5_000;
const MAX_DEVICES = 32;
const safeName = (name) =>
  typeof name === "string" && name.length <= 63 && !/[\p{Cc}\p{Cf}]/u.test(name)
    ? name.trim()
    : "";

function localInterfaces() {
  return Object.entries(os.networkInterfaces()).flatMap(
    ([adapter, addresses]) =>
      addresses
        .filter(
          ({ family, internal, address }) =>
            ["IPv4", 4].includes(family) &&
            !internal &&
            Number(address.split(".")[0]) > 0 &&
            Number(address.split(".")[0]) < 224,
        )
        .map(({ address: host }) => ({
          adapter,
          host,
          privateAddress:
            /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.)/.test(
              host,
            ),
        })),
  );
}

function createNetworkReceiver(
  {
    directory = dataDirectory(),
    port = 8766,
    interfaces = localInterfaces,
    discovery = advertise,
    bluetoothEnabled = false,
    bluetoothExecutable,
    enabledByDefault = false,
    broadcastDiscovery = false,
    pairWindow = PAIR_WINDOW,
    handshakeTimeout = HANDSHAKE_TIMEOUT,
  } = {},
  attach,
) {
  if (!Number.isInteger(port) || port < 0 || port > 65535)
    throw new Error("Invalid secure receiver port");
  const listeners = new Map();
  const sockets = new Map();
  let identity,
    ticket,
    active,
    timer,
    error,
    discoveryError,
    last,
    generation = 0;
  let settings = { enabled: enabledByDefault, interfaces: [] };
  let bluetooth;
  let nextBluetoothStart = 0;
  let stopBroadcast;
  let devices = [];
  let reconcilePromise;
  let commandQueue = Promise.resolve();
  let reconfiguring = false;
  let closed = false;

  function initialize() {
    settings = read(directory, "network.json", settings);
    if (
      typeof settings?.enabled !== "boolean" ||
      !Array.isArray(settings.interfaces) ||
      !settings.interfaces.every((item) => typeof item === "string")
    )
      throw new Error("Invalid receiver settings");
    devices = read(directory, "devices.json", []);
    if (
      !Array.isArray(devices) ||
      devices.length > MAX_DEVICES ||
      !devices.every(
        (device) =>
          device &&
          uuid.test(device.id) &&
          safeName(device.name) &&
          hex.test(device.verifier),
      )
    )
      throw new Error("Invalid paired device store");
  }

  function saveDevices(next) {
    writeAtomic(directory, "devices.json", next);
    devices = next;
  }

  function send(socket, type, fields = {}, end = false) {
    if (socket.destroyed || socket.writableEnded) return;
    if (socket.writableLength > 65_536) return socket.destroy();
    const line =
      JSON.stringify({ type: `link.${type}`, version: VERSION, ...fields }) +
      "\n";
    if (end) socket.end(line);
    else socket.write(line);
  }

  function reject(socket, code) {
    send(socket, "error", { code }, true);
  }

  function completePairing(socket, invitation, name) {
    if (
      ticket !== invitation ||
      invitation.expiresAt <= Date.now() ||
      devices.length >= MAX_DEVICES ||
      !safeName(name)
    ) {
      reject(socket, "pairing-unavailable");
      return;
    }
    const id = crypto.randomUUID();
    const credential = secret();
    try {
      saveDevices([
        ...devices,
        {
          id,
          name: safeName(name),
          verifier: hash(credential),
          pairedAt: Date.now(),
        },
      ]);
    } catch {
      reject(socket, "storage");
      return;
    }
    ticket = null;
    send(socket, "paired", { deviceId: id, credential }, true);
  }

  function connected(socket, transport = "network") {
    if (sockets.size >= 32 || !settings.enabled) return socket.destroy();
    const session = {
      stage: "negotiating",
      connectedAt: Date.now(),
      transport,
    };
    sockets.set(socket, session);
    let deadline = setTimeout(() => socket.destroy(), handshakeTimeout).unref();
    socket.once("close", () => {
      clearTimeout(deadline);
      sockets.delete(socket);
      if (active === socket) {
        active = null;
        last = {
          disconnectedAt: Date.now(),
          reason: session.reason ?? "Connection ended",
          parseErrors: session.parseErrors ?? 0,
          backpressure: session.backpressure ?? 0,
        };
      }
    });
    attach(socket, {
      active: () => socket === active,
      handle(packet) {
        if (session.stage === "authenticated") {
          if (
            packet?.type === "link.ping" &&
            packet.version === VERSION &&
            Number.isSafeInteger(packet.nonce) &&
            packet.nonce >= 0
          ) {
            session.lastPing = Date.now();
            if (
              Number.isFinite(packet.rttMs) &&
              packet.rttMs >= 0 &&
              packet.rttMs <= 10_000
            )
              session.rttMs = Math.round(packet.rttMs);
            send(socket, "pong", { nonce: packet.nonce });
            return true;
          }
          return false;
        }
        if (
          session.stage === "negotiating" &&
          packet?.type === "link.identity" &&
          packet.version === VERSION
        ) {
          send(socket, "identity", {
            serverId: identity.id,
            serverName: identity.name,
            bluetoothAddress: bluetooth?.address ?? undefined,
          });
          return true;
        }
        if (session.stage === "code") {
          const exchange = session.exchange;
          if (
            packet?.type !== "link.code.finish" ||
            packet.version !== VERSION ||
            packet.serverId !== identity.id ||
            !wireMessage(packet.finishLoginRequest) ||
            ticket !== exchange.invitation ||
            ticket.expiresAt <= Date.now()
          ) {
            reject(socket, "pairing-unavailable");
            return true;
          }
          try {
            ticket.exchange.finish(
              exchange.serverLoginState,
              packet.finishLoginRequest,
            );
            completePairing(socket, ticket, exchange.name);
          } catch {
            reject(socket, "invalid-code");
          }
          return true;
        }
        if (
          session.stage !== "negotiating" ||
          packet?.version !== VERSION ||
          packet.serverId !== identity.id
        ) {
          reject(socket, "invalid-request");
          return true;
        }
        if (packet.type === "link.authenticate") {
          const device = devices.find(({ id }) => id === packet.deviceId);
          if (
            !device ||
            typeof packet.credential !== "string" ||
            !hex.test(packet.credential) ||
            !crypto.timingSafeEqual(
              Buffer.from(device.verifier),
              Buffer.from(hash(packet.credential)),
            )
          ) {
            reject(socket, "authorization");
            return true;
          }
          if (!["controller", "capture"].includes(packet.purpose)) {
            reject(socket, "invalid-request");
            return true;
          }
          if (packet.purpose === "controller") {
            const updated = {
              ...device,
              lastConnected: Date.now(),
              lastEndpoint: socket.remoteAddress,
            };
            try {
              saveDevices(
                devices.map((item) => (item === device ? updated : item)),
              );
            } catch {
              reject(socket, "storage");
              return true;
            }
            if (active) {
              sockets.get(active).reason = "Connection replaced";
              active.destroy();
            }
            active = socket;
          }
          clearTimeout(deadline);
          Object.assign(session, {
            stage: "authenticated",
            deviceId: device.id,
            purpose: packet.purpose,
            token: secret(),
            sessionId: crypto.randomUUID(),
            connectedAt: Date.now(),
          });
          send(socket, "authenticated", {
            token: session.token,
            sessionId: session.sessionId,
          });
          return true;
        }
        if (
          !ticket ||
          ticket.expiresAt <= Date.now() ||
          devices.length >= MAX_DEVICES ||
          !safeName(packet.name)
        ) {
          reject(socket, "pairing-unavailable");
          return true;
        }
        if (
          packet.type === "link.code.start" &&
          wireMessage(packet.startLoginRequest)
        ) {
          if (ticket.attempts >= 8) {
            reject(socket, "code-locked");
            return true;
          }
          ticket.attempts++;
          try {
            const { serverLoginState, loginResponse } = ticket.exchange.start(
              packet.startLoginRequest,
            );
            session.stage = "code";
            session.exchange = {
              invitation: ticket,
              serverLoginState,
              name: packet.name,
            };
            clearTimeout(deadline);
            const remaining = ticket.expiresAt - Date.now();
            deadline = setTimeout(
              () => socket.destroy(),
              Math.max(1, Math.min(12000, remaining)),
            ).unref();
            send(socket, "code.challenge", { loginResponse });
          } catch {
            reject(socket, "invalid-code");
          }
          return true;
        }
        const supplied = packet.ticket;
        if (
          packet.type === "link.pair" &&
          typeof supplied === "string" &&
          hex.test(supplied) &&
          crypto.timingSafeEqual(
            Buffer.from(supplied),
            Buffer.from(ticket.value),
          )
        ) {
          completePairing(socket, ticket, packet.name);
        } else reject(socket, "pairing-unavailable");
        return true;
      },
      permit(packet) {
        if (session.stage !== "authenticated") return false;
        if (session.purpose === "capture")
          return packet?.type === "capture.listen";
        return (
          socket === active &&
          (!packet?.type ||
            (packet.version === 5 &&
              typeof packet.type === "string" &&
              packet.type.startsWith("controller.")))
        );
      },
      sensor() {
        const now = performance.now();
        // Count intervals, using the first reading after a pause as the new baseline.
        if (session.lastSample == null || now - session.lastSample >= 1000) {
          session.sampleStart = now;
          session.samples = 0;
          session.sensorHz = null;
        } else {
          session.samples++;
        }
        if (now - session.sampleStart >= 1000) {
          session.sensorHz = Math.round(
            (session.samples * 1000) / (now - session.sampleStart),
          );
          session.samples = 0;
          session.sampleStart = now;
        }
        session.lastSample = now;
      },
      parseError() {
        session.parseErrors = (session.parseErrors ?? 0) + 1;
      },
      backpressure() {
        session.reason = "Outbound queue limit exceeded";
        session.backpressure = (session.backpressure ?? 0) + 1;
      },
    });
  }

  function authorization(socket) {
    const session = sockets.get(socket);
    if (
      session?.stage === "authenticated" &&
      !socket.destroyed &&
      devices.some(({ id }) => id === session.deviceId)
    )
      return { mode: "network", token: session.token };
    return null;
  }

  function retire(entry) {
    entry.stopDiscovery?.();
    return new Promise((resolve) => entry.server.close(() => resolve()));
  }

  async function updateListeners() {
    if (!settings.enabled || reconfiguring || closed) return;
    const current = generation;
    try {
      identity ??= await loadIdentity(directory);
      if (current !== generation) return;
      if (
        bluetoothEnabled &&
        !bluetooth?.address &&
        Date.now() >= nextBluetoothStart
      ) {
        nextBluetoothStart = Date.now() + 15000;
        bluetooth = await startBluetooth(
          identity,
          connected,
          bluetoothExecutable,
        ).catch(() => null);
        if (current !== generation) return;
      }
      error = null;
      const addresses = interfaces().filter(
        ({ adapter, host, privateAddress = true }) =>
          net.isIPv4(host) &&
          (settings.interfaces.length
            ? settings.interfaces.includes(adapter)
            : privateAddress),
      );
      for (const [host, entry] of listeners) {
        if (addresses.some((address) => address.host === host)) continue;
        listeners.delete(host);
        entry.stop();
        await retire(entry);
      }
      for (const { host, adapter } of addresses) {
        if (current !== generation) return;
        if (listeners.has(host)) continue;
        const server = tls.createServer(
          {
            key: identity.key,
            cert: identity.cert,
            minVersion: "TLSv1.2",
            handshakeTimeout,
          },
          connected,
        );
        const rawSockets = new Set();
        server.on("connection", (socket) => {
          rawSockets.add(socket);
          socket.once("close", () => rawSockets.delete(socket));
        });
        server.maxConnections = 32;
        try {
          await new Promise((resolve, reject) => {
            server.once("error", reject);
            server.listen(port, host, () => {
              server.removeListener("error", reject);
              resolve();
            });
          });
          server.on("error", (failure) => {
            error = failure.code ?? "Listener error";
          });
          const stop = () => {
            for (const socket of rawSockets) socket.destroy();
          };
          if (current !== generation) {
            stop();
            await retire({ server });
            return;
          }
          const listeningPort = server.address().port;
          const entry = { host, port: listeningPort, adapter, server, stop };
          listeners.set(host, entry);
          try {
            entry.stopDiscovery = discovery(
              host,
              listeningPort,
              identity,
              (failure) => {
                discoveryError = failure.code ?? "Multicast unavailable";
              },
            );
          } catch (failure) {
            discoveryError = failure.code ?? "Multicast unavailable";
          }
        } catch (failure) {
          error = `${host}:${port} — ${failure.code ?? "Listener unavailable"}`;
        }
      }
    } catch {
      error = "Unable to load the receiver identity";
    }
  }

  function sweep() {
    if (ticket && ticket.expiresAt <= Date.now()) ticket = null;
    reconcilePromise ??= updateListeners().finally(() => {
      reconcilePromise = null;
    });
    return reconcilePromise;
  }

  function start() {
    try {
      initialize();
    } catch {
      error = "Unable to load receiver settings or paired devices";
      return;
    }
    if (broadcastDiscovery)
      stopBroadcast = listenForPairingDiscovery(
        () =>
          settings.enabled &&
          ticket &&
          ticket.expiresAt > Date.now() &&
          listeners.size &&
          port,
        (failure) => {
          discoveryError = failure.code ?? "Local broadcast unavailable";
        },
      );
    timer = setInterval(sweep, 3_000).unref();
    return sweep();
  }

  function cancelPairing() {
    ticket = null;
  }

  async function stopListeners() {
    generation++;
    cancelPairing();
    await reconcilePromise;
    await bluetooth?.close();
    bluetooth = null;
    nextBluetoothStart = 0;
    const entries = [...listeners.values()];
    listeners.clear();
    for (const entry of entries) entry.stop();
    await Promise.all(entries.map(retire));
  }

  function command(data) {
    const job = commandQueue.then(() => (closed ? null : applyCommand(data)));
    commandQueue = job.catch(() => {});
    return job;
  }

  async function applyCommand(data) {
    switch (data?.action) {
      case "configure": {
        if (
          typeof data.enabled !== "boolean" ||
          !Array.isArray(data.interfaces) ||
          data.interfaces.length > 32 ||
          !data.interfaces.every(
            (item) => typeof item === "string" && item.length <= 128,
          )
        )
          break;
        const next = {
          enabled: data.enabled,
          interfaces: [...new Set(data.interfaces)],
        };
        writeAtomic(directory, "network.json", next);
        settings = next;
        error = discoveryError = null;
        reconfiguring = true;
        try {
          await stopListeners();
        } finally {
          reconfiguring = false;
        }
        await sweep();
        return {};
      }
      case "pair": {
        if (
          (!listeners.size && !bluetooth?.address) ||
          devices.length >= MAX_DEVICES
        )
          break;
        cancelPairing();
        const endpoints = [...listeners.values()]
          .slice(0, 8)
          .map(({ host, port }) => ({ host, port }));
        const value = secret();
        const exchange = await createCodeExchange(identity.fingerprint, value);
        const expiresAt = Date.now() + pairWindow;
        ticket = { value, expiresAt, exchange, attempts: 0 };
        const payload = {
          type: "compasslink.pair",
          version: 2,
          serverId: identity.id,
          serverName: identity.name,
          fingerprint: identity.fingerprint,
          endpoints,
          bluetoothAddress: bluetooth?.address ?? undefined,
          ticket: value,
          expiresAt,
        };
        const image = await QRCode.toBuffer(JSON.stringify(payload), {
          type: "png",
          errorCorrectionLevel: "M",
          scale: 4,
        });
        return {
          png: image.toString("base64"),
          code: exchange.code,
          expiresAt,
        };
      }
      case "cancel":
        cancelPairing();
        return {};
      case "revoke":
      case "rename": {
        const device = devices.find(({ id }) => id === data.id);
        if (!device || (data.action === "rename" && !safeName(data.name)))
          break;
        if (data.action === "rename") {
          saveDevices(
            devices.map((item) =>
              item === device ? { ...item, name: safeName(data.name) } : item,
            ),
          );
        } else {
          saveDevices(devices.filter((item) => item !== device));
          for (const [socket, session] of sockets)
            if (session.deviceId === device.id) {
              session.reason = "Device revoked";
              socket.destroy();
            }
        }
        return {};
      }
      default:
    }
    return null;
  }

  function snapshot() {
    const session = sockets.get(active);
    return {
      ...settings,
      port,
      error,
      discoveryError,
      name: identity?.name ?? os.hostname(),
      id: identity?.id,
      fingerprint: identity?.fingerprint,
      available: interfaces(),
      endpoints: [...listeners.values()].map(({ host, adapter, port }) => ({
        host,
        adapter,
        port,
      })),
      bluetooth: Boolean(bluetooth?.address),
      bluetoothDiagnostics: bluetooth?.diagnostics(),
      expiresAt: ticket?.expiresAt > Date.now() ? ticket.expiresAt : undefined,
      devices: devices.map(({ verifier, ...value }) => value),
      active: session
        ? {
            deviceId: session.deviceId,
            transport: session.transport,
            address: active.remoteAddress,
            receiver: active.localAddress,
            connectedAt: session.connectedAt,
            rttMs: session.rttMs,
            parseErrors: session.parseErrors ?? 0,
            backpressure: session.backpressure ?? 0,
            sensorHz:
              session.lastSample != null &&
              performance.now() - session.lastSample < 1000
                ? session.sensorHz
                : undefined,
            sampleAgeMs:
              session.lastSample == null
                ? null
                : Math.round(performance.now() - session.lastSample),
          }
        : null,
      last,
    };
  }

  async function close() {
    closed = true;
    stopBroadcast?.();
    clearInterval(timer);
    await commandQueue;
    await stopListeners();
  }
  return { start, close, snapshot, command, authorization };
}

module.exports = { createNetworkReceiver };
