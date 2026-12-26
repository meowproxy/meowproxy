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
  assert.equal(config.outbounds.length, nodes.length + 5);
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
