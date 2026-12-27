<div align="center">

<img src="logo.png" width="128" alt="MeowProxy logo">

# MeowProxy

**通知を時間どおりに届けるプロキシクライアント。**

Windows + Android プロキシクライアント · ダークでモダンなUI · カード型ノードリスト

[中文](README.md) | [English](README.en.md) | [日本語](README.ja.md) | [한국어](README.ko.md) | [Русский](README.ru.md)

現在のバージョン：**27.0.1-alpha**（アルファ版）

</div>

> [!IMPORTANT]
> MeowProxy は現在 **MVP の骨組み段階**で、UI とコアロジックは
> 動作・テスト済みですが、sing-box コアはまだ同梱されていないため、メインの
> クライアントとしてはまだ使えません。進捗は下の
> [未完成項目](#-未完成項目)をご覧ください。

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
- **pool-filter ワンタップ取込入口**：自家製ノードプールと連携
  （公開URLは `windows/renderer/app.js` の `POOL_FILTER_URL` で設定。
  ソースに個人用サブスクリプションは埋め込まれていません）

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
│   └── renderer/         # オリジナルのダークUI、ブラウザでプレビュー可能
└── android/              # Kotlin + Jetpack Compose + VpnService
    └── app/src/main/java/com/even/meowproxy/
        ├── MainActivity.kt    # カードUI、取込ダイアログ、モード切替
        ├── MeowVpnService.kt  # TUN構築、静かな常駐通知
        ├── Node.kt            # リンク / サブスクリプション解析
        └── SingBoxConfig.kt   # sing-box 設定生成
```

プロキシコアにはオープンソースの
[sing-box](https://github.com/SagerNet/sing-box) を統合予定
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

- [ ] sing-box コア統合：Windows に `sing-box.exe` 同梱、Android に libbox AAR を追加し
      TUN fd + 設定を渡す
- [ ] Windows システムプロキシ切替（非TUNモード）、自動起動、トレイアイコン
- [ ] Android バックグラウンドでのサブスクリプション取得、遅延測定、通信量統計
- [ ] Clash YAML サブスクリプション解析
- [ ] ノードの永続化、サブスクリプション自動更新
- [ ] pool-filter 公開URL設定とワンタップ取込の実機テスト
- [ ] アプリアイコン組み込み（ロゴ完成済み、`logo.svg` / `logo.png`）、署名（Windows コード署名、Android keystore）
- [ ] Gradle Wrapper、CIでのビルド検証


## 補足

- オリジナル実装です。sing-box コアは上流のオープンソースプロジェクトで、
  そのライセンスに従います。
- 実際のサブスクリプションリンクやトークンは埋め込まれていません。
  サンプルノードは example.com のプレースホルダーです。
- 公式サイト準備中：meowproxy.github.io。

---

<div align="center">

**MeowProxy** — 見やすいUI、時間どおりの通知。

</div>


## 作者にミルクティーを

MeowProxy は無料のオープンソースプロジェクトです。役に立ったら、任意の寄付を歓迎します。金額は自由で、寄付なしでも全く問題ありません。

USDT（TRC20）：`TQeLTmvy2UdTZgmjM48YZR9ZvXontHFJhS`

必ず TRC20 ネットワークを選んでください。間違えると資産を失う可能性があります。

> **注記**：MeowProxy はプロキシクライアントツールのみで、内蔵ノードは提供しません。ノードはユーザーが自身でインポートしてください。
