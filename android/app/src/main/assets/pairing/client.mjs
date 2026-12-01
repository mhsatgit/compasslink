import { client, ready } from "./opaque.mjs";

window.beginPairingCode = (password, response, state, fingerprint) => {
  window.pairingCodeResult = null;
  ready.then(() => {
    if (!response) return client.startLogin({ password });
    const result = client.finishLogin({
      password,
      loginResponse: response,
      clientLoginState: state,
      identifiers: { server: fingerprint },
      keyStretching: "memory-constrained",
    });
    return result ? { finishLoginRequest: result.finishLoginRequest } : {};
  }).then((value) => { window.pairingCodeResult = value; },
          () => { window.pairingCodeResult = { error: true }; });
  return true;
};
