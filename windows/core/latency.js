// Node latency test interface.
// Default implementation: TCP connect timing (Node/Electron main process).
// The renderer / Android side can inject their own probe function.
(function (root, factory) {
  if (typeof module === "object" && module.exports) module.exports = factory();
  else root.ProxyLatency = factory();
})(typeof self !== "undefined" ? self : this, function () {
  "use strict";

  function tcpProbe(node, timeoutMs = 3000) {
    return new Promise((resolve) => {
      let net;
      try { net = require("net"); } catch { resolve(null); return; }
      const started = Date.now();
      const socket = net.connect({ host: node.server, port: node.port });
      const done = (value) => { socket.destroy(); resolve(value); };
      socket.setTimeout(timeoutMs);
      socket.once("connect", () => done(Date.now() - started));
      socket.once("timeout", () => done(null));
      socket.once("error", () => done(null));
    });
  }

  async function testNodes(nodes, probe = tcpProbe, concurrency = 8) {
    const queue = [...nodes];
    const results = new Map();
    async function worker() {
      while (queue.length) {
        const node = queue.shift();
        const ms = await probe(node);
        node.latencyMs = ms;
        results.set(node.id, ms);
      }
    }
    await Promise.all(
      Array.from({ length: Math.min(concurrency, nodes.length) }, worker)
    );
    return results;
  }

  return { tcpProbe, testNodes };
});
