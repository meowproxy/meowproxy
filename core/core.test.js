const { test } = require("node:test");
const assert = require("node:assert");
const parser = require("./parser.js");
const subscription = require("./subscription.js");
const { buildConfig } = require("./singbox-config.js");
const rules = require("./rules.js");
const { testNodes } = require("./latency.js");

const b64 = (s) => Buffer.from(s).toString("base64");

const VMESS = "vmess://" + b64(JSON.stringify({
  ps: "Tokyo 01", add: "example.com", port: "443",
  id: "11111111-2222-3333-4444-555555555555", aid: "0",
  net: "ws", host: "cdn.example.com", path: "/ws", tls: "tls", sni: "example.com",
}));
const VLESS = "vless://11111111-2222-3333-4444-555555555555@vl.example.com:443" +
  "?security=reality&sni=www.microsoft.com&fp=chrome&pbk=PUBKEY&sid=ab12&type=tcp#Frankfurt";
const TROJAN = "trojan://secret@tr.example.com:443?sni=tr.example.com#Singapore";
const SS = "ss://" + b64("aes-256-gcm:p@ssw0rd") + "@ss.example.com:8388#HongKong";
const SS_LEGACY = "ss://" + b64("chacha20-ietf-poly1305:pw@legacy.example.com:443") + "#Legacy";
const HY2 = "hysteria2://pw@hy.example.com:443?sni=hy.example.com&obfs=salamander&obfs-password=ob#Osaka";
const TUIC = "tuic://11111111-2222-3333-4444-555555555555:pw@tuic.example.com:443" +
  "?congestion_control=bbr&alpn=h3#Seoul";

test("parse vmess", () => {
  const n = parser.parseLink(VMESS);
  assert.equal(n.protocol, "vmess");
  assert.equal(n.name, "Tokyo 01");
  assert.equal(n.server, "example.com");
  assert.equal(n.port, 443);
  assert.equal(n.transport, "ws");
  assert.equal(n.tls, true);
});

test("parse vless reality", () => {
  const n = parser.parseLink(VLESS);
  assert.equal(n.protocol, "vless");
  assert.equal(n.name, "Frankfurt");
  assert.equal(n.realityPublicKey, "PUBKEY");
  assert.equal(n.sni, "www.microsoft.com");
});

test("parse trojan / ss / ss-legacy / hysteria2 / tuic", () => {
  assert.equal(parser.parseLink(TROJAN).password, "secret");
  const ss = parser.parseLink(SS);
  assert.equal(ss.method, "aes-256-gcm");
  assert.equal(ss.password, "p@ssw0rd");
  assert.equal(ss.port, 8388);
  const legacy = parser.parseLink(SS_LEGACY);
  assert.equal(legacy.server, "legacy.example.com");
  assert.equal(legacy.method, "chacha20-ietf-poly1305");
  const hy = parser.parseLink(HY2);
  assert.equal(hy.protocol, "hysteria2");
  assert.equal(hy.obfs, "salamander");
  const tuic = parser.parseLink(TUIC);
  assert.equal(tuic.protocol, "tuic");
  assert.equal(tuic.password, "pw");
  assert.deepEqual(tuic.alpn, ["h3"]);
});

test("parseLinks collects errors instead of throwing", () => {
  const { nodes, errors } = parser.parseLinks([VLESS, "not-a-link", TROJAN].join("\n"));
  assert.equal(nodes.length, 2);
  assert.equal(errors.length, 1);
});

test("subscription: plain and base64 bodies", () => {
  const plain = subscription.parseSubscription([VLESS, TROJAN].join("\n"));
  assert.equal(plain.nodes.length, 2);
  const encoded = subscription.parseSubscription(b64([VLESS, TROJAN, SS].join("\n")));
  assert.equal(encoded.nodes.length, 3);
});

