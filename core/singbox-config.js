// sing-box configuration generator (integration interface only).
// The sing-box core itself is an upstream open-source binary that the app
// downloads / bundles separately; no core source lives in this repo.
(function (root, factory) {
  if (typeof module === "object" && module.exports) {
    module.exports = factory(require("./rules.js"));
  } else {
    root.ProxySingBox = factory(root.ProxyRules);
  }
})(typeof self !== "undefined" ? self : this, function (rules) {
  "use strict";

  function transportOf(node) {
    if (!node.transport || node.transport === "tcp") return undefined;
    const t = { type: node.transport };
    if (node.transport === "ws") {
      t.path = node.path || "/";
      if (node.host) t.headers = { Host: node.host };
    }
    if (node.transport === "grpc") t.service_name = node.path || "";
    return t;
  }

  function tlsOf(node) {
    if (!node.tls) return undefined;
    const tls = {
      enabled: true,
      server_name: node.sni || node.server,
      insecure: Boolean(node.insecure),
    };
    if (node.alpn && node.alpn.length) tls.alpn = node.alpn;
    if (node.fingerprint) tls.utls = { enabled: true, fingerprint: node.fingerprint };
    if (node.realityPublicKey) {
      tls.reality = {
        enabled: true,
        public_key: node.realityPublicKey,
        short_id: node.realityShortId || "",
      };
    }
    return tls;
  }

  function outboundOf(node) {
    const base = { tag: node.name, server: node.server, server_port: node.port };
    switch (node.protocol) {
      case "vmess":
        return { type: "vmess", ...base, uuid: node.uuid, alter_id: node.alterId || 0,
          security: node.security || "auto", transport: transportOf(node), tls: tlsOf(node) };
      case "vless":
        return { type: "vless", ...base, uuid: node.uuid, flow: node.flow || undefined,
          transport: transportOf(node), tls: tlsOf(node) };
      case "trojan":
        return { type: "trojan", ...base, password: node.password,
          transport: transportOf(node), tls: tlsOf(node) };
      case "shadowsocks":
        return { type: "shadowsocks", ...base, method: node.method, password: node.password };
      case "hysteria2": {
        const out = { type: "hysteria2", ...base, password: node.password, tls: tlsOf(node) };
        if (node.obfs) out.obfs = { type: node.obfs, password: node.obfsPassword || "" };
        return out;
      }
      case "tuic":
        return { type: "tuic", ...base, uuid: node.uuid, password: node.password,
          congestion_control: node.congestionControl || "bbr",
          udp_relay_mode: node.udpRelayMode || "native", tls: tlsOf(node) };
      default:
        throw new Error(`unsupported protocol: ${node.protocol}`);
    }
  }

  function clean(obj) {
    if (Array.isArray(obj)) return obj.map(clean);
    if (obj && typeof obj === "object") {
      const out = {};
      for (const [k, v] of Object.entries(obj)) {
        if (v !== undefined) out[k] = clean(v);
      }
      return out;
    }
    return obj;
  }

  /**
   * @param {Array} nodes parsed nodes
   * @param {object} opts { mode, selectedName, mixedPort, tun }
   */
  function buildConfig(nodes, opts = {}) {
    if (!nodes.length) throw new Error("no nodes to build config from");
    const mode = opts.mode || "rule";
    const tags = nodes.map((n) => n.name);
    const selected = tags.includes(opts.selectedName) ? opts.selectedName : tags[0];

    const config = {
      log: { level: "info", timestamp: true },
      dns: {
        servers: [
          { tag: "remote", address: "https://1.1.1.1/dns-query", detour: "PROXY" },
          { tag: "local", address: "local", detour: "direct" },
        ],
        rules: [
          { domain_suffix: rules.PUSH_DIRECT_SUFFIXES, server: "local" },
          { domain: rules.PUSH_DIRECT_DOMAINS, server: "local" },
        ],
        final: mode === "direct" ? "local" : "remote",
        strategy: "prefer_ipv4",
      },
      inbounds: [
        { type: "mixed", tag: "mixed-in", listen: "127.0.0.1",
          listen_port: opts.mixedPort || 2080 },
      ],
      outbounds: [
        {
          type: "selector", tag: "PROXY",
          outbounds: ["AUTO", ...tags],
          default: selected,
          // Notification fix #2: switching nodes must not kill existing
          // connections (Telegram long connection survives a switch).
          interrupt_exist_connections: false,
        },
        {
          type: "urltest", tag: "AUTO", outbounds: tags,
          url: "https://www.gstatic.com/generate_204",
          interval: "3m",
          // Notification fix #3: tolerance stops node flapping.
          tolerance: 50,
          interrupt_exist_connections: false,
        },
        ...nodes.map(outboundOf),
        { type: "direct", tag: "direct" },
        { type: "block", tag: "block" },
        { type: "dns", tag: "dns-out" },
      ],
      route: {
        rules: [
          { protocol: "dns", outbound: "dns-out" },
          ...rules.buildRouteRules(mode),
        ],
        final: mode === "direct" ? "direct" : "PROXY",
        auto_detect_interface: true,
      },
      experimental: {
        cache_file: { enabled: true },
        clash_api: { external_controller: "127.0.0.1:9090" },
      },
    };

    if (opts.tun) {
      config.inbounds.unshift({
        type: "tun", tag: "tun-in",
        address: ["172.19.0.1/30", "fdfe:dcba:9876::1/126"],
        auto_route: true, strict_route: true, stack: "mixed",
        sniff: true,
      });
    }
    return clean(config);
  }

  return { buildConfig, outboundOf };
});
