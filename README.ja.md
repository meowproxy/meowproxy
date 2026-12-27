<div align="center">

<img src="logo.png" width="128" alt="MeowProxy logo">

# MeowProxy

**通知を時間どおりに届けるプロキシクライアント。**

Windows + Android プロキシクライアント · ピンク×ホワイトの萌えUI · カード型ノードリスト

[中文](README.md) | [English](README.en.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Русский](README.ru.md)

現在のバージョン：**27.0.1.1-alpha**（アルファ版）

</div>

> [!WARNING]
> **27.0.1.1-alpha はアルファ版**です。バグ・クラッシュ・未完成機能の可能性があります。自己責任で慎重にご利用ください。
> 公式サイト公開中：https://meowproxy.github.io ；ダウンロード：[Release 27.0.1.1-alpha](https://github.com/meowproxy/meowproxy/releases/tag/27.0.1.1-alpha)。
> Windows は購読取込と接続を確認済み（generate_204 = 204）、Android は取込と VPN 許可画面を確認済みです。

## ダウンロード

- 公式サイト：https://meowproxy.github.io
- Release：https://github.com/meowproxy/meowproxy/releases/tag/27.0.1.1-alpha （Windows インストーラー / ポータブルは未署名のため SmartScreen 警告の場合あり。Android APK は正式署名済みで、上書きアップグレード可能）

## 背景

プロキシ環境でよくある通知の問題：Telegram にメッセージは届いているのに
通知が遅れたり鳴らなかったりし、アプリを開くとまとめて届きます。原因は、
プッシュの常時接続がプロキシを経由し、ノード切替で出口 IP が変わると
接続が切断されることです。

MeowProxy はこの問題を前提に設計されています。
**見やすいUIと、時間どおりの通知。**

## 機能

- **サブスクリプション取込**：URL取得、リンク貼付け、base64形式の自動判定
- **6プロトコル解析**：vmess / vless（Reality含む）/ trojan /
  ss（SIP002 + 旧形式）/ hysteria2 / tuic
- **カード型ノードリスト**：選択状態と遅延が一目瞭然
- **3つのモード**：ルール / グローバル / ダイレクト、ワンタップ切替
- **pool-filter ワンタップ取込（計画中、入口は現在非表示）**：ノードは SSTP プロトコルで、現在の sing-box 1.13.13 コアは未対応（SSTP には sing-box 1.15+ が必要）。コア更新後に開放予定

> [!WARNING]
> **お知らせ：pool-filter ワンタップ取込入口は本バージョンでは未開放です（UIで非表示）。** ノードプールのノードは SSTP プロトコルで、現在の sing-box 1.13.13 コアは SSTP 未対応です（sing-box 1.15+ が必要）。本プロジェクトも現時点で SSTP 接続に対応していません。コア更新後に開放しますので、今使えると誤解しないでください。

## 通知異常への対応

中心となる設計は `core/rules.js` に実装されています：

1. **プッシュ経路はダイレクト**
   APNs（`*.push.apple.com`）と FCM（`mtalk.google.com`、
   `fcm.googleapis.com`）はプロキシに入らず、DNS もローカルで解決します。
2. **ノード切替でも接続を維持**
   sing-box の selector / urltest は
   `interrupt_exist_connections: false` で動作し、Telegram の常時接続が
   ノード切替を生き延びます。
3. **バタつき防止**
   urltest の許容差は 50ms。遅延が近いノード間を行ったり来たりして
   接続を振り回しません。
4. **控えめな常駐通知**
   Android の常駐通知は低重要度チャンネル：無音、バナーなし。

## アーキテクチャ

```
proxy-client/
├── core/                 # 共通コアロジック（JS、UMD。Nodeでテスト可、Electronで動作）
│   ├── parser.js         # 6プロトコルのリンク解析
│   ├── subscription.js   # サブスクリプション取込：URL / 貼付け / base64
│   ├── rules.js          # ルーティング + 通知異常対策
│   ├── singbox-config.js # sing-box 設定生成（連携インターフェース）
│   ├── latency.js        # ノード遅延測定インターフェース（TCP計時、注入可能）
│   └── core.test.js      # ユニットテスト
├── windows/              # Electronシェル：ウィンドウ、IPC、sing-boxプロセス管理
│   ├── main.js / preload.js
│   └── renderer/         # オリジナルのピンク×ホワイトUI、ブラウザでプレビュー可能
└── android/              # Kotlin + Jetpack Compose + VpnService
    └── app/src/main/java/com/even/meowproxy/
        ├── MainActivity.kt    # カードUI、取込ダイアログ、モード切替
        ├── MeowVpnService.kt  # TUN構築、静かな常駐通知
        ├── Node.kt            # リンク / サブスクリプション解析
        └── SingBoxConfig.kt   # sing-box 設定生成
```

