const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const crypto = require("node:crypto");
const { promisify } = require("node:util");
const forge = require("node-forge");
const generateKeyPair = promisify(crypto.generateKeyPair);

const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const hex = /^[a-f0-9]{64}$/;
const secret = () => crypto.randomBytes(32).toString("hex");
const hash = (value) => crypto.createHash("sha256").update(value).digest("hex");
const dataDirectory = () =>
  process.env.LOCALAPPDATA
    ? path.join(process.env.LOCALAPPDATA, "CompassLink")
    : path.join(os.homedir(), ".local", "share", "CompassLink");

function writeAtomic(directory, filename, data, createOnly = false) {
  fs.mkdirSync(directory, { recursive: true, mode: 0o700 });
  const target = path.join(directory, filename);
  const temporary = `${target}.${crypto.randomUUID()}.tmp`;
  try {
    const handle = fs.openSync(temporary, "wx", 0o600);
    try {
      fs.writeFileSync(handle, JSON.stringify(data));
      fs.fsyncSync(handle);
    } finally {
      fs.closeSync(handle);
    }
    if (createOnly) fs.linkSync(temporary, target);
    else fs.renameSync(temporary, target);
  } finally {
    fs.rmSync(temporary, { force: true });
  }
}

// Private temporary file, flush, then atomically replace the destination.
// The caller serializes edits to the same file.
async function writeAtomicAsync(directory, filename, data) {
  await fs.promises.mkdir(directory, { recursive: true, mode: 0o700 });
  const target = path.join(directory, filename);
  const temporary = `${target}.${crypto.randomUUID()}.tmp`;
  const handle = await fs.promises.open(temporary, "wx", 0o600);
  try {
    try {
      await handle.writeFile(JSON.stringify(data));
      await handle.sync();
    } finally {
      await handle.close();
    }
    await fs.promises.rename(temporary, target);
  } catch (error) {
    await fs.promises.rm(temporary, { force: true });
    throw error;
  }
}

function read(directory, filename, fallback) {
  try {
    return JSON.parse(fs.readFileSync(path.join(directory, filename), "utf8"));
  } catch (error) {
    if (error.code === "ENOENT") return fallback;
    throw error;
  }
}

async function loadIdentity(directory) {
  const filename = "identity.json";
  let identity = read(directory, filename, null);
  if (identity === null) {
    const { publicKey, privateKey } = await generateKeyPair("rsa", {
      modulusLength: 2048,
      publicKeyEncoding: { format: "pem", type: "spki" },
      privateKeyEncoding: { format: "pem", type: "pkcs8" },
    });
    const cert = forge.pki.createCertificate();
    cert.publicKey = forge.pki.publicKeyFromPem(publicKey);
    cert.serialNumber = "01" + crypto.randomBytes(15).toString("hex");
    cert.validity.notBefore = new Date(Date.now() - 86400_000);
    cert.validity.notAfter = new Date(Date.now() + 3650 * 86400_000);
    const subject = [{ name: "commonName", value: "CompassLink Receiver" }];
    cert.setSubject(subject);
    cert.setIssuer(subject);
    cert.setExtensions([
      { name: "basicConstraints", cA: false },
      { name: "keyUsage", digitalSignature: true, keyEncipherment: true },
      { name: "extKeyUsage", serverAuth: true },
    ]);
    cert.sign(
      forge.pki.privateKeyFromPem(privateKey),
      forge.md.sha256.create(),
    );
    identity = {
      id: crypto.randomUUID(),
      key: privateKey,
      cert: forge.pki.certificateToPem(cert),
    };
    try {
      writeAtomic(directory, filename, identity, true);
    } catch (error) {
      if (error.code !== "EEXIST") throw error;
      identity = read(directory, filename, null);
    }
  }
  if (!uuid.test(identity?.id)) throw new Error("Invalid receiver identity");
  const cert = new crypto.X509Certificate(identity.cert);
  if (!cert.checkPrivateKey(crypto.createPrivateKey(identity.key)))
    throw new Error("Receiver certificate and key do not match");
  return {
    ...identity,
    name:
      os
        .hostname()
        .replace(/[\p{Cc}\p{Cf}]/gu, "")
        .trim()
        .slice(0, 63) || "CompassLink PC",
    fingerprint: hash(cert.publicKey.export({ type: "spki", format: "der" })),
  };
}

module.exports = {
  dataDirectory,
  loadIdentity,
  read,
  writeAtomic,
  writeAtomicAsync,
  secret,
  hash,
  uuid,
  hex,
};
