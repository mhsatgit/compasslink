const multicastDns = require("multicast-dns");
const dgram = require("node:dgram");

const SERVICE = "_compasslink._tcp.local";

function advertise(address, port, identity, onError) {
  const label = identity.id;
  const instance = `${label}.${SERVICE}`;
  const host = `compasslink-${label}.local`;
  const dns = multicastDns({
    interface: address,
    bind: "0.0.0.0",
    loopback: false,
  });
  const records = [
    { name: SERVICE, type: "PTR", ttl: 120, data: instance },
    {
      name: instance,
      type: "SRV",
      ttl: 120,
      flush: true,
      data: { target: host, port },
    },
    {
      name: instance,
      type: "TXT",
      ttl: 120,
      flush: true,
      data: [
        "id=" + identity.id,
        "name=" + identity.name,
        "version=1",
        "controller=5",
        "app=1.0.0",
        "pairing=dashboard",
      ],
    },
    { name: host, type: "A", ttl: 120, flush: true, data: address },
  ];
  let closed = false;
  dns.on("error", onError);
  dns.on("warning", onError);
  dns.on("query", (packet, peer) => {
    if (closed || !Array.isArray(packet.questions)) return;
    const answers = records.filter((record) =>
      packet.questions.some(
        (question) =>
          question.name.toLowerCase().replace(/\.$/, "") === record.name &&
          [record.type, "ANY"].includes(question.type),
      ),
    );
    if (!answers.length) return;
    const additionals = records.filter(
      (record) => !answers.includes(record) && record.type !== "PTR",
    );
    const unicast = peer.port !== 5353;
    dns.respond(
      {
        id: unicast ? packet.id : 0,
        questions: unicast ? packet.questions : [],
        answers,
        additionals,
      },
      unicast ? peer : undefined,
      (error) => {
        if (error && !closed) onError(error);
      },
    );
  });
  const announce = () =>
    dns.respond({ answers: records }, (error) => {
      if (error && !closed) onError(error);
    });
  dns.once("ready", () => {
    if (!closed) announce();
  });
  const timer = setInterval(announce, 60_000).unref();
  return () => {
    closed = true;
    clearInterval(timer);
    const timeout = setTimeout(() => dns.destroy(), 250).unref();
    dns.respond(
      { answers: records.map((record) => ({ ...record, ttl: 0 })) },
      () => {
        clearTimeout(timeout);
        dns.destroy();
      },
    );
  };
}

function listenForPairingDiscovery(endpoint, onError) {
  const socket = dgram.createSocket({ type: "udp4", reuseAddr: true });
  socket.on("error", onError);
  socket.on("message", (message, peer) => {
    // Discovery returns a port to the local sender. Authentication happens over TLS.
    const query = /^CLINK2 ([a-f0-9]{24})$/.exec(message.toString("ascii"));
    if (
      !query ||
      !/^(10\.|172\.(1[6-9]|2\d|3[01])\.|192\.168\.|169\.254\.)/.test(
        peer.address,
      )
    )
      return;
    const port = endpoint();
    if (port)
      socket.send(
        `CLINK2 ${query[1]} ${port}`,
        peer.port,
        peer.address,
        () => {},
      );
  });
  socket.bind(8766, "0.0.0.0");
  return () => {
    try {
      socket.close();
    } catch (error) {
      if (error.code !== "ERR_SOCKET_DGRAM_NOT_RUNNING") throw error;
    }
  };
}

module.exports = { advertise, listenForPairingDiscovery };
