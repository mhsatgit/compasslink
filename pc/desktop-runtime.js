const path = require("node:path");
const readline = require("node:readline");
const { createLocalReceiver } = require("./server");
const { WindowsInput } = require("./windows-input");
const { WindowsGamepad } = require("./gamepad/windows-gamepad");

const native = path.join(__dirname, "..", "native");
const engine = new WindowsInput({
  binary: path.join(native, "InputEngine.exe"),
});
const gamepad = new WindowsGamepad({
  helperInstruction:
    'Choose "Start virtual USB input" in the CompassLink window',
});
const app = createLocalReceiver({
  engine,
  gamepad,
  network: {
    bluetoothExecutable: path.join(native, "Bluetooth", "BluetoothHost.exe"),
  },
});
const input = readline.createInterface({ input: process.stdin });
let stopping = false;
let timer;

function report(type, ...fields) {
  process.stdout.write(
    [
      type,
      ...fields.map((value) => String(value).replace(/[\r\n\t]/g, " ")),
    ].join("\t") + "\n",
  );
}

const start = app.start();
async function stop() {
  if (stopping) return;
  stopping = true;
  clearInterval(timer);
  input.close();
  process.stdin.pause();
  await start.catch(() => {});
  await app.close();
}

function requestStop() {
  void stop().catch((error) => {
    report("error", error.message);
    process.exitCode = 1;
  });
}

input.on("line", (line) => {
  if (line === "stop") requestStop();
});
input.on("close", requestStop);
for (const signal of ["SIGINT", "SIGTERM"]) process.once(signal, requestStop);

void start.then(
  ({ httpPort }) => {
    if (stopping) return;
    report("ready", httpPort);
    let previous = "";
    const update = () => {
      const { active, enabled, endpoints, bluetooth, error } =
        app.devices.snapshot();
      const connection = active
        ? `Phone connected over ${active.transport === "bluetooth" ? "Bluetooth" : "the local network"}.`
        : error ||
          (!enabled
            ? "Local connections are disabled in the dashboard."
            : endpoints.length || bluetooth
              ? "Ready to pair or reconnect a phone."
              : "No usable network or Bluetooth adapter is available.");
      const usb =
        gamepad.installed === true
          ? "Virtual USB input is available."
          : gamepad.installed === false
            ? "The signed USB/IP driver is required for virtual USB input."
            : "Software keyboard and mouse are available when a controller connects.";
      const status = `${connection}\t${engine.ready ? usb : engine.message}`;
      if (previous !== status) {
        previous = status;
        report("status", connection, engine.ready ? usb : engine.message);
      }
    };
    update();
    timer = setInterval(update, 750);
  },
  (error) => {
    report(
      "error",
      error.code === "EADDRINUSE"
        ? `Port ${error.port} is already in use. Close the other receiver or application, then restart CompassLink.`
        : error.message,
    );
    process.exitCode = 1;
    requestStop();
  },
);
