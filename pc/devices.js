const byId = (id) => document.getElementById(id);
const area = byId("devices-panel");
const pairPanel = byId("pair-panel");
const qr = byId("pair-qr");
const settings = byId("receiver-interfaces");
const configure = byId("receiver-configure");
const pair = byId("receiver-pair");
let state;
let busy = false;
let qrUrl;
let qrExpiry;
let initialPairing = false;

function text(id, value) {
  const node = byId(id);
  if (node.textContent !== value) node.textContent = value;
}

function button(label, action) {
  const node = document.createElement("button");
  node.type = "button";
  node.className = "mode-button";
  node.textContent = label;
  node.addEventListener("click", action);
  return node;
}

function renderList(id, items, render) {
  const list = byId(id);
  const signature = JSON.stringify(items);
  if (list.dataset.signature === signature) return;
  const focused = list.contains(document.activeElement)
    ? document.activeElement.dataset.key
    : null;
  list.dataset.signature = signature;
  list.replaceChildren(...items.map(render));
  if (focused)
    (
      [...list.querySelectorAll("button")].find(
        (item) => item.dataset.key === focused,
      ) ?? pair
    ).focus();
}

function row(label, description, id, actions = []) {
  const container = document.createElement("li");
  const body = document.createElement("div");
  const title = document.createElement("strong");
  title.textContent = label;
  const detail = document.createElement("div");
  detail.className = "hint";
  detail.textContent = description;
  body.append(title, detail);
  container.append(body);
  for (const [verb, action] of actions) {
    const control = button(verb, action);
    control.dataset.key = `${id}:${verb}`;
    control.setAttribute("aria-label", `${verb} ${label}`);
    container.append(control);
  }
  return container;
}

function hideQr() {
  if (qrUrl) URL.revokeObjectURL(qrUrl);
  qrUrl = undefined;
  qrExpiry = undefined;
  qr.removeAttribute("src");
  text("pair-code", "");
  pairPanel.hidden = true;
}

function render(data) {
  state = data;
  area.removeAttribute("aria-busy");
  const listening = data.endpoints.length > 0 || data.bluetooth;
  text("receiver-name", data.name);
  text(
    "receiver-status",
    data.error ||
      (listening
        ? "Ready for local connections"
        : data.enabled
          ? "Waiting for a local IPv4 address"
          : "Local connections are off"),
  );
  configure.textContent = data.enabled
    ? "Turn off local connections"
    : "Enable local connections";
  configure.disabled = busy;
  pair.disabled = busy || !listening;
  byId("receiver-apply").disabled = busy || !data.enabled;
  byId("receiver-cancel").disabled = busy;
  text(
    "receiver-addresses",
    data.endpoints
      .map(({ host, port, adapter }) => `${host}:${port} (${adapter})`)
      .join(" · ") || `Secure port ${data.port}`,
  );
  text(
    "receiver-discovery",
    data.discoveryError
      ? `Discovery issue: ${data.discoveryError}. Try scanning the QR code.`
      : "",
  );
  if (
    !pairPanel.hidden &&
    (!data.expiresAt || Date.now() >= qrExpiry || data.expiresAt !== qrExpiry)
  )
    hideQr();
  if (qrExpiry)
    text(
      "pair-expiry",
      `Closes in ${Math.max(0, Math.ceil((qrExpiry - Date.now()) / 1000))} s`,
    );
  const names = [
    ...new Set([
      ...data.available.map(({ adapter }) => adapter),
      ...data.interfaces,
    ]),
  ];
  const signature = JSON.stringify([names, data.interfaces]);
  if (settings.dataset.signature !== signature) {
    settings.dataset.signature = signature;
    settings.replaceChildren(
      ...names.map((name) => {
        const label = document.createElement("label");
        const check = document.createElement("input");
        check.type = "checkbox";
        check.value = name;
        check.checked = data.interfaces.includes(name);
        label.append(check, document.createTextNode(name));
        return label;
      }),
    );
  }

  const active = data.active;
  const activeDevice = data.devices.find(({ id }) => id === active?.deviceId);
  text(
    "receiver-active",
    active
      ? `${activeDevice?.name ?? "Phone"} connected · ${active.transport === "bluetooth" ? "Bluetooth" : "Local network"}`
      : data.last
        ? `${data.last.reason} · ${new Date(data.last.disconnectedAt).toLocaleString()}`
        : "No phone connected",
  );
  text(
    "receiver-diagnostics",
    active
      ? [
          `TLS authenticated at ${active.receiver}`,
          `Session ${Math.floor((Date.now() - active.connectedAt) / 1000)} s`,
          active.rttMs == null ? "Measuring RTT" : `RTT ${active.rttMs} ms`,
          active.sensorHz == null
            ? null
            : `Rotation samples ${active.sensorHz} Hz`,
          active.sampleAgeMs == null
            ? null
            : `Last rotation sample ${active.sampleAgeMs} ms ago`,
          `${active.parseErrors} parse errors`,
          `${active.backpressure} outbound queue limit events`,
        ]
          .filter(Boolean)
          .join(" · ")
      : "Available when a phone connects",
  );
  text("receiver-paired-empty", data.devices.length ? "" : "No paired phones");
  renderList(
    "receiver-paired",
    data.devices.map((device) => ({
      ...device,
      connected: device.id === active?.deviceId,
    })),
    ({ id, name, connected, lastConnected }) =>
      row(
        name,
        connected
          ? "Connected"
          : lastConnected
            ? `Last connected ${new Date(lastConnected).toLocaleString()}`
            : "Paired",
        id,
        [
          [
            "Rename",
            () => {
              const next = window.prompt("Phone name", name)?.trim();
              if (next && next !== name)
                void command({ action: "rename", id, name: next });
            },
          ],
          [
            "Revoke",
            () => {
              if (window.confirm(`Revoke access for ${name}?`))
                void command({ action: "revoke", id });
            },
          ],
        ],
      ),
  );
}

