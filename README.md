<div align="center">

<img src="logo.png" width="128" alt="MeowProxy logo">

# MeowProxy

**让通知准时到达的代理客户端。**

Windows + Android 代理客户端 · 深色现代 UI · 卡片式节点列表

[中文](README.md) | [English](README.en.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Русский](README.ru.md)

当前版本：**27.0.1-alpha**（测试版）

</div>

> [!IMPORTANT]
> MeowProxy 目前处于 **MVP 骨架阶段**，UI 和核心逻辑已经能跑、能测，
> 但 sing-box 内核还没打包进来，暂时不能当主力客户端用。具体进度见下方
> [未完成项](#-未完成项)。

## 项目背景

代理环境下常见的通知问题：Telegram 已收到消息，但通知延迟甚至不响，
打开应用后才集中弹出。原因是推送长连接经代理绕行，节点切换导致
出口 IP 变化时，连接会被中断。

MeowProxy 针对这一问题设计：**界面清晰，通知准时。**

## 功能

- **订阅导入**：URL 拉取、粘贴链接、base64 订阅体自动识别
- **六协议解析**：vmess / vless（含 Reality）/ trojan / ss（SIP002 + 旧格式）/ hysteria2 / tuic
- **卡片式节点列表**：选中状态与延迟一目了然
- **三种模式**：规则 / 全局 / 直连，一键切换
- **pool-filter 一键导入入口**：和自家节点池联动（发布地址在
  `windows/renderer/app.js` 的 `POOL_FILTER_URL` 配置，源码不内置任何私人订阅）

## 通知异常处理

核心设计位于 `core/rules.js`：

1. **推送通道直连**
   APNs（`*.push.apple.com`）和 FCM（`mtalk.google.com`、`fcm.googleapis.com`）
   不进入代理，DNS 同步使用本地解析。
2. **切换节点不断连**
   sing-box 的 selector / urltest 设置 `interrupt_exist_connections: false`，
   切换节点时保留现有连接，Telegram 长连接不受影响。
3. **防抖动**
   urltest 容差 50ms，避免在延迟相近的节点之间频繁切换。
4. **低打扰常驻通知**
   Android 常驻通知使用低重要性通道：无声、无横幅。

## 架构

```
proxy-client/
├── core/                 # 双端共享核心逻辑（JS，UMD，Node 可测 / Electron 可跑）
│   ├── parser.js         # 六协议链接解析
│   ├── subscription.js   # 订阅导入：URL / 粘贴 / base64
│   ├── rules.js          # 规则分流 + 通知异常处理
│   ├── singbox-config.js # sing-box 配置生成（集成接口）
│   ├── latency.js        # 节点测速接口（TCP 计时，可注入探针）
│   └── core.test.js      # 单元测试
├── windows/              # Electron 壳：窗口、IPC、sing-box 进程管理
│   ├── main.js / preload.js
│   └── renderer/         # 原创深色 UI，浏览器直接打开就能预览
└── android/              # Kotlin + Jetpack Compose + VpnService
    └── app/src/main/java/com/even/meowproxy/
        ├── MainActivity.kt    # 卡片 UI、导入弹窗、模式切换
        ├── MeowVpnService.kt  # TUN 建立、安静常驻通知
        ├── Node.kt            # 链接 / 订阅解析
        └── SingBoxConfig.kt   # sing-box 配置生成
```

代理内核计划集成开源 [sing-box](https://github.com/SagerNet/sing-box)
（打包时引入上游二进制/库，本仓库不包含内核源码）。UI 与逻辑均为原创实现，
没有复制任何现有客户端的代码或界面。

包名：Windows `meowproxy` / appId `com.even.meowproxy`；Android `com.even.meowproxy`。

## 构建与测试

核心逻辑测试（10 项，六协议解析、订阅、配置断言都在里面）：

```bash
node --test core/core.test.js
```

Windows（Electron，GitHub Actions 也能构建，示例见 `.github/workflows/build.yml`）：

```bash
cd windows
npm install
npm start        # 本地运行（需自备 sing-box.exe 放 resources/sing-box/）
npm run dist     # electron-builder 打 NSIS 安装包 + 便携版
```

Android（Android Studio 打开 `android/`，或补齐 Gradle Wrapper 后）：

```bash
cd android
./gradlew assembleDebug
```

## 📋 未完成项

- [ ] sing-box 内核集成：Windows 打包 `sing-box.exe`；Android 引入 libbox AAR，
      把 TUN fd + 配置交给内核
- [ ] Windows 系统代理开关（非 TUN 模式）、开机自启、托盘
- [ ] Android 订阅 URL 后台拉取、测速实现、流量统计
- [ ] Clash YAML 订阅格式解析
- [ ] 节点持久化存储、订阅自动更新
- [ ] pool-filter 发布地址配置与一键导入实测
- [ ] 应用图标接入（logo 已完成，见 `logo.svg` / `logo.png`）、签名（Windows 代码签名、Android keystore）
- [ ] Gradle Wrapper、CI 实测出包


## 说明

- 本项目为原创实现，内核 sing-box 为上游开源项目，遵循其许可证。
- 不内置任何真实订阅链接或 token，示例节点均为 example.com 占位。
- 官网筹备中：meowproxy.github.io。

---

<div align="center">

**MeowProxy** — 界面清晰，通知准时。

</div>

<details>
<summary>English summary</summary>

## MeowProxy (English summary)

A Windows + Android proxy client with a dark, modern, card-based UI — built
around one promise: **your notifications arrive on time**. Push channels
(APNs/FCM) always bypass the proxy, node switching never kills existing
connections (`interrupt_exist_connections: false`), and urltest uses a 50ms
tolerance to avoid flapping.

Currently at MVP-skeleton stage: UI and core logic (subscription import,
vmess/vless/trojan/ss/hysteria2/tuic parsing, rules, sing-box config
generation) work and are unit-tested (`node --test core/core.test.js`), but
the sing-box core is not bundled yet — see the TODO list above.
Full English version: [README.en.md](README.en.md).

</details>


## 请作者喝杯奶茶

MeowProxy 是免费开源项目。如果它帮到了你，欢迎自愿打赏，多少都是心意，不打赏也完全没关系。

USDT（TRC20）：`TQeLTmvy2UdTZgmjM48YZR9ZvXontHFJhS`

请务必选择 TRC20 网络，选错网络资产可能找不回来。

> **说明**：MeowProxy 只是一款代理客户端工具，不提供任何内置节点。节点需用户自行导入订阅或节点链接。
