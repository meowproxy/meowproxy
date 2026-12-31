// sing-box configuration generator (integration interface only).
// The sing-box core itself is an upstream open-source binary that the app
// downloads / bundles separately; no core source lives in this repo.
// Targets sing-box v1.15.0-beta.3 config format (beta core: SSTP
// support landed in 1.15; treat core behaviour as beta-grade):
//  - DNS servers use {type, server} instead of the legacy `address` URI
//  - route.default_domain_resolver replaces outbound DNS rule items
//  - sniff / hijack-dns are route rule actions; the legacy `dns` and
//    `block` special outbounds were removed in 1.13 and are not emitted
//  - tun inbound no longer carries the legacy `sniff` field
(function (root, factory) {
  if (typeof module === "object" && module.exports) {
    module.exports = factory(require("./rules.js"));
  } else {
    root.ProxySingBox = factory(root.ProxyRules);
  }
})(typeof self !== "undefined" ? self : this, function (rules) {
  "use strict";

  const RESERVED_TAGS = new Set([
    "PROXY", "AUTO", "direct", "block", "dns-out", "remote", "local",
    "mixed-in", "tun-in",
  ]);

  // Node names in a subscription are not guaranteed unique (and may even
  // collide with our own tags). sing-box requires unique outbound tags,
  // so duplicates get a " (2)", " (3)", ... suffix. Returns one tag per
  // node, in node order; node.name itself is left untouched for display.
  function uniqueTags(nodes) {
    const used = new Set(RESERVED_TAGS);
    return nodes.map((node) => {
      const base = String(node.name || `${node.protocol} ${node.server}:${node.port}`);
      let tag = base;
      for (let n = 2; used.has(tag); n++) tag = `${base} (${n})`;
      used.add(tag);
      return tag;
    });
  }

  function transportOf(node) {
    const kind = String(node.transport || "tcp").toLowerCase();
    if (!kind || kind === "tcp") return undefined;
    if (kind === "ws") {
      const t = { type: "ws", path: node.path || "/" };
      if (node.host) t.headers = { Host: node.host };
      return t;
    }
    if (kind === "grpc") {
      return { type: "grpc", service_name: node.path || "" };
    }
    if (kind === "h2" || kind === "http") {
      const t = { type: "http", path: node.path || "/" };
      if (node.host) t.host = [node.host];
      return t;
    }
    if (kind === "httpupgrade") {
      const t = { type: "httpupgrade", path: node.path || "/" };
      if (node.host) t.host = node.host;
      return t;
    }
    return undefined;
  }

  function tlsOf(node) {
    if (!node.tls) return undefined;
    const tls = {
      enabled: true,
      insecure: Boolean(node.insecure),
    };
    if (node.disableSni) tls.disable_sni = true;
    else tls.server_name = node.sni || node.server;
    if (node.alpn && node.alpn.length) tls.alpn = node.alpn;
    // Reality requires uTLS in sing-box; default to chrome when the
    // subscription did not name a fingerprint.
    const fingerprint = node.fingerprint || (node.realityPublicKey ? "chrome" : "");
    if (fingerprint) tls.utls = { enabled: true, fingerprint };
    if (node.realityPublicKey) {
      tls.reality = {
        enabled: true,
        public_key: node.realityPublicKey,
        short_id: node.realityShortId || "",
      };
    }
    return tls;
  }

  function outboundOf(node, tag) {
    const base = {
      tag: tag || node.name,
      server: node.server,
      server_port: node.port,
    };
    switch (node.protocol) {
      case "vmess":
        return { type: "vmess", ...base, uuid: node.uuid, alter_id: node.alterId || 0,
          security: node.security || "auto",
          packet_encoding: node.packetEncoding || undefined,
          transport: transportOf(node), tls: tlsOf(node) };
      case "vless":
        return { type: "vless", ...base, uuid: node.uuid, flow: node.flow || undefined,
          packet_encoding: node.packetEncoding || undefined,
          transport: transportOf(node), tls: tlsOf(node) };
      case "trojan":
        return { type: "trojan", ...base, password: node.password,
          transport: transportOf(node), tls: tlsOf(node) };
      case "shadowsocks":
        return { type: "shadowsocks", ...base, method: node.method, password: node.password,
          plugin: node.plugin || undefined, plugin_opts: node.pluginOpts || undefined };
      case "hysteria2": {
        const out = { type: "hysteria2", ...base, password: node.password,
          up_mbps: node.upMbps || undefined,
          down_mbps: node.downMbps || undefined,
          tls: tlsOf(node) };
        if (node.serverPorts && node.serverPorts.length) out.server_ports = node.serverPorts;
        if (node.obfs) out.obfs = { type: node.obfs, password: node.obfsPassword || "" };
        return out;
      }
      case "tuic":
        return { type: "tuic", ...base, uuid: node.uuid, password: node.password,
          congestion_control: node.congestionControl || "bbr",
          udp_relay_mode: node.udpRelayMode || "native",
          zero_rtt_handshake: node.reduceRtt || undefined,
          tls: tlsOf(node) };
      default:
        throw new Error(`unsupported protocol: ${node.protocol}`);
    }
  }

  // SSTP is an endpoint in sing-box 1.15 (type "sstp-client"), not an
  // outbound. Endpoints dial eagerly at startup, so buildConfig only
  // emits the selected SSTP endpoint; other SSTP nodes join the config
  // when selected and the core restarts (node switch = reconnect).
  function endpointOf(node, tag) {
    if (node.protocol !== "sstp") throw new Error(`no endpoint for ${node.protocol}`);
    const ep = {
      type: "sstp-client",
      tag: tag || node.name,
      server: node.server,
      server_port: node.port || 443,
      username: node.username || "",
      password: node.password || "",
      auth_methods: ["mschapv2"],
      tls: {
        enabled: true,
        server_name: node.sni || node.server,
        insecure: node.insecure !== false,
      },
    };
    if (node.frontHost) ep.host = node.frontHost;
    return ep;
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
   * @param {object} opts { mode, selectedName, selectedId, mixedPort, tun }
   *   selectedId (node.id) wins when given, so a duplicated display name
   *   still selects the exact node; selectedName matches the first node
   *   with that name (or an already-unique tag).
   */
  function buildConfig(nodes, opts = {}) {
    if (!nodes.length) throw new Error("no nodes to build config from");
    const mode = opts.mode || "rule";
    const tags = uniqueTags(nodes);
    let selected = tags[0];
    if (opts.selectedId) {
      const idx = nodes.findIndex((n) => n.id === opts.selectedId);
      if (idx >= 0) selected = tags[idx];
    } else if (opts.selectedName) {
      const idx = nodes.findIndex((n) => n.name === opts.selectedName);
      if (idx >= 0) selected = tags[idx];
      else if (tags.includes(opts.selectedName)) selected = opts.selectedName;
    }

    const sstpIdx = nodes.map((n, i) => (n.protocol === "sstp" ? i : -1)).filter((i) => i >= 0);
    const selectedIdx = tags.indexOf(selected);
    const plainTags = tags.filter((_, i) => nodes[i].protocol !== "sstp");
    const selectorTags = [...plainTags];
    if (nodes[selectedIdx] && nodes[selectedIdx].protocol === "sstp") {
      selectorTags.push(selected);
    }
    if (!selectorTags.length) selectorTags.push(selected);
    const autoTags = plainTags.length ? plainTags : selectorTags;

    const config = {
      log: { level: "info", timestamp: true },
      dns: {
        servers: [
          { tag: "remote", type: "https", server: "1.1.1.1", detour: "PROXY" },
          // No detour on the local server: sing-box 1.15 rejects
          // resolving an endpoint server through a local DNS detoured
          // to the empty direct outbound ("detour to an empty direct
          // outbound makes no sense"), which broke SSTP dialing.
          { tag: "local", type: "local" },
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
          outbounds: plainTags.length ? ["AUTO", ...selectorTags] : selectorTags,
          default: selected,
          // Notification fix #2: switching nodes must not kill existing
          // connections (Telegram long connection survives a switch).
          interrupt_exist_connections: false,
        },
        {
          type: "urltest", tag: "AUTO", outbounds: autoTags,
          url: "https://www.gstatic.com/generate_204",
          interval: "3m",
          // Notification fix #3: tolerance stops node flapping.
          tolerance: 50,
          interrupt_exist_connections: false,
        },
        ...nodes
          .map((node, i) => (node.protocol === "sstp" ? null : outboundOf(node, tags[i])))
          .filter(Boolean),
        { type: "direct", tag: "direct" },
      ],
      route: {
        rules: [
          { action: "sniff" },
          { protocol: "dns", action: "hijack-dns" },
          ...rules.buildRouteRules(mode),
        ],
        final: mode === "direct" ? "direct" : "PROXY",
        auto_detect_interface: true,
        default_domain_resolver: "local",
      },
      experimental: {
        cache_file: { enabled: true },
        clash_api: { external_controller: "127.0.0.1:9090" },
      },
    };

    if (sstpIdx.includes(selectedIdx)) {
      config.endpoints = [endpointOf(nodes[selectedIdx], selected)];
    }
    if (opts.tun) {
      config.inbounds.unshift({
        type: "tun", tag: "tun-in",
        address: ["172.19.0.1/30", "fdfe:dcba:9876::1/126"],
        auto_route: true, strict_route: true, stack: "mixed",
      });
    }
    return clean(config);
  }

  return { buildConfig, outboundOf, endpointOf, uniqueTags };
});
