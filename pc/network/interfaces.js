const os = require("node:os");

function localInterfaces() {
  return Object.entries(os.networkInterfaces()).flatMap(
    ([adapter, addresses]) =>
      addresses
        .filter(
          ({ family, internal, address }) =>
            ["IPv4", 4].includes(family) &&
            !internal &&
            Number(address.split(".")[0]) > 0 &&
            Number(address.split(".")[0]) < 224,
        )
        .map(({ address: host }) => ({
          adapter,
          host,
          privateAddress:
            /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.)/.test(
              host,
            ),
        })),
  );
}

module.exports = { localInterfaces };
