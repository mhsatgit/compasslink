// Stand-in for the child process. No network, storage, input or GUI.
const { createInterface } = require("node:readline");
function send(fields) {
  process.stdout.write(JSON.stringify({ version: 1, ...fields }) + "\n");
}
let enabled = false;
let sequence = 0;
send({ event: "ready", sensorPort: 0 });
const requests = createInterface({ input: process.stdin });
requests.on("line", (line) => {
  const { id, method, args } = JSON.parse(line);
  if (method === "shutdown") {
    requests.close();
    process.stdin.pause();
    return;
  }
  if (method === "poses") enabled = args.enabled;
  if (method === "snapshot" && enabled) {
    for (let i = 0; i < args.samples; i++) {
      const angle = (++sequence * Math.PI) / 360;
      send({
        event: "pose",
        generation: 1,
        sequence,
        receivedAt: Date.now(),
        q: [0, Math.sin(angle), 0, Math.cos(angle)],
      });
    }
    // A delayed frame from a congested pipe must not replace fresh orientation.
    send({
      event: "pose",
      generation: 1,
      sequence: sequence + 1,
      receivedAt: Date.now() - 5000,
      q: [0, 0, 0, 1],
    });
  }
  send({ id, result: {} });
});