async function refresh() {
  const response = await fetch("/api/devices", { cache: "no-store" });
  if (!response.ok) throw new Error("Local receiver management is unavailable");
  const data = await response.json();
  if (!busy) render(data);
}

async function command(data) {
  if (!state || busy) return;
  busy = true;
  render(state);
  text("receiver-feedback", "");
  try {
    const response = await fetch("/api/devices", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-CompassLink-CSRF": state.csrf,
      },
      body: JSON.stringify(data),
    });
    const result = await response.json();
    if (!response.ok) throw new Error(result.error || "Action unavailable");
    if (result.qr) {
      hideQr();
      qrUrl = URL.createObjectURL(
        new Blob([result.qr], { type: "image/svg+xml" }),
      );
      qrExpiry = result.expiresAt;
      qr.src = qrUrl;
      text("pair-code", result.code);
      pairPanel.hidden = false;
    }
    if (data.action === "cancel") {
      hideQr();
    }
    const feedback = {
      revoke: "Phone access revoked.",
      rename: "Phone renamed.",
      cancel: "Pairing closed.",
    };
    if (feedback[data.action]) text("receiver-feedback", feedback[data.action]);
  } catch (error) {
    text("receiver-feedback", error.message);
  } finally {
    busy = false;
    try {
      await refresh();
    } catch {
      render(state);
    }
    if (data.action === "pair" && !pairPanel.hidden)
      byId("receiver-cancel").focus();
    if (data.action === "cancel" && pairPanel.hidden) pair.focus();
  }
}

const selectedInterfaces = () =>
  [...settings.querySelectorAll("input:checked")].map((input) => input.value);
configure.addEventListener("click", () =>
  command({
    action: "configure",
    enabled: !state.enabled,
    interfaces: selectedInterfaces(),
  }),
);
byId("receiver-apply").addEventListener("click", () =>
  command({
    action: "configure",
    enabled: true,
    interfaces: selectedInterfaces(),
  }),
);
pair.addEventListener("click", () => command({ action: "pair" }));
byId("receiver-cancel").addEventListener("click", () =>
  command({ action: "cancel" }),
);

async function poll() {
  try {
    if (!busy) await refresh();
    if (
      state &&
      !initialPairing &&
      !busy &&
      (state.endpoints.length || state.bluetooth)
    ) {
      initialPairing = true;
      if (!state.devices.length && !document.hidden)
        await command({ action: "pair" });
    }
  } catch {
    area.removeAttribute("aria-busy");
    text("receiver-status", "Local receiver management is unavailable");
  } finally {
    window.setTimeout(poll, document.hidden ? 4000 : 1000);
  }
}
void poll();
