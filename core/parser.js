// Original node-link parser for the proxy client MVP.
// Supports vmess / vless / trojan / ss / hysteria2 / tuic share links.
// UMD so the same module runs in Node tests and in the Electron renderer.
(function (root, factory) {
  if (typeof module === "object" && module.exports) module.exports = factory();
  else root.ProxyParser = factory();
})(typeof self !== "undefined" ? self : this, function () {
  "use strict";

  function b64decode(str) {
    let s = String(str).trim().replace(/-/g, "+").replace(/_/g, "/");
    while (s.length % 4) s += "=";
    if (typeof Buffer !== "undefined") return Buffer.from(s, "base64").toString("utf8");
    const bin = atob(s);
    const bytes = Uint8Array.from(bin, (c) => c.charCodeAt(0));
    return new TextDecoder().decode(bytes);
  }

  function safeDecode(s) {
    try { return decodeURIComponent(s); } catch { return s; }
  }

  let seq = 0;
  function baseNode(protocol, name, server, port, raw) {
    return {
      id: `${protocol}-${server}-${port}-${++seq}`,
      protocol,
      name: name || `${protocol} ${server}:${port}`,
      server,
      port: Number(port) || 0,
      raw,
      latencyMs: null,
    };
  }

  function parseVmess(link) {
    const json = JSON.parse(b64decode(link.slice("vmess://".length)));
    const node = baseNode("vmess", json.ps, json.add, json.port, link);
    node.uuid = json.id || "";
    node.alterId = Number(json.aid) || 0;
    node.security = json.scy || "auto";
    node.transport = json.net || "tcp";
    node.host = json.host || "";
    node.path = json.path || "";
    node.tls = json.tls === "tls";
    node.sni = json.sni || json.host || "";
    return node;
  }

  function parseUrlStyle(link, protocol) {
    const url = new URL(link);
    const node = baseNode(
      protocol,
      safeDecode(url.hash.replace(/^#/, "")),
      url.hostname,
      url.port,
      link
    );
    const q = url.searchParams;
    node.credential = safeDecode(url.username || "");
    if (protocol === "vless" || protocol === "tuic") node.uuid = node.credential;
    if (protocol === "trojan" || protocol === "hysteria2") node.password = node.credential;
    if (protocol === "tuic") node.password = safeDecode(url.password || "");
    node.transport = q.get("type") || "tcp";
    node.host = q.get("host") || "";
    node.path = q.get("path") || "";
    node.sni = q.get("sni") || q.get("peer") || "";
    node.tls = q.get("security") === "tls" || q.get("security") === "reality" ||
      protocol === "trojan" || protocol === "hysteria2" || protocol === "tuic";
    node.flow = q.get("flow") || "";
    node.fingerprint = q.get("fp") || "";
    node.realityPublicKey = q.get("pbk") || "";
    node.realityShortId = q.get("sid") || "";
    node.alpn = (q.get("alpn") || "").split(",").filter(Boolean);
    node.insecure = q.get("allowInsecure") === "1" || q.get("insecure") === "1";
    node.congestionControl = q.get("congestion_control") || "";
    node.udpRelayMode = q.get("udp_relay_mode") || "";
    node.obfs = q.get("obfs") || "";
    node.obfsPassword = q.get("obfs-password") || "";
    return node;
  }

  function parseShadowsocks(link) {
    // SIP002: ss://base64(method:password)@host:port#name
    // Legacy: ss://base64(method:password@host:port)#name
    const hashIdx = link.indexOf("#");
    const name = hashIdx >= 0 ? safeDecode(link.slice(hashIdx + 1)) : "";
    const body = hashIdx >= 0 ? link.slice(5, hashIdx) : link.slice(5);
    let method = "", password = "", server = "", port = 0;
    if (body.includes("@")) {
      const at = body.lastIndexOf("@");
      const userinfo = body.slice(0, at);
      const hostport = body.slice(at + 1).split("?")[0];
      let decoded = userinfo;
      if (!userinfo.includes(":")) {
        try { decoded = b64decode(userinfo); } catch { /* keep raw */ }
      }
      const colon = decoded.indexOf(":");
      method = safeDecode(decoded.slice(0, colon));
      password = safeDecode(decoded.slice(colon + 1));
      const hp = hostport.lastIndexOf(":");
      server = hostport.slice(0, hp).replace(/^\[|\]$/g, "");
      port = Number(hostport.slice(hp + 1));
    } else {
      const decoded = b64decode(body.split("?")[0]);
      const m = /^(.+?):(.+)@(.+):(\d+)$/.exec(decoded);
      if (!m) throw new Error("invalid ss link");
      [, method, password, server, port] = m;
      port = Number(port);
    }
    const node = baseNode("shadowsocks", name, server, port, link);
    node.method = method;
    node.password = password;
    return node;
  }

  const PARSERS = {
    "vmess://": parseVmess,
    "vless://": (l) => parseUrlStyle(l, "vless"),
    "trojan://": (l) => parseUrlStyle(l, "trojan"),
    "ss://": parseShadowsocks,
    "hysteria2://": (l) => parseUrlStyle(l, "hysteria2"),
    "hy2://": (l) => parseUrlStyle(l.replace(/^hy2:/, "hysteria2:"), "hysteria2"),
    "tuic://": (l) => parseUrlStyle(l, "tuic"),
  };

  function parseLink(link) {
    const trimmed = String(link).trim();
    for (const [prefix, fn] of Object.entries(PARSERS)) {
      if (trimmed.toLowerCase().startsWith(prefix)) return fn(trimmed);
    }
    throw new Error(`unsupported link: ${trimmed.slice(0, 24)}...`);
  }

  function parseLinks(text) {
    const nodes = [];
    const errors = [];
    for (const line of String(text).split(/\r?\n/)) {
      const trimmed = line.trim();
      if (!trimmed) continue;
      try { nodes.push(parseLink(trimmed)); }
      catch (e) { errors.push({ line: trimmed.slice(0, 80), error: e.message }); }
    }
    return { nodes, errors };
  }

  return { parseLink, parseLinks, b64decode };
});
