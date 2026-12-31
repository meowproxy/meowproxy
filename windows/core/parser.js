// Original node-link parser for the proxy client MVP.
// Supports vmess / vless / trojan / ss / hysteria2 / tuic / sstp share
// links, plus pool-filter SSTP lines (front:port#name$sstp://...).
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

  function parseSstp(link, frontHost, nameOverride) {
    const url = new URL(link);
    const node = baseNode(
      "sstp",
      nameOverride || safeDecode(url.hash.replace(/^#/, "")),
      url.hostname,
      url.port || 443,
      link
    );
    node.username = safeDecode(url.username || "");
    node.password = safeDecode(url.password || "");
    // pool-filter lines carry a front host (www.shopify.com:443#name$...)
    // used as the TLS SNI / HTTP Host presented to the SSTP server.
    node.frontHost = frontHost || "";
    node.sni = url.searchParams.get("sni") || frontHost || url.hostname;
    node.insecure = true; // volunteer servers rarely match the front SNI
    return node;
  }

  // pool-filter nodes.txt line: frontHost:443#<name>$sstp://user:pass@host:port
  function parsePoolLine(line) {
    const dollar = line.indexOf("$sstp://");
    if (dollar < 0) throw new Error("not a pool-filter SSTP line");
    const head = line.slice(0, dollar);
    const hash = head.indexOf("#");
    const front = (hash >= 0 ? head.slice(0, hash) : head).replace(/:\d+$/, "");
    const name = hash >= 0 ? head.slice(hash + 1) : "";
    return parseSstp(line.slice(dollar + 1), front, name);
  }

  const PARSERS = {
    "vmess://": parseVmess,
    "vless://": (l) => parseUrlStyle(l, "vless"),
    "trojan://": (l) => parseUrlStyle(l, "trojan"),
    "ss://": parseShadowsocks,
    "hysteria2://": (l) => parseUrlStyle(l, "hysteria2"),
    "hy2://": (l) => parseUrlStyle(l.replace(/^hy2:/, "hysteria2:"), "hysteria2"),
    "tuic://": (l) => parseUrlStyle(l, "tuic"),
    "sstp://": (l) => parseSstp(l),
  };

  function parseLink(link) {
    const trimmed = String(link).trim();
    if (trimmed.includes("$sstp://")) return parsePoolLine(trimmed);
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

  // ---- Clash YAML (proxies subset) -------------------------------------
  // A small indentation-based YAML reader covering what Clash / Mihomo
  // subscriptions actually emit for the `proxies:` list: block maps and
  // lists, flow maps/lists ({...} / [...]), quoted scalars, comments,
  // block scalars and simple anchors/aliases/merge keys. It is not a
  // general YAML implementation and intentionally ignores every other
  // top-level section (proxy-groups, rules, dns, ...).

  function stripYamlComment(line) {
    let inSingle = false, inDouble = false;
    for (let i = 0; i < line.length; i++) {
      const c = line[i];
      if (inSingle) { if (c === "'") inSingle = false; continue; }
      if (inDouble) { if (c === "\\") i++; else if (c === '"') inDouble = false; continue; }
      if (c === "'") inSingle = true;
      else if (c === '"') inDouble = true;
      else if (c === "#" && (i === 0 || /\s/.test(line[i - 1]))) return line.slice(0, i);
    }
    return line;
  }

  const yamlAnchors = new Map();

  function unquoteYaml(s) {
    s = s.trim();
    if (s.length >= 2 && s[0] === "'" && s[s.length - 1] === "'") {
      return s.slice(1, -1).replace(/''/g, "'");
    }
    if (s.length >= 2 && s[0] === '"' && s[s.length - 1] === '"') {
      try { return JSON.parse(s); } catch { return s.slice(1, -1); }
    }
    return s;
  }

  function parseFlowValue(s, pos) {
    // Returns [value, nextPos]. Handles {k: v, ...}, [a, b], quoted and
    // bare scalars.
    const skipWs = () => { while (pos < s.length && /\s/.test(s[pos])) pos++; };
    skipWs();
    const c = s[pos];
    if (c === "{") {
      pos++;
      const obj = {};
      skipWs();
      if (s[pos] === "}") return [obj, pos + 1];
      for (;;) {
        skipWs();
        let key;
        if (s[pos] === '"' || s[pos] === "'") {
          const [v, np] = parseFlowValue(s, pos); key = String(v); pos = np;
        } else {
          const start = pos;
          while (pos < s.length && s[pos] !== ":") pos++;
          key = s.slice(start, pos).trim();
        }
        skipWs();
        if (s[pos] === ":") pos++;
        const [value, np] = parseFlowValue(s, pos);
        pos = np;
        if (key === "<<" && value && typeof value === "object") Object.assign(obj, value);
        else obj[key] = value;
        skipWs();
        if (s[pos] === ",") { pos++; continue; }
        if (s[pos] === "}") pos++;
        return [obj, pos];
      }
    }
    if (c === "[") {
      pos++;
      const arr = [];
      skipWs();
      if (s[pos] === "]") return [arr, pos + 1];
      for (;;) {
        const [value, np] = parseFlowValue(s, pos);
        pos = np;
        arr.push(value);
        skipWs();
        if (s[pos] === ",") { pos++; continue; }
        if (s[pos] === "]") pos++;
        return [arr, pos];
      }
    }
    if (c === '"' || c === "'") {
      const quote = c;
      let i = pos + 1;
      while (i < s.length) {
        if (quote === '"' && s[i] === "\\") { i += 2; continue; }
        if (s[i] === quote) {
          if (quote === "'" && s[i + 1] === "'") { i += 2; continue; }
          break;
        }
        i++;
      }
      return [unquoteYaml(s.slice(pos, i + 1)), i + 1];
    }
    const start = pos;
    while (pos < s.length && !",}]".includes(s[pos])) pos++;
    return [parseYamlScalar(s.slice(start, pos).trim()), pos];
  }

  function parseYamlScalar(s) {
    s = String(s).trim();
    if (s === "") return null;
    // Strip a YAML tag (e.g. !!str) if present.
    s = s.replace(/^!!?\w+\s+/, "");
    // Anchor: "&name value" (value may be a flow collection).
    const anchor = /^&([\w-]+)\s+([\s\S]+)$/.exec(s);
    if (anchor) {
      const value = parseYamlScalar(anchor[2]);
      yamlAnchors.set(anchor[1], value);
      return value;
    }
    if (s[0] === "*") {
      const hit = yamlAnchors.get(s.slice(1).trim());
      return hit && typeof hit === "object" ? JSON.parse(JSON.stringify(hit)) : hit;
    }
    if (s[0] === "{" || s[0] === "[") return parseFlowValue(s, 0)[0];
    if (s[0] === '"' || s[0] === "'") return unquoteYaml(s);
    const lower = s.toLowerCase();
    if (lower === "true" || lower === "yes" || lower === "on") return true;
    if (lower === "false" || lower === "no" || lower === "off") return false;
    if (lower === "null" || lower === "~") return null;
    if (/^[+-]?\d+$/.test(s)) return parseInt(s, 10);
    if (/^[+-]?(\d+\.\d*|\.\d+)([eE][+-]?\d+)?$/.test(s)) return parseFloat(s);
    return s;
  }

  function splitYamlKey(content) {
    // "key: value" / "key:" outside quotes and flow collections.
    let inSingle = false, inDouble = false, depth = 0;
    for (let i = 0; i < content.length; i++) {
      const c = content[i];
      if (inSingle) { if (c === "'") inSingle = false; continue; }
      if (inDouble) { if (c === "\\") i++; else if (c === '"') inDouble = false; continue; }
      if (c === "'") inSingle = true;
      else if (c === '"') inDouble = true;
      else if (c === "{" || c === "[") depth++;
      else if (c === "}" || c === "]") depth--;
      else if (c === ":" && depth === 0 &&
               (i === content.length - 1 || /\s/.test(content[i + 1]))) {
        return [unquoteYaml(content.slice(0, i)), content.slice(i + 1).trim()];
      }
    }
    return null;
  }

  // lines: [{indent, content}]; each parse fn returns [value, nextIndex].
  function parseYamlBlock(lines, i, indent) {
    if (i >= lines.length) return [null, i];
    const line = lines[i];
    if (line.content === "-" || line.content.startsWith("- ")) {
      return parseYamlList(lines, i, indent);
    }
    if (splitYamlKey(line.content)) return parseYamlMap(lines, i, indent);
    return [parseYamlScalar(line.content), i + 1];
  }

  function consumeYamlEntry(obj, key, valueStr, lines, i, indent) {
    // i points at the line after the "key:" line.
    let anchorName = null;
    const anchorOnly = /^&([\w-]+)$/.exec(valueStr);
    if (anchorOnly) { anchorName = anchorOnly[1]; valueStr = ""; }
    let value;
    if (valueStr !== "" && !/^[|>][+-]?$/.test(valueStr)) {
      value = parseYamlScalar(valueStr);
    } else if (i < lines.length &&
               (lines[i].indent > indent ||
                (lines[i].indent === indent &&
                 (lines[i].content === "-" || lines[i].content.startsWith("- "))))) {
      if (/^[|>][+-]?$/.test(valueStr)) {
        const parts = [];
        const blockIndent = lines[i].indent;
        while (i < lines.length && lines[i].indent >= blockIndent) {
          parts.push(lines[i].content); i++;
        }
        value = parts.join(valueStr[0] === ">" ? " " : "\n");
      } else {
        [value, i] = parseYamlBlock(lines, i, lines[i].indent);
      }
    } else {
      value = null;
    }
    if (anchorName) yamlAnchors.set(anchorName, value);
    if (key === "<<" && value && typeof value === "object" && !Array.isArray(value)) {
      for (const [k, v] of Object.entries(value)) if (!(k in obj)) obj[k] = v;
    } else {
      obj[key] = value;
    }
    return i;
  }

  function parseYamlMap(lines, i, indent) {
    const obj = {};
    while (i < lines.length && lines[i].indent === indent) {
      const kv = splitYamlKey(lines[i].content);
      if (!kv) break;
      i = consumeYamlEntry(obj, kv[0], kv[1], lines, i + 1, indent);
    }
    return [obj, i];
  }

  function parseYamlList(lines, i, indent) {
    const arr = [];
    while (i < lines.length && lines[i].indent === indent &&
           (lines[i].content === "-" || lines[i].content.startsWith("- "))) {
      const rest = lines[i].content.slice(1);
      const spaces = rest.length - rest.replace(/^ +/, "").length;
      const itemText = rest.trim();
      const virtualIndent = indent + 1 + Math.max(spaces, 1);
      i++;
      if (itemText === "") {
        if (i < lines.length && lines[i].indent > indent) {
          const [value, ni] = parseYamlBlock(lines, i, lines[i].indent);
          arr.push(value); i = ni;
        } else arr.push(null);
        continue;
      }
      const kv = itemText[0] === "{" || itemText[0] === "[" ? null : splitYamlKey(itemText);
      if (kv) {
        const obj = {};
        i = consumeYamlEntry(obj, kv[0], kv[1], lines, i, virtualIndent);
        while (i < lines.length && lines[i].indent === virtualIndent &&
               splitYamlKey(lines[i].content)) {
          const entry = splitYamlKey(lines[i].content);
          i = consumeYamlEntry(obj, entry[0], entry[1], lines, i + 1, virtualIndent);
        }
        arr.push(obj);
      } else {
        arr.push(parseYamlScalar(itemText));
      }
    }
    return [arr, i];
  }

  function extractProxies(text) {
    const rawLines = String(text).split(/\r?\n/);
    let start = -1, inline = null;
    for (let idx = 0; idx < rawLines.length; idx++) {
      const clean = stripYamlComment(rawLines[idx].replace(/\t/g, "  "));
      const m = /^(\s*)proxies\s*:\s*(.*)$/.exec(clean);
      if (m && m[1].length === 0) {
        start = idx;
        inline = m[2].trim() || null;
        break;
      }
    }
    if (start === -1) {
      // A bare list of proxy maps (no top-level key) is also accepted.
      if (/^\s*-\s/.test(String(text))) start = -2;
      else return null;
    }
    if (inline) {
      const value = parseYamlScalar(inline);
      return Array.isArray(value) ? value : null;
    }
    const lines = [];
    for (let idx = start === -2 ? 0 : start + 1; idx < rawLines.length; idx++) {
      const clean = stripYamlComment(rawLines[idx].replace(/\t/g, "  ")).replace(/\s+$/, "");
      if (!clean.trim()) continue;
      const indent = clean.length - clean.replace(/^ +/, "").length;
      const content = clean.trim();
      // Next top-level key ends the proxies section.
      if (start !== -2 && indent === 0 && content !== "-" && !content.startsWith("- ")) break;
      lines.push({ indent, content });
    }
    if (!lines.length) return [];
    yamlAnchors.clear();
    const [value] = parseYamlBlock(lines, 0, lines[0].indent);
    return Array.isArray(value) ? value : null;
  }

  function isClashYaml(text) {
    return /^\s*proxies\s*:/m.test(String(text));
  }

  function yamlBool(v) {
    return v === true || v === 1 || /^(true|yes|on|1)$/i.test(String(v == null ? "" : v));
  }

  function headerValue(headers, name) {
    if (!headers || typeof headers !== "object") return "";
    for (const [k, v] of Object.entries(headers)) {
      if (k.toLowerCase() === name.toLowerCase()) {
        return Array.isArray(v) ? String(v[0] || "") : String(v || "");
      }
    }
    return "";
  }

  const CLASH_TYPES = {
    vmess: "vmess", vless: "vless", trojan: "trojan",
    ss: "shadowsocks", shadowsocks: "shadowsocks",
    hysteria2: "hysteria2", hy2: "hysteria2", tuic: "tuic",
  };

  function clashProxyToNode(p) {
    if (!p || typeof p !== "object" || Array.isArray(p)) {
      throw new Error("proxy entry is not a map");
    }
    const type = String(p.type || "").toLowerCase();
    const protocol = CLASH_TYPES[type];
    if (!protocol) throw new Error(`unsupported clash proxy type: ${type || "(empty)"}`);
    const server = String(p.server || "");
    const port = Number(p.port) || 0;
    if (!server || !port) throw new Error("proxy missing server/port");

    const node = baseNode(protocol, p.name ? String(p.name) : "", server, port, "");
    node.source = "clash-yaml";
    node.uuid = p.uuid ? String(p.uuid) : "";
    node.password = p.password != null ? String(p.password) : "";
    node.udp = yamlBool(p.udp);
    node.insecure = yamlBool(p["skip-cert-verify"]);
    node.alpn = Array.isArray(p.alpn)
      ? p.alpn.map(String)
      : String(p.alpn || "").split(",").map((s) => s.trim()).filter(Boolean);
    node.flow = p.flow ? String(p.flow) : "";
    // Clash `fingerprint` on hysteria2/tuic is a certificate pin, not a
    // uTLS fingerprint; only vmess/vless/trojan client-fingerprint maps.
    node.fingerprint = String(
      p["client-fingerprint"] ||
      (protocol === "vmess" || protocol === "vless" ? p.fingerprint || "" : "")
    );
    node.packetEncoding = String(p["packet-encoding"] || (yamlBool(p.xudp) ? "xudp" : ""));

    const wsOpts = p["ws-opts"] || {};
    const grpcOpts = p["grpc-opts"] || {};
    const h2Opts = p["h2-opts"] || {};
    const httpOpts = p["http-opts"] || {};
    let transport = String(p.network || "").toLowerCase();
    if (!transport) {
      if (p["ws-opts"]) transport = "ws";
      else if (p["grpc-opts"]) transport = "grpc";
      else if (p["h2-opts"]) transport = "h2";
      else transport = "tcp";
    }
    node.transport = transport;
    node.host = "";
    node.path = "";
    if (transport === "ws") {
      node.path = String(wsOpts.path || p.path || "/");
      node.host = headerValue(wsOpts.headers, "host") || String(p.host || "");
    } else if (transport === "grpc") {
      node.path = String(
        grpcOpts["grpc-service-name"] || grpcOpts["service-name"] || p.path || ""
      );
    } else if (transport === "h2" || transport === "http") {
      const hosts = h2Opts.host || httpOpts.host;
      node.host = Array.isArray(hosts) ? String(hosts[0] || "") : String(hosts || p.host || "");
      const paths = h2Opts.path || httpOpts.path;
      node.path = Array.isArray(paths) ? String(paths[0] || "/") : String(paths || p.path || "/");
    }

    const realityOpts = p["reality-opts"] || {};
    node.realityPublicKey = String(realityOpts["public-key"] || "");
    node.realityShortId = String(realityOpts["short-id"] || "");
    node.sni = String(p.sni || p.servername || p["server-name"] || "");
    node.disableSni = yamlBool(p["disable-sni"]);
    node.tls = yamlBool(p.tls) || Boolean(node.realityPublicKey) ||
      protocol === "trojan" || protocol === "hysteria2" || protocol === "tuic";
    if (node.tls && !node.sni && node.host && transport === "ws") node.sni = node.host;

    if (protocol === "vmess") {
      node.alterId = Number(p.alterId != null ? p.alterId : p["alter-id"]) || 0;
      node.security = String(p.cipher || "auto");
    }
    if (protocol === "shadowsocks") {
      node.method = String(p.cipher || "");
      const pluginOpts = p["plugin-opts"] || {};
      if (p.plugin === "obfs") {
        node.plugin = "obfs-local";
        node.pluginOpts = `obfs=${pluginOpts.mode || "http"}` +
          (pluginOpts.host ? `;obfs-host=${pluginOpts.host}` : "");
      } else if (p.plugin === "v2ray-plugin") {
        node.plugin = "v2ray-plugin";
        node.pluginOpts = [
          pluginOpts.mode ? `mode=${pluginOpts.mode}` : "",
          pluginOpts.host ? `host=${pluginOpts.host}` : "",
          pluginOpts.path ? `path=${pluginOpts.path}` : "",
          yamlBool(pluginOpts.tls) ? "tls" : "",
        ].filter(Boolean).join(";");
      }
    }
    if (protocol === "hysteria2") {
      node.obfs = String(p.obfs || "");
      node.obfsPassword = String(p["obfs-password"] || "");
      const mbps = (v) => {
        const n = parseInt(String(v == null ? "" : v), 10);
        return Number.isFinite(n) && n > 0 ? n : 0;
      };
      node.upMbps = mbps(p.up);
      node.downMbps = mbps(p.down);
      const ports = p.ports || p.mport;
      if (ports) {
        node.serverPorts = String(ports).split(",").map((s) => s.trim()).filter(Boolean);
      }
    }
    if (protocol === "tuic") {
      node.congestionControl = String(p["congestion-controller"] || p.congestion_control || "");
      node.udpRelayMode = String(p["udp-relay-mode"] || p.udp_relay_mode || "");
      node.reduceRtt = yamlBool(p["reduce-rtt"]);
      if (!node.alpn.length) node.alpn = ["h3"];
    }
    return node;
  }

  function parseClashYaml(text) {
    yamlAnchors.clear();
    const proxies = extractProxies(text);
    if (!proxies) {
      return { nodes: [], errors: [{ line: "proxies", error: "no proxies list found" }] };
    }
    const nodes = [];
    const errors = [];
    proxies.forEach((p, idx) => {
      try { nodes.push(clashProxyToNode(p)); }
      catch (e) {
        errors.push({
          line: p && p.name ? String(p.name) : `proxies[${idx}]`,
          error: e.message,
        });
      }
    });
    return { nodes, errors };
  }

  return { parseLink, parseLinks, b64decode, parseClashYaml, isClashYaml };
});