test("subscription: fetch with injected fetch", async () => {
  const fake = async () => ({ ok: true, text: async () => b64(VLESS) });
  const result = await subscription.fetchSubscription("https://example.invalid/sub", fake);
  assert.equal(result.nodes.length, 1);
  assert.equal(result.nodes[0].name, "Frankfurt");
});

test("sing-box config: selector keeps connections, push goes direct", () => {
  const { nodes } = parser.parseLinks([VLESS, TROJAN, SS, HY2, TUIC, VMESS].join("\n"));
  const config = buildConfig(nodes, { mode: "rule", selectedName: "Singapore", tun: true });
  const selector = config.outbounds.find((o) => o.tag === "PROXY");
  assert.equal(selector.default, "Singapore");
  assert.equal(selector.interrupt_exist_connections, false);
  const auto = config.outbounds.find((o) => o.tag === "AUTO");
  assert.equal(auto.interrupt_exist_connections, false);
  assert.equal(auto.tolerance, 50);
  // push notification channels bypass the proxy
  const pushRule = config.route.rules.find(
    (r) => r.domain && r.domain.includes("courier.push.apple.com")
  );
  assert.equal(pushRule.outbound, "direct");
  const fcmRule = config.route.rules.find(
    (r) => r.domain_suffix && r.domain_suffix.includes("fcm.googleapis.com")
  );
  assert.equal(fcmRule.outbound, "direct");
  assert.equal(config.route.final, "PROXY");
  assert.equal(config.inbounds[0].type, "tun");
  // every node became an outbound, no undefined values leak into JSON
  // (+ selector, urltest, direct; legacy dns/block outbounds are gone)
  assert.equal(config.outbounds.length, nodes.length + 3);
  assert.ok(!JSON.stringify(config).includes("undefined"));
});

test("sing-box config: direct mode routes everything direct", () => {
  const { nodes } = parser.parseLinks(VLESS);
  const config = buildConfig(nodes, { mode: "direct" });
  assert.equal(config.route.final, "direct");
});

test("rules: private CIDRs and push suffixes present", () => {
  const routeRules = rules.buildRouteRules("rule");
  assert.ok(routeRules[0].ip_cidr.includes("192.168.0.0/16"));
  assert.ok(rules.PUSH_DIRECT_SUFFIXES.includes(".push.apple.com"));
  assert.ok(rules.KEEPALIVE_PROXY_SUFFIXES.includes(".telegram.org"));
});

test("latency: injected probe fills latencyMs", async () => {
  const { nodes } = parser.parseLinks([VLESS, TROJAN].join("\n"));
  const results = await testNodes(nodes, async (n) => (n.name === "Frankfurt" ? 42 : null));
  assert.equal(nodes[0].latencyMs, 42);
  assert.equal(nodes[1].latencyMs, null);
  assert.equal(results.size, 2);
});

const CLASH_YAML = `
mixed-port: 7890
proxies:
  - name: "Tokyo: 01"
    type: vmess
    server: vm.example.com
    port: 443
    uuid: 11111111-2222-3333-4444-555555555555
    alterId: 0
    cipher: auto
    network: ws
    tls: true
    servername: vm.example.com
    skip-cert-verify: true
    ws-opts:
      path: /ws-path
      headers:
        Host: cdn.example.com
  - name: Frankfurt
    type: vless
    server: vl.example.com
    port: 443
    uuid: 11111111-2222-3333-4444-555555555555
    network: tcp
    tls: true
    flow: xtls-rprx-vision
    servername: www.microsoft.com
    client-fingerprint: chrome
    reality-opts:
      public-key: PUBKEY
      short-id: ab12
  - name: Singapore
    type: trojan
    server: tr.example.com
    port: 443
    password: secret
    sni: tr.example.com
    alpn:
      - h2
      - http/1.1
    network: grpc
    grpc-opts:
      grpc-service-name: trojan-grpc
  - { name: HongKong, type: ss, server: ss.example.com, port: 8388, cipher: aes-256-gcm, password: "p@ss", udp: true }
  - name: Osaka
    type: hysteria2
    server: hy.example.com
    port: 443
    password: pw
    sni: hy.example.com
    obfs: salamander
    obfs-password: ob
    up: "50 Mbps"
    down: 200
  - name: Seoul
    type: tuic
    server: tuic.example.com
    port: 443
    uuid: 11111111-2222-3333-4444-555555555555
    password: pw
    congestion-controller: bbr
    udp-relay-mode: native
    alpn: [h3]
  - name: Unsupported
    type: snell
    server: sn.example.com
    port: 443
proxy-groups:
  - name: PROXY
    type: select
    proxies: [Tokyo]
rules:
  - MATCH,PROXY
`;

