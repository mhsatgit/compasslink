const relative = (type) => type === "POINTER" || type === "WHEEL";
const targetOf = ({ type, target }) => `${type}:${target}`;
const largest = (values, target, value) => {
  if (Math.abs(value) > Math.abs(values.get(target) ?? 0))
    values.set(target, value);
};

function validGyroscopeReport(packet) {
  if (packet.active === false)
    return !Object.hasOwn(packet, "levels") && !Object.hasOwn(packet, "travel");
  return (
    packet.active === true &&
    Array.isArray(packet.levels) &&
    packet.levels.length === 3 &&
    packet.levels.every((v) => Number.isFinite(v) && Math.abs(v) <= 1) &&
    Array.isArray(packet.travel) &&
    packet.travel.length === 6 &&
    packet.travel.every((v) => Number.isFinite(v) && v >= 0 && v <= 0.2)
  );
}

function gyroscopeOutputs(gyro, levels, travel, held) {
  const digital = new Map();
  const analog = new Map();
  const deltas = new Map();
  const claims = new Set();
  for (const [index, axis] of gyro.axes.entries()) {
    const level = levels[index];
    // Directions of the same rotational axis may contribute opposite travel during one report.
    const axisDeltas = new Map();
    for (const [direction, routes] of axis.directions.entries()) {
      const magnitude = Math.max(0, direction === 0 ? level : -level);
      const distance = travel[index * 2 + direction];
      const directionDeltas = new Map();
      for (const [route, { binding, sign }] of routes.entries()) {
        const slot = `gyro-${index}-${direction}-${route}`;
        if (relative(binding.type)) {
          const target = targetOf(binding);
          if (magnitude > 0 || distance > 0) claims.add(target);
          largest(directionDeltas, target, distance * sign);
        } else if (binding.type === "GAMEPAD_AXIS") {
          largest(analog, binding.target, magnitude * sign);
        } else {
          const down = held.has(`${gyro.id}:${slot}`)
            ? magnitude > axis.release
            : magnitude >= axis.engage;
          digital.set(slot, { binding, down });
        }
      }
      for (const [target, value] of directionDeltas)
        axisDeltas.set(target, (axisDeltas.get(target) ?? 0) + value);
    }
    for (const [target, value] of axisDeltas) largest(deltas, target, value);
  }
  return { digital, analog, deltas, claims };
}

function relativeGyroscopeCommands(gyro, state, sessions, deltas) {
  const steps = {};
  const scales = { "POINTER:X": 1200, "POINTER:Y": 1200, "WHEEL:VERTICAL": 16 };
  for (const [target, scale] of Object.entries(scales)) {
    // Profile order is stable. A higher-priority gyro only takes over while commanding this output.
    const winner = [...sessions].find(([, value]) =>
      value.claims.has(target),
    )?.[0];
    if (winner !== gyro.id && winner !== undefined) {
      state.remainders.delete(target);
      continue;
    }
    const total =
      (state.remainders.get(target) ?? 0) + (deltas.get(target) ?? 0) * scale;
    const count = Math.trunc(total);
    state.remainders.set(target, total - count);
    if (count) steps[target] = count;
  }
  return {
    dx: steps["POINTER:X"] ?? 0,
    dy: steps["POINTER:Y"] ?? 0,
    ticks: steps["WHEEL:VERTICAL"] ?? 0,
  };
}

module.exports = {
  validGyroscopeReport,
  gyroscopeOutputs,
  relativeGyroscopeCommands,
};
