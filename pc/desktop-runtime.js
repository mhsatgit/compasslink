const path = require("node:path");
const { createLocalReceiver } = require("./server");
const { serveDesktop } = require("./desktop-ipc");
const { WindowsInput } = require("./windows-input");
const { WindowsGamepad } = require("./gamepad/windows-gamepad");

const native = path.join(__dirname, "..", "native");
const app = createLocalReceiver({
  engine: new WindowsInput({ binary: path.join(native, "InputEngine.exe") }),
  gamepad: new WindowsGamepad({
    helperInstruction: 'Choose "Enable Virtual USB" in CompassLink Settings',
    driverInstruction: 'Choose "Repair driver" in CompassLink Settings.',
  }),
  network: {
    bluetoothExecutable: path.join(native, "Bluetooth", "BluetoothHost.exe"),
  },
});

for (const signal of ["SIGINT", "SIGTERM"])
  process.once(signal, () => process.stdin.destroy());
process.stdout.on("error", () => process.stdin.destroy());

void serveDesktop(app, process.stdin, process.stdout).catch((error) => {
  console.error(error.message);
  process.exitCode = 1;
});