test("clash yaml: all supported types with nested opts", () => {
  const { nodes, errors } = parser.parseClashYaml(CLASH_YAML);
  assert.equal(nodes.length, 6);
  assert.equal(errors.length, 1); // snell unsupported, groups/rules ignored
  const [vm, vl, tr, ss, hy, tu] = nodes;
  assert.equal(vm.name, "Tokyo: 01");
  assert.equal(vm.protocol, "vmess");
  assert.equal(vm.transport, "ws");
  assert.equal(vm.path, "/ws-path");
  assert.equal(vm.host, "cdn.example.com");
  assert.equal(vm.sni, "vm.example.com");
  assert.equal(vm.insecure, true);
  assert.equal(vl.flow, "xtls-rprx-vision");
  assert.equal(vl.realityPublicKey, "PUBKEY");
  assert.equal(vl.realityShortId, "ab12");
  assert.equal(vl.fingerprint, "chrome");
  assert.equal(tr.transport, "grpc");
  assert.equal(tr.path, "trojan-grpc");
  assert.deepEqual(tr.alpn, ["h2", "http/1.1"]);
  assert.equal(ss.protocol, "shadowsocks");
  assert.equal(ss.method, "aes-256-gcm");
  assert.equal(ss.password, "p@ss");
  assert.equal(ss.udp, true);
  assert.equal(hy.obfs, "salamander");
  assert.equal(hy.upMbps, 50);
  assert.equal(hy.downMbps, 200);
  assert.equal(tu.congestionControl, "bbr");
  assert.deepEqual(tu.alpn, ["h3"]);
});

test("subscription: clash yaml auto-detected (plain and base64)", () => {
  assert.equal(subscription.parseSubscription(CLASH_YAML).nodes.length, 6);
  assert.equal(subscription.parseSubscription(b64(CLASH_YAML)).nodes.length, 6);
});

test("sing-box config: clash nodes keep ws/grpc/reality/utls", () => {
  const { nodes } = parser.parseClashYaml(CLASH_YAML);
  const config = buildConfig(nodes, { mode: "rule" });
  const byTag = Object.fromEntries(config.outbounds.map((o) => [o.tag, o]));
  assert.equal(byTag["Tokyo: 01"].transport.type, "ws");
  assert.equal(byTag["Tokyo: 01"].transport.headers.Host, "cdn.example.com");
  assert.equal(byTag["Tokyo: 01"].tls.insecure, true);
  assert.equal(byTag.Frankfurt.tls.reality.public_key, "PUBKEY");
  assert.equal(byTag.Frankfurt.tls.utls.fingerprint, "chrome");
  assert.equal(byTag.Frankfurt.flow, "xtls-rprx-vision");
  assert.equal(byTag.Singapore.transport.type, "grpc");
  assert.equal(byTag.Singapore.transport.service_name, "trojan-grpc");
  assert.equal(byTag.Osaka.up_mbps, 50);
});

