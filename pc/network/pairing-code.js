const { randomInt } = require("node:crypto");
const opaque = require("@serenity-kit/opaque");

const alphabet =
  "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
const wireMessage = (value) =>
  typeof value === "string" &&
  value.length <= 512 &&
  /^[A-Za-z0-9_+\/=-]+$/.test(value);

function generateCode() {
  for (;;) {
    const code = Array.from(
      { length: 8 },
      () => alphabet[randomInt(alphabet.length)],
    ).join("");
    if (/[A-Z]/.test(code) && /[a-z]/.test(code) && /[0-9]/.test(code))
      return code;
  }
}

async function registerCode(fingerprint, userIdentifier) {
  await opaque.ready;
  const code = generateCode();
  const identifiers = { server: fingerprint };
  const serverSetup = opaque.server.createSetup();
  const start = opaque.client.startRegistration({ password: code });
  const response = opaque.server.createRegistrationResponse({
    serverSetup,
    userIdentifier,
    ...start,
  });
  const { registrationRecord } = opaque.client.finishRegistration({
    ...start,
    ...response,
    password: code,
    identifiers,
    keyStretching: "memory-constrained",
  });
  return { code, serverSetup, registrationRecord, userIdentifier, identifiers };
}

async function openExchange({
  code,
  serverSetup,
  registrationRecord,
  userIdentifier,
  identifiers,
}) {
  await opaque.ready;
  return {
    code,
    start(startLoginRequest) {
      return opaque.server.startLogin({
        serverSetup,
        registrationRecord,
        userIdentifier,
        identifiers,
        startLoginRequest,
      });
    },
    finish(serverLoginState, finishLoginRequest) {
      opaque.server.finishLogin({ serverLoginState, finishLoginRequest });
    },
  };
}

async function createCodeExchange(fingerprint, userIdentifier) {
  return openExchange(await registerCode(fingerprint, userIdentifier));
}

module.exports = {
  createCodeExchange,
  registerCode,
  openExchange,
  wireMessage,
};
