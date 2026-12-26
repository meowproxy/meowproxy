// Subscription import: URL fetch or pasted text.
// Accepts plain link lists and base64-encoded subscription bodies.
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

  function decodeSubscriptionBody(body) {
    const text = String(body).trim();
    if (looksLikeLinks(text)) return text;
    // Whole-body base64 (the common subscription format).
    const compact = text.replace(/\s+/g, "");
    if (/^[A-Za-z0-9+/=_-]+$/.test(compact)) {
      try {
        const decoded = parser.b64decode(compact);
        if (looksLikeLinks(decoded)) return decoded;
      } catch { /* fall through */ }
    }
    return text;
  }

  function parseSubscription(body) {
    return parser.parseLinks(decodeSubscriptionBody(body));
  }

  async function fetchSubscription(url, fetchImpl) {
    const doFetch = fetchImpl || (typeof fetch !== "undefined" ? fetch : null);
    if (!doFetch) throw new Error("no fetch implementation available");
    const res = await doFetch(url, {
      headers: { "User-Agent": "MeowProxy/0.1" },
    });
    if (!res.ok) throw new Error(`subscription fetch failed: HTTP ${res.status}`);
    const body = await res.text();
    return { ...parseSubscription(body), sourceUrl: url };
  }

  return { decodeSubscriptionBody, parseSubscription, fetchSubscription };
});
