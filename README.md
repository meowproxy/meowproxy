<div align="center">

<img src="logo.png" width="128" alt="MeowProxy logo">

# MeowProxy

**让通知准时到达的代理客户端。**

Windows + Android 代理客户端 · 粉白萌系 UI · 卡片式节点列表

[中文](README.md) | [English](README.en.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Русский](README.ru.md)

当前版本：**27.0.1.1-alpha**（测试版）

</div>

> [!WARNING]
> **27.0.1.1-alpha 是 Alpha 测试版**，可能有 bug、闪退或功能不全，谨慎使用、自行承担风险。
> 官网已上线：https://meowproxy.github.io ；安装包见 [Release 27.0.1.1-alpha](https://github.com/meowproxy/meowproxy/releases/tag/27.0.1.1-alpha)。
> Windows 已实测导入订阅并连通（generate_204 返回 204）；Android 已实测导入订阅并弹出 VPN 授权。未完成项见下方。

## 下载

- 官网：https://meowproxy.github.io
- Release：https://github.com/meowproxy/meowproxy/releases/tag/27.0.1.1-alpha （Windows 安装包 / 便携版未签名，SmartScreen 可能警告；Android APK 已正式签名，升级安装无需先卸载）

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
- **pool-filter 一键导入（计划中，入口暂隐藏）**：节点为 SSTP 协议，当前 sing-box 1.13.13 内核不支持（SSTP 需 sing-box 1.15+），等内核升级后开放

> [!WARNING]
> **声明：pool-filter 一键导入入口本版暂未开放（界面中已隐藏）。** 节点池节点为 SSTP 协议，当前 sing-box 1.13.13 内核不支持 SSTP（需 sing-box 1.15+）；本项目目前也不支持 SSTP 连接。等内核升级后再开放该入口，请勿误以为现在能用。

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
│   └── renderer/         # 原创粉白 UI，浏览器直接打开就能预览
└── android/              # Kotlin + Jetpack Compose + VpnService
    └── app/src/main/java/com/even/meowproxy/
        ├── MainActivity.kt    # 卡片 UI、导入弹窗、模式切换
        ├── MeowVpnService.kt  # TUN 建立、安静常驻通知
        ├── Node.kt            # 链接 / 订阅解析
        └── SingBoxConfig.kt   # sing-box 配置生成
```

代理内核已集成开源 [sing-box](https://github.com/SagerNet/sing-box)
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

- [x] sing-box 内核集成（Windows 打包 sing-box.exe；Android libbox + VpnService）
- [x] Windows 系统代理、托盘、CI 实测出包与连通测试
- [x] Android 订阅导入、粉白 UI、VPN 授权流程
- [x] Clash YAML 订阅格式解析
- [x] 官网已上线、27.0.1.1-alpha Release 已发布
- [x] App 内多语言切换（中文 / English / 日本語 / 한국어 / Русский）
- [x] 安装包瘦身（Android 按架构拆包；Windows 最高压缩 + 精简 Electron 语言包）
- [ ] pool-filter 一键导入（入口暂隐藏：节点为 SSTP 协议，当前 sing-box 1.13.13 内核不支持，SSTP 需 sing-box 1.15+，等内核升级后开放）
- [x] 订阅自动更新（每 6 小时）+ Windows 开机自启
- [x] 关于页面（官网 / 仓库 / 反馈机器人 / 许可证 / 免责声明）
- [ ] Windows 代码签名（Android APK 已正式签名；Windows 暂未签名，计划申请 SignPath 开源免费签名）
- [ ] 流量统计与订阅用量 / 到期显示
- [ ] 节点延迟测速与排序
- [ ] 二维码扫码导入订阅
- [ ] 配置备份与导入导出
- [ ] Windows TUN 模式
- [ ] 分应用代理 / 自定义分流规则编辑
- [ ] 应用内检查更新
- [ ] 日志查看器
- [ ] 深色模式
- [ ] iOS 版本
- [ ] 双内核支持（Clash（mihomo）+ sing-box，扩大协议覆盖；注：mihomo 同样不支持 SSTP）

## 说明

- 本项目为原创实现，内核 sing-box 为上游开源项目，遵循其许可证。
- 不内置任何真实订阅链接或 token，示例节点均为 example.com 占位。
- 官网已上线：https://meowproxy.github.io 。

---

<div align="center">

**MeowProxy** — 界面清晰，通知准时。

</div>

<details>
<summary>English summary</summary>

## MeowProxy (English summary)

A Windows + Android proxy client with a pink-white, cute, card-based UI — built
around one promise: **your notifications arrive on time**. Push channels
(APNs/FCM) always bypass the proxy, node switching never kills existing
connections (`interrupt_exist_connections: false`), and urltest uses a 50ms
tolerance to avoid flapping.

Currently **27.0.1.1-alpha** (alpha test build — may have bugs/crashes, use with care).
Official site is live: https://meowproxy.github.io ; downloads are in
[Release 27.0.1.1-alpha](https://github.com/meowproxy/meowproxy/releases/tag/27.0.1.1-alpha).
Windows subscription import and connectivity are verified (generate_204 = 204);
Android import and VPN authorization prompt are verified. See the TODO list above.
Full English version: [README.en.md](README.en.md).

</details>


## 请作者喝杯奶茶

MeowProxy 是免费开源项目。如果它帮到了你，欢迎自愿打赏，多少都是心意，不打赏也完全没关系。

USDT（TRC20）：`TQeLTmvy2UdTZgmjM48YZR9ZvXontHFJhS`

请务必选择 TRC20 网络，选错网络资产可能找不回来。

> **说明**：MeowProxy 只是一款代理客户端工具，不提供任何内置节点。节点需用户自行导入订阅或节点链接。

## 代码签名政策

Windows 版计划通过 SignPath Foundation 开源免费签名。签名政策（角色、构建与人工批准流程）见 [CODE_SIGNING_POLICY.md](CODE_SIGNING_POLICY.md)。

Free code signing provided by SignPath.io, certificate by SignPath Foundation