test("sing-box config: dns / route format", () => {
  const { nodes } = parser.parseLinks([VLESS, TROJAN].join("\n"));
  const config = buildConfig(nodes, { mode: "rule", tun: true });
  assert.deepEqual(config.dns.servers, [
    { tag: "remote", type: "https", server: "1.1.1.1", detour: "PROXY" },
    { tag: "local", type: "local" },
  ]);
  assert.equal(config.route.default_domain_resolver, "local");
  assert.deepEqual(config.route.rules[0], { action: "sniff" });
  assert.deepEqual(config.route.rules[1], { protocol: "dns", action: "hijack-dns" });
  const tun = config.inbounds.find((i) => i.type === "tun");
  assert.ok(!("sniff" in tun));
  // legacy special outbounds must not be emitted
  assert.ok(!config.outbounds.some((o) => o.type === "dns" || o.type === "block"));
});

test("sing-box config: duplicate names get unique tags, selection matches", () => {
  const dup = [
    TROJAN.replace("#Singapore", "#Same"),
    SS.replace("#HongKong", "#Same"),
    HY2.replace("#Osaka", "#Same"),
    VLESS.replace("#Frankfurt", "#PROXY"),
  ].join("\n");
  const { nodes } = parser.parseLinks(dup);
  const config = buildConfig(nodes, { mode: "rule", selectedName: "Same" });
  const tags = config.outbounds.map((o) => o.tag);
  assert.equal(new Set(tags).size, tags.length);
  const selector = config.outbounds.find((o) => o.tag === "PROXY");
  assert.deepEqual(selector.outbounds, ["AUTO", "Same", "Same (2)", "Same (3)", "PROXY (2)"]);
  assert.equal(selector.default, "Same"); // first node with that name
  // selectedId picks the exact duplicate
  const byId = buildConfig(nodes, { selectedId: nodes[2].id });
  assert.equal(byId.outbounds.find((o) => o.tag === "PROXY").default, "Same (3)");
  // display names are not mutated
  assert.equal(nodes[1].name, "Same");
});

const POOL_LINE =
  "www.shopify.com:443#US-住宅-01-线1$sstp://vpn:vpn@vpn445617380.opengw.net:1841";

test("parse pool-filter SSTP line and plain sstp link", () => {
  const n = parser.parseLink(POOL_LINE);
  assert.equal(n.protocol, "sstp");
  assert.equal(n.name, "US-住宅-01-线1");
  assert.equal(n.server, "vpn445617380.opengw.net");
  assert.equal(n.port, 1841);
  assert.equal(n.username, "vpn");
  assert.equal(n.password, "vpn");
  assert.equal(n.frontHost, "www.shopify.com");
  assert.equal(n.sni, "www.shopify.com");
  const plain = parser.parseLink("sstp://user:pass@sstp.example.com#Office");
  assert.equal(plain.port, 443);
  assert.equal(plain.username, "user");
  const sub = subscription.parseSubscription([POOL_LINE, TROJAN].join("\n"));
  assert.equal(sub.nodes.length, 2);
});

test("sing-box config: SSTP selected becomes sstp-client endpoint only", () => {
  const { nodes } = parser.parseLinks([POOL_LINE, TROJAN].join("\n"));
  const config = buildConfig(nodes, { selectedId: nodes[0].id });
  assert.equal(config.endpoints.length, 1);
  const ep = config.endpoints[0];
  assert.equal(ep.type, "sstp-client");
  assert.equal(ep.server, "vpn445617380.opengw.net");
  assert.equal(ep.server_port, 1841);
  assert.equal(ep.username, "vpn");
  assert.deepEqual(ep.auth_methods, ["mschapv2"]);
  assert.equal(ep.host, "www.shopify.com");
  assert.equal(ep.tls.server_name, "www.shopify.com");
  assert.equal(ep.tls.insecure, true);
  // SSTP stays out of urltest; selector carries it as the selection
  const auto = config.outbounds.find((o) => o.tag === "AUTO");
  assert.deepEqual(auto.outbounds, ["Singapore"]);
  const selector = config.outbounds.find((o) => o.tag === "PROXY");
  assert.equal(selector.default, "US-住宅-01-线1");
  // non-SSTP selection: no endpoint emitted at all
  const plain = buildConfig(nodes, { selectedId: nodes[1].id });
  assert.ok(!("endpoints" in plain));
});
