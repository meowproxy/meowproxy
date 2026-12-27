// Subscription import: URL fetch or pasted text.
// Accepts plain link lists, base64-encoded subscription bodies and
// Clash / Mihomo YAML subscriptions (top-level `proxies:` list).
(function (root, factory) {
  if (typeof module === "object" && module.exports) {
    module.exports = factory(require("./parser.js"));
  } else {
    root.ProxySubscription = factory(root.ProxyParser);
  }
})(typeof self !== "undefined" ? self : this, function (parser) {
  "use strict";

  function looksLikeLinks(text) {
    return /(vmess|vless|trojan|ss|hysteria2|hy2|tuic):\/\//i.test(text);
  }

  function looksLikeClashYaml(text) {
    return typeof parser.isClashYaml === "function"
      ? parser.isClashYaml(text)
      : /^\s*proxies\s*:/m.test(text);
  }

  function decodeSubscriptionBody(body) {
    const text = String(body).trim();
    if (looksLikeClashYaml(text) || looksLikeLinks(text)) return text;
    // Whole-body base64 (the common subscription format).
    const compact = text.replace(/\s+/g, "");
    if (/^[A-Za-z0-9+/=_-]+$/.test(compact)) {
      try {
        const decoded = parser.b64decode(compact);
        if (looksLikeClashYaml(decoded) || looksLikeLinks(decoded)) return decoded;
      } catch { /* fall through */ }
    }
    return text;
  }

  function parseSubscription(body) {
    const text = decodeSubscriptionBody(body);
    // pool-filter publishes SSTP nodes (host:port#name$sstp://...).
    // The pinned sing-box core has no SSTP outbound, so surface a
    // clear coded error instead of silently importing unusable nodes.
    if (/sstp:\/\//i.test(text) && !looksLikeLinks(text)) {
      throw new Error("MPERR:poolSstp");
    }
    if (looksLikeClashYaml(text)) return parser.parseClashYaml(text);
    return parser.parseLinks(text);
  }

  async function fetchSubscription(url, fetchImpl) {
    const doFetch = fetchImpl || (typeof fetch !== "undefined" ? fetch : null);
    if (!doFetch) throw new Error("no fetch implementation available");
    const res = await doFetch(url, {
      headers: { "User-Agent": "MeowProxy/27.0.1.1-alpha" },
    });
    if (!res.ok) throw new Error(`subscription fetch failed: HTTP ${res.status}`);
    const body = await res.text();
    // Deliberately do not echo the subscription URL back to callers:
    // it is a credential and must not end up in logs or UI state.
    return parseSubscription(body);
  }

  return { decodeSubscriptionBody, parseSubscription, fetchSubscription };
});