プロキシコアにはオープンソースの
[sing-box](https://github.com/SagerNet/sing-box) を統合済み
（パッケージング時に上流のバイナリ/ライブラリを取り込む形で、
本リポジトリにコアのソースは含まれません）。
UI とロジックはオリジナル実装で、既存クライアントのコードや画面はコピーしていません。

パッケージ名：Windows `meowproxy` / appId `com.even.meowproxy`；
Android `com.even.meowproxy`。

## ビルドとテスト

コアロジックのテスト（10件：6プロトコル解析、サブスクリプション、設定アサーション）：

```bash
node --test core/core.test.js
```

Windows（Electron。GitHub Actions でもビルド可能、`.github/workflows/build.yml` 参照）：

```bash
cd windows
npm install
npm start        # ローカル実行（sing-box.exe を resources/sing-box/ に自前で配置）
npm run dist     # electron-builder：NSISインストーラー + ポータブル版
```

Android（Android Studio で `android/` を開く、または Gradle Wrapper 追加後）：

```bash
cd android
./gradlew assembleDebug
```

## 📋 未完成項目

- [x] sing-box コア統合（Windows sing-box.exe、Android libbox + VpnService）
- [x] Windows システムプロキシ、トレイ、CI ビルドと接続テスト
- [x] Android 購読取込、ピンク×ホワイトUI、VPN 許可フロー
- [x] Clash YAML 購読解析
- [x] 公式サイト公開、27.0.1.1-alpha Release 公開
- [x] アプリ内多言語UI（中文 / English / 日本語 / 한국어 / Русский）
- [x] パッケージ容量の削減（Android ABI別APK、Windows 最大圧縮 + Electron ロケール削減）
- [ ] pool-filter ワンタップ取込（入口非表示：ノードは SSTP で現在の sing-box 1.13.13 コア未対応、SSTP には sing-box 1.15+ が必要。コア更新後に開放）
- [x] 購読自動更新（6時間ごと）+ Windows ログイン時起動
- [x] 情報ページ（公式サイト / リポジトリ / フィードバックボット / ライセンス / 免責事項）
- [ ] Windows コード署名（Android APK は正式署名済み。Windows は未署名、SignPath のオープンソース無料署名を申請予定）
- [ ] 通信量統計と購読使用量 / 期限表示
- [ ] ノード遅延測定と並べ替え
- [ ] QRコードによる購読取込
- [ ] 設定バックアップとインポート/エクスポート
- [ ] Windows TUN モード
- [ ] アプリ別プロキシ / カスタムルーティング規則エディタ
- [ ] アプリ内アップデート確認
- [ ] ログビューア
- [ ] ダークモード
- [ ] iOS 版
- [ ] デュアルコア対応（Clash（mihomo）+ sing-box、対応プロトコルを拡大。注：mihomo も SSTP 未対応）

## 補足

- オリジナル実装です。sing-box コアは上流のオープンソースプロジェクトで、
  そのライセンスに従います。
- 実際のサブスクリプションリンクやトークンは埋め込まれていません。
  サンプルノードは example.com のプレースホルダーです。
- 公式サイト公開中：https://meowproxy.github.io 。

---

<div align="center">

**MeowProxy** — 見やすいUI、時間どおりの通知。

</div>


## 作者にミルクティーを

MeowProxy は無料のオープンソースプロジェクトです。役に立ったら、任意の寄付を歓迎します。金額は自由で、寄付なしでも全く問題ありません。

USDT（TRC20）：`TQeLTmvy2UdTZgmjM48YZR9ZvXontHFJhS`

必ず TRC20 ネットワークを選んでください。間違えると資産を失う可能性があります。

> **注記**：MeowProxy はプロキシクライアントツールのみで、内蔵ノードは提供しません。ノードはユーザーが自身でインポートしてください。

Code signing policy: [CODE_SIGNING_POLICY.md](CODE_SIGNING_POLICY.md) — Free code signing provided by SignPath.io, certificate by SignPath Foundation
