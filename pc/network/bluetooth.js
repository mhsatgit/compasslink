const { spawn } = require("node:child_process");
const { existsSync } = require("node:fs");
const path = require("node:path");
const readline = require("node:readline");
const tls = require("node:tls");

const loopback = "127.0.0.1";
const install = path.join(
  __dirname,
  "../../.tools/bluetooth-host/BluetoothHost.exe",
);

async function startBluetooth(identity, connected, executable = install) {
  if (process.platform !== "win32" || !existsSync(executable)) return null;
  const sockets = new Set();
  let accepted = 0;
  let rejected = 0;
  const server = tls.createServer(
    {
      key: identity.key,
      cert: identity.cert,
      minVersion: "TLSv1.2",
      handshakeTimeout: 5000,
    },
    (socket) => connected(socket, "bluetooth"),
  );
  server.maxConnections = 8;
  server.on("connection", (socket) => {
    accepted++;
    sockets.add(socket);
    socket.once("close", () => sockets.delete(socket));
  });
  server.on("tlsClientError", () => {
    rejected++;
  });
  await new Promise((resolve, reject) => {
    server.once("error", reject);
    server.listen(0, loopback, resolve);
  });
  const child = spawn(executable, [String(server.address().port)], {
    stdio: ["pipe", "pipe", "ignore"],
    windowsHide: true,
  });
  child.stdin.on("error", () => {});
  const lines = readline.createInterface({ input: child.stdout });
  let closing;
  function close() {
    return (closing ??= new Promise((resolve) => {
      child.stdin.end("stop\n");
      if (child.exitCode === null) child.kill();
      lines.close();
      server.close(resolve);
      for (const socket of sockets) socket.destroy();
    }));
  }
  const address = await new Promise((resolve) => {
    const timer = setTimeout(() => resolve(null), 4000);
    const stop = () => {
      clearTimeout(timer);
      resolve(null);
    };
    child.once("error", stop);
    child.once("exit", stop);
    lines.once("line", (line) => {
      clearTimeout(timer);
      resolve(
        /^ready ((?:[A-F0-9]{2}:){5}[A-F0-9]{2})$/.exec(line)?.[1] ?? null,
      );
    });
  });
  if (!address) {
    await close();
    return null;
  }
  const host = { address, close, diagnostics: () => ({ accepted, rejected }) };
  child.once("exit", () => {
    host.address = null;
    void close();
  });
  return host;
}

module.exports = { startBluetooth };
