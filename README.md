# MuseVoiceBridge (Android)

Windows PC 上で稼働する「Muse Live2D Bridge v3」（Port 8767）と連携し、スマホ側でバックグラウンド音声再生、チャット対話、マイク音声入力、ボイス切替を行う Android アプリケーションです。

詳細な開発ロードマップおよび将来フェーズの計画については [ROADMAP.md](ROADMAP.md) をご参照ください。


PC↔スマホ↔Muse の共有約束事（API・SSE・タグ辞書・アバター宣言・認証境界）は [CONTRACT.md](CONTRACT.md)（正本は MuseLive2D 側、こちらは同一コピー＋機械可読版 `contract.json`）。契約に触れる変更は両リポジトリ同時に更新すること。

---

## 📱 主な機能仕様

### 第1段階機能（バックグラウンド通信・音声再生基盤）
* **フォアグラウンドサービスによるバックグラウンド音声再生**:
  * `ForegroundService` (`foregroundServiceType="mediaPlayback"`) で常駐し、通知バーに表示。
  * 画面消灯中や、前面で別アプリ（本家 Muse アプリ等）を操作している裏でも `ExoPlayer` で WAV 音声を連続キュー再生。
  * 通知バーから「ミュート / 解除」「再生停止」を操作可能。
* **常時接続 & 自動再接続**:
  * OkHttp SSE (`GET /api/events?client=phone`) で PC 側からのイベント（発話・状態・字幕等）を受信。
  * `ConnectivityManager.NetworkCallback` により Wi-Fi ⇄ 4G/5G 回線切り替えを自動検知し、指数バックオフ（1s → 2s → 5s → 15s）で自動再接続。
  * 15 秒ごとに `POST /api/heartbeat` を送信し、PC 側のオンライン判定を維持。
* **接続先プロファイル切替 & 永続化**:
  * 「外出先 / 通常 (Tailscale Funnel HTTPS)」「自宅 Wi-Fi 直結 (LAN HTTP)」「カスタム URL」の切替および設定値を `DataStore Preferences` に保存。

### 第1.5段階機能（チャット対話・マイク入力・ボイス設定）
* **チャット送信 & 会話ログ表示**:
  * `BridgeEventBus` を介して最新 30 件の会話ログ（ユーザー発話・Muse 返答・システム通知）をリアルタイムにスクロール表示。
  * `POST /api/talk` を専用クライアント (`readTimeout`: 130秒) で送信し、思考中ステータスを同期表示。
  * `GET /api/channels` より窓口（チャンネル）一覧を取得し切替可能。
* **ボイスタイプ切替**:
  * `GET /api/voice` および SSE `voice_changed` イベントよりボイス（女性 `muse` / 男性 `muse-male`）一覧を取得し、ヘッダのチップから `POST /api/voice` で即座に変更。
* **スマホのマイク音声入力 (`SpeechRecognizer`)**:
  * `android.speech.SpeechRecognizer` (`ja-JP`, partial results 対応) を使用した音声入力。
  * マイク起動時に自分の声を拾わないよう再生中音声を自動停止。
  * 途中認識結果のリアルタイム表示。
  * 「音声自動送信」ON/OFF スイッチを搭載（ON 時は確定と同時に自動送信、OFF 時はテキスト確認・編集後に送信）。
* **UI 整理**:
  * メイン画面を「ステータスバー ＋ 会話ログ ＋ 入力欄 ＋ マイク」の対話中心 UI に整理。
  * 接続設定（プロファイル切替・URL・トークン）は上部ヘッダーの⚙（歯車）アイコンからダイアログで開閉。

---

## 📂 ファイル構成

```
MuseVoiceBridge/
├── app/
│   ├── build.gradle.kts                         # アプリビルド設定
│   └── src/main/
│       ├── AndroidManifest.xml                  # 権限・Service/Activity宣言
│       └── java/com/muse/voicebridge/
│           ├── api/
│           │   └── BridgeApiClient.kt           # HTTP APIクライアント (/api/talk, channels, voice, stop)
│           ├── bus/
│           │   └── BridgeEventBus.kt            # 状態・イベント・会話ログ共有バス (StateFlow/SharedFlow)
│           ├── data/
│           │   └── ProfileStore.kt              # 接続先プロファイル設定保存 (DataStore Preferences)
│           ├── model/
│           │   └── Models.kt                    # データモデル・イベント定義
│           ├── service/
│           │   └── MuseBridgeService.kt         # フォアグラウンドサービス (ExoPlayer, SSE, 再接続, Heartbeat)
│           ├── speech/
│           │   └── SpeechRecognizerHelper.kt    # 音声認識ヘルパー (SpeechRecognizer)
│           └── ui/
│               ├── MainActivity.kt              # メイン画面 Compose UI (チャット, マイク, 設定ダイアログ)
│               └── theme/
│                   ├── Color.kt                 # Material3 カラー定義
│                   ├── Theme.kt                 # テーマ設定
│                   └── Type.kt                  # タイポグラフィ設定
├── build.gradle.kts                             # ルートビルド設定
├── gradle/
│   └── libs.versions.toml                       # バージョンカタログ (依存関係一括管理)
├── ROADMAP.md                                   # 開発ロードマップ ＆ 今後の実装計画
└── settings.gradle.kts                          # プロジェクト設定
```

---

## ⚙ 動作環境・開発環境
* **Minimum SDK**: 26 (Android 8.0 Oreo 以上)
* **Target SDK / Compile SDK**: 37
* **Kotlin**: 2.2.10
* **Android Gradle Plugin (AGP)**: 9.5.3
* **Jetpack Compose BOM**: 2026.02.01
