<div align="center">

<img src="logo.png" width="128" alt="MeowProxy logo">

# MeowProxy

**A proxy client that keeps notifications on time.**

Windows + Android proxy client · Dark modern UI · Card-based node list

[中文](README.md) | [English](README.en.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Русский](README.ru.md)

Current version: **27.0.1-alpha** (alpha)

</div>

> [!IMPORTANT]
> MeowProxy is currently an **MVP skeleton**. The UI and core
> logic run and are tested, but the sing-box core is not bundled yet, so it
> can't be your daily driver just yet. See
> [Unfinished work](#-unfinished-work) for the current status.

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
- **pool-filter one-tap import entry**: hooks into our own node pool
  (publish URL configured via `POOL_FILTER_URL` in
  `windows/renderer/app.js`; no private subscriptions baked into the source)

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
│   └── renderer/         # Original dark UI, previewable in a browser
└── android/              # Kotlin + Jetpack Compose + VpnService
    └── app/src/main/java/com/even/meowproxy/
        ├── MainActivity.kt    # Card UI, import dialog, mode switch
        ├── MeowVpnService.kt  # TUN setup, quiet persistent notification
        ├── Node.kt            # Link / subscription parsing
        └── SingBoxConfig.kt   # sing-box config generation
```

The proxy core will integrate the open-source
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

- [ ] sing-box core integration: bundle `sing-box.exe` on Windows; add the
      libbox AAR on Android and hand it the TUN fd + config
- [ ] Windows system-proxy toggle (non-TUN mode), autostart, tray icon
- [ ] Android background subscription fetch, latency probing, traffic stats
- [ ] Clash YAML subscription parsing
- [ ] Node persistence, subscription auto-update
- [ ] pool-filter publish URL + one-tap import end-to-end test
- [ ] App-icon integration (logo done, see `logo.svg` / `logo.png`), signing (Windows code signing, Android keystore)
- [ ] Gradle Wrapper, CI-verified builds


## Notes

- Original implementation; the sing-box core is an upstream open-source
  project under its own license.
- No real subscription links or tokens are baked in; sample nodes use
  example.com placeholders.
- Official site in preparation: meowproxy.github.io.

---

<div align="center">

**MeowProxy** — clear interface, notifications on time.

</div>


## Buy the author a milk tea

MeowProxy is free and open source. If it helped you, a voluntary tip is welcome — any amount, and no tip is perfectly fine too.

USDT (TRC20): `TQeLTmvy2UdTZgmjM48YZR9ZvXontHFJhS`

Please make sure to choose the TRC20 network; sending on the wrong network may lose the funds.

> **Note**: MeowProxy is only a proxy client tool and does not provide any built-in nodes. Users must import their own subscription or node links.
