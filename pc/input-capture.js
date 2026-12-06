const { timingSafeEqual } = require("node:crypto");
const { parseBinding } = require("./controller-profile");

const OFFER_WINDOW_MS = 45_000;
const validCode = (code) =>
  typeof code === "string" && /^[0-9A-F]{8}$/.test(code);

function createInputCapture(readAuthorization) {
  let offer;

  function authorized(socket, token, mode) {
    const grant = readAuthorization(socket);
    return (
      grant?.mode === mode &&
      typeof grant.token === "string" &&
      /^[0-9a-f]{64}$/.test(grant.token) &&
      typeof token === "string" &&
      /^[0-9a-f]{64}$/.test(token) &&
      timingSafeEqual(Buffer.from(grant.token), Buffer.from(token))
    );
  }

  function offerCapture(socket, packet) {
    if (
      packet.version !== 1 ||
      !validCode(packet.code) ||
      !["usb", "wireless", "network"].includes(packet.mode) ||
      !authorized(socket, packet.token, packet.mode)
    ) {
      socket.end('{"type":"capture.unavailable"}\n');
      return;
    }
    const previous = offer;
    const current = {
      socket,
      code: packet.code,
      token: packet.token,
      mode: packet.mode,
      expiresAt: Date.now() + OFFER_WINDOW_MS,
      attempts: 0,
    };
    offer = current;
    previous?.socket.end('{"type":"capture.unavailable"}\n');
    socket.once("close", () => {
      if (offer === current) offer = undefined;
    });
    socket.setTimeout(OFFER_WINDOW_MS);
    socket.write('{"type":"capture.ready"}\n');
  }

  function deliver(data) {
    const binding = parseBinding(data?.binding, "hold");
    if (!validCode(data?.code) || !binding) {
      return "invalid";
    }
    const current = offer;
    if (
      !current ||
      current.attempts++ >= 12 ||
      current.code !== data.code ||
      current.expiresAt <= Date.now() ||
      current.socket.destroyed ||
      !authorized(current.socket, current.token, current.mode)
    ) {
      return "unavailable";
    }
    offer = undefined;
    current.socket.end(
      JSON.stringify({ type: "capture.binding", binding }) + "\n",
    );
    return "accepted";
  }

  return { offerCapture, deliver };
}

module.exports = { createInputCapture };
