> [!WARNING]
> **Alpha 测试版警告：这不是正式版。** 27.0.1.2-alpha 可能存在 Bug、闪退、连接失败或功能不完整等问题，请勿在重要场景中依赖它；遇到问题请到 Issues 反馈。下载和安装即表示你了解并接受 Alpha 测试版的风险。Windows 安装包未签名，SmartScreen 可能警告；Android APK 已正式签名，可覆盖升级。
>
> **Alpha warning: this is not a stable release.** 27.0.1.2-alpha may contain bugs, crashes, connection failures, or incomplete features. Do not rely on it for anything important, and please report problems in Issues. Windows builds are unsigned (SmartScreen may warn); Android APKs are release-signed and install over the old version.

## MeowProxy 27.0.1.2-alpha

粉白界面的 Windows + Android 代理客户端，注重通知不异常：推送通道直连、切换节点不断开已有连接。

- **Windows**：安装版（Setup）与便携版，未签名，首次运行 SmartScreen 可能弹出提示，确认来源后选择“仍要运行”。
- **Android**：按架构拆分的 APK（arm64-v8a / armeabi-v7a / x86_64 / universal），大多数手机选 arm64-v8a；首次连接需同意系统 VPN 授权弹窗。
- MeowProxy 只是代理工具，**不提供任何内置节点**，请导入你自己的订阅。
- 官网：https://meowproxy.github.io
- 反馈：https://t.me/meowproxy_feedback_bot

### 本版更新

- sing-box 内核升级到 **1.15.0-beta.3**（beta 内核，可能有兼容问题，遇到异常请先反馈），**开放 pool-filter 一键导入**：节点池的 SSTP 节点现在可以直接导入连接（节点为公开免费池，质量与可用性不保证，住宅为估计值，请勿用于敏感用途）。

---

## English

A pink-and-white Windows + Android proxy client that keeps notifications working: push channels go direct, and switching nodes does not drop existing connections.

- **Windows**: Setup installer and portable build, unsigned. SmartScreen may warn on first run; verify the source, then choose "Run anyway".
- **Android**: APKs split by architecture (arm64-v8a / armeabi-v7a / x86_64 / universal); most phones should pick arm64-v8a. Accept the system VPN permission prompt on first connection.
- MeowProxy is only a proxy tool and **provides no built-in nodes**. Import your own subscription.
- Website: https://meowproxy.github.io
- Feedback: https://t.me/meowproxy_feedback_bot

### What's new

- Upgraded the sing-box core to **1.15.0-beta.3** (beta core; compatibility issues are possible, please report anything odd) and **enabled one-tap pool-filter import**: SSTP nodes from the public free pool can now be imported and connected directly (quality/availability not guaranteed; residential labels are estimates; do not use for sensitive purposes).

🎉 今天是 2026 年的最后一天，祝大家新年快乐，2027 年见！
🎉 It's the last day of 2026 — Happy New Year, see you in 2027!
