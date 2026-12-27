<div align="center">

<img src="logo.png" width="128" alt="MeowProxy logo">

# MeowProxy

**A proxy client that keeps notifications on time.**

Windows + Android proxy client · Pink-white cute UI · Card-based node list

[中文](README.md) | [English](README.en.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Русский](README.ru.md)

Current version: **27.0.1.1-alpha** (alpha)

</div>

> [!WARNING]
> **27.0.1.1-alpha is an alpha test build** — it may have bugs, crashes or incomplete features. Use with care at your own risk.
> Official site is live: https://meowproxy.github.io ; downloads: [Release 27.0.1.1-alpha](https://github.com/meowproxy/meowproxy/releases/tag/27.0.1.1-alpha).
> Windows subscription import and connectivity are verified (generate_204 = 204); Android import and VPN authorization prompt are verified. See unfinished work below.

## Download

- Official site: https://meowproxy.github.io
- Release: https://github.com/meowproxy/meowproxy/releases/tag/27.0.1.1-alpha (Windows installer / portable unsigned, SmartScreen may warn; Android APKs are release-signed, upgrades install over the old version)

## Background

A common problem behind a proxy: Telegram receives messages, but
notifications arrive late or not at all until the app is opened. Push
long-connections are routed through the proxy, and a node switch that
changes the exit IP breaks them.

MeowProxy is designed around that problem: **a clear interface, and
notifications on time.**

## Features

- **Subscription import**: URL fetch, pasted links, base64 subscription
  bodies auto-detected
- **Six protocols parsed**: vmess / vless (incl. Reality) / trojan /
  ss (SIP002 + legacy) / hysteria2 / tuic
- **Card-based node list**: selection state and latency at a glance
- **Three modes**: rule / global / direct, one tap to switch
- **pool-filter one-tap import (planned, entry hidden for now)**: the pool nodes use SSTP, which the current sing-box 1.13.13 core does not support (SSTP needs sing-box 1.15+); it will open after a core upgrade

> [!WARNING]
> **Notice: the pool-filter one-tap import entry is not open in this version (hidden in the UI).** The pool nodes use SSTP, which the current sing-box 1.13.13 core does not support (SSTP needs sing-box 1.15+); this project does not support SSTP connections yet. The entry will open after a core upgrade — please do not assume it works now.

## Notification handling

The core design lives in `core/rules.js`:

1. **Push channels go direct**
   APNs (`*.push.apple.com`) and FCM (`mtalk.google.com`,
   `fcm.googleapis.com`) never enter the proxy; DNS resolves locally too.
2. **Node switching keeps connections**
   sing-box selector / urltest run with
   `interrupt_exist_connections: false`, so Telegram's long connection
   survives a node switch.
3. **Anti-flapping**
   urltest tolerance is 50ms, so near-equal nodes don't bounce your
   connection back and forth.
4. **Low-key persistent notification**
   The Android persistent notification uses a low-importance channel:
   silent, no banners.

## Architecture

```
proxy-client/
├── core/                 # Shared core logic (JS, UMD; testable in Node, runs in Electron)
│   ├── parser.js         # Six-protocol link parsing
│   ├── subscription.js   # Subscription import: URL / paste / base64
│   ├── rules.js          # Routing rules + notification handling
│   ├── singbox-config.js # sing-box config generation (integration interface)
│   ├── latency.js        # Node latency probe interface (TCP timing, injectable)
│   └── core.test.js      # Unit tests
├── windows/              # Electron shell: window, IPC, sing-box process management
│   ├── main.js / preload.js
│   └── renderer/         # Original pink-white UI, previewable in a browser
└── android/              # Kotlin + Jetpack Compose + VpnService
    └── app/src/main/java/com/even/meowproxy/
        ├── MainActivity.kt    # Card UI, import dialog, mode switch
        ├── MeowVpnService.kt  # TUN setup, quiet persistent notification
        ├── Node.kt            # Link / subscription parsing
        └── SingBoxConfig.kt   # sing-box config generation
```

The proxy core integrates the open-source
[sing-box](https://github.com/SagerNet/sing-box) (upstream binary/library
added at packaging time; this repo contains no core source). UI and logic
are original work — no code or interface copied from existing clients.

Package names: Windows `meowproxy` / appId `com.even.meowproxy`;
Android `com.even.meowproxy`.

## Build & test

Core logic tests (10 cases: six-protocol parsing, subscriptions, config
assertions):

```bash
node --test core/core.test.js
```

Windows (Electron; also buildable on GitHub Actions, see
`.github/workflows/build.yml`):

```bash
cd windows
npm install
npm start        # Run locally (bring your own sing-box.exe in resources/sing-box/)
npm run dist     # electron-builder: NSIS installer + portable build
```

Android (open `android/` in Android Studio, or after adding the Gradle
Wrapper):

```bash
cd android
./gradlew assembleDebug
```

## 📋 Unfinished work

- [x] sing-box core integration (Windows sing-box.exe; Android libbox + VpnService)
- [x] Windows system proxy, tray, CI builds and connectivity test
- [x] Android subscription import, pink-white UI, VPN authorization flow
- [x] Clash YAML subscription parsing
- [x] Official site live, 27.0.1.1-alpha Release published
- [x] In-app multilingual UI (中文 / English / 日本語 / 한국어 / Русский)
- [x] Smaller packages (Android per-ABI APKs; Windows maximum compression + trimmed Electron locales)
- [ ] pool-filter one-tap import (entry hidden: nodes are SSTP, unsupported by the current sing-box 1.13.13 core; SSTP needs sing-box 1.15+, will open after a core upgrade)
- [x] Subscription auto-update (every 6 hours) + Windows launch at login
- [x] About page (site / repository / feedback bot / license / disclaimer)
- [ ] Windows code signing (Android APKs are release-signed; Windows not signed yet, SignPath free open-source signing planned)
- [ ] Traffic statistics and subscription usage / expiry display
- [ ] Node latency testing and sorting
- [ ] QR-code subscription import
- [ ] Config backup and import/export
- [ ] Windows TUN mode
- [ ] Per-app proxy / custom routing rule editor
- [ ] In-app update check
- [ ] Log viewer
- [ ] Dark mode
- [ ] iOS version
- [ ] Dual-core support (Clash (mihomo) + sing-box, to broaden protocol coverage; note: mihomo does not support SSTP either)

## Notes

- Original implementation; the sing-box core is an upstream open-source
  project under its own license.
- No real subscription links or tokens are baked in; sample nodes use
  example.com placeholders.
- Official site is live: https://meowproxy.github.io .

---

<div align="center">

**MeowProxy** — clear interface, notifications on time.

</div>


## Buy the author a milk tea

MeowProxy is free and open source. If it helped you, a voluntary tip is welcome — any amount, and no tip is perfectly fine too.

USDT (TRC20): `TQeLTmvy2UdTZgmjM48YZR9ZvXontHFJhS`

Please make sure to choose the TRC20 network; sending on the wrong network may lose the funds.

> **Note**: MeowProxy is only a proxy client tool and does not provide any built-in nodes. Users must import their own subscription or node links.

## Code signing policy

Windows builds are planned to be signed through the SignPath Foundation free
open-source program. See [CODE_SIGNING_POLICY.md](CODE_SIGNING_POLICY.md) for
the signing roles, build process, and manual approval flow.

Free code signing provided by SignPath.io, certificate by SignPath Foundation
