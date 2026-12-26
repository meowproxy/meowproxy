// Routing rule design, including the notification fix.
//
// Problem: when a proxy client routes push-notification channels through
// the proxy, switching nodes changes the exit IP, the long-lived push
// connection drops, and Telegram / other apps deliver notifications late
// or only after the app is opened.
//
// Strategy:
//  1. Push channels always go DIRECT (never through the proxy):
//     Apple APNs and Google FCM endpoints below.
//  2. Telegram API traffic goes through the proxy (it may be blocked
//     direct) but the selector keeps existing connections alive when the
//     node changes (interrupt_exist_connections: false), so the MTProto
//     long connection is not torn down on every switch.
//  3. urltest auto-selection uses a tolerance window so it does not flap
//     between similar nodes and churn connections.
(function (root, factory) {
  if (typeof module === "object" && module.exports) module.exports = factory();
  else root.ProxyRules = factory();
})(typeof self !== "undefined" ? self : this, function () {
  "use strict";

  const PUSH_DIRECT_DOMAINS = [
    // Apple Push Notification service
    "courier.push.apple.com",
    "api.push.apple.com",
    "api.development.push.apple.com",
  ];
  const PUSH_DIRECT_SUFFIXES = [
    ".push.apple.com",
    // Google Firebase Cloud Messaging
    "mtalk.google.com",
    "fcm.googleapis.com",
  ];

  // Domains that must stay on the proxy with keep-alive connections.
  const KEEPALIVE_PROXY_SUFFIXES = [
    ".telegram.org",
    ".t.me",
    ".telegra.ph",
  ];

  const PRIVATE_CIDRS = [
    "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
    "169.254.0.0/16", "::1/128", "fc00::/7", "fe80::/10",
  ];

  function buildRouteRules(mode) {
    // mode: "rule" | "global" | "direct"
    const rules = [
      { ip_cidr: PRIVATE_CIDRS, outbound: "direct" },
      // Notification fix #1: push channels bypass the proxy entirely.
      { domain: PUSH_DIRECT_DOMAINS, outbound: "direct" },
      { domain_suffix: PUSH_DIRECT_SUFFIXES, outbound: "direct" },
    ];
    if (mode === "direct") {
      rules.push({ network: ["tcp", "udp"], outbound: "direct" });
    }
    // In rule/global mode everything else falls through to the selector
    // (route.final), which keeps existing connections on node switch.
    return rules;
  }

  return {
    PUSH_DIRECT_DOMAINS,
    PUSH_DIRECT_SUFFIXES,
    KEEPALIVE_PROXY_SUFFIXES,
    PRIVATE_CIDRS,
    buildRouteRules,
  };
});
