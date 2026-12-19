const scales = Object.entries({
  "POINTER:X": 1200,
  "POINTER:Y": 1200,
  "WHEEL:VERTICAL": 16,
});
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
    let axisDeltas;
    for (const [direction, routes] of axis.directions.entries()) {
      const magnitude = Math.max(0, direction === 0 ? level : -level);
      const distance = travel[index * 2 + direction];
      let directionDeltas;
      for (const {
        binding,
        sign,
        slot,
        owner,
        relativeTarget: target,
      } of routes) {
        if (target) {
          if (magnitude > 0 || distance > 0) claims.add(target);
          if (distance)
            largest((directionDeltas ??= new Map()), target, distance * sign);
        } else if (binding.type === "GAMEPAD_AXIS") {
          largest(analog, binding.target, magnitude * sign);
        } else {
          const down = held.has(owner)
            ? magnitude > axis.release
            : magnitude >= axis.engage;
          digital.set(slot, { binding, down });
        }
      }
      if (!directionDeltas) continue;
      axisDeltas ??= new Map();
      for (const [target, value] of directionDeltas)
        axisDeltas.set(target, (axisDeltas.get(target) ?? 0) + value);
    }
    if (axisDeltas)
      for (const [target, value] of axisDeltas) largest(deltas, target, value);
  }
  return { digital, analog, deltas, claims };
}

function relativeGyroscopeCommands(gyro, state, priority, sessions, deltas) {
  const steps = {};
  for (const [target, scale] of scales) {
    // Profile order is stable. A higher-priority gyro only takes over while commanding this output.
    let winner;
    for (const id of priority.keys()) {
      if (sessions.get(id)?.claims.has(target)) {
        winner = id;
        break;
      }
    }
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
