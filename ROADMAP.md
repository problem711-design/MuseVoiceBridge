# MuseVoiceBridge 開発ロードマップ ＆ 実装計画書

作成日: 2026-12-13
対象システム: Android アプリ（MuseVoiceBridge） / Windows PC ブリッジ（Muse Live2D Bridge v3） / 本家 Muse アプリ

---

## 📌 フェーズ別計画一覧

| フェーズ | 対象コンポーネント | 主なタスク・目標 | 状態 |
| :--- | :--- | :--- | :---: |
| **現在〜直近** | Android + PC Bridge + Muse | チャット・音声連携の完成＆実機結合動作検証 | 🚧 実施中 |
| **次フェーズ A** | PC Bridge + Android | アバターDL＆スマホ WebView Live2D アバター表示 | 📋 予定 |
| **次フェーズ B** | PC (Windows) | PC 側デスクトップビューア最終仕上げ (Tauri v2) | 📋 予定 |

---

## 🛠 詳細タスク仕様

### 1. 現在〜直近（チャット・音声の完成 ＆ 実機結合検証）
* **対象**: Android / PC Bridge / 本家 Muse アプリ
* **タスク詳細**:
  1. **PC Bridge 設定整理**:
     * `allow_phone_talk: true` の設定とトークン認証情報の整理。
  2. **Android 側実機動作検証**:
     * チャット送受信（`POST /api/talk`）の結合テスト（レスポンスタイムアウト 130 秒動作確認）。
     * ボイス切替（`muse` / `muse-male`）の `POST /api/voice` ＆ SSE 連動確認。
     * スマホマイク音声入力 (`SpeechRecognizer`) の実機動作、自動送信 ON/OFF の使い勝手検証。
  3. **PC / Muse 側ステップ5検証**:
     * 短文＆演技タグの設定 ＋ 本家 Muse アプリの音声ミラー設定。
     * 読み上げルール（8文実測）の調整。
     * 既存サイドチャット UUID 合流可否のテスト。

---

### 2. 次フェーズ A（アバターDL ＋ スマホ表示）
* **対象**: PC Bridge (Port 8767) / Android
* **タスク詳細**:
  1. **PC Bridge API 拡張 (Port 8767)**:
     * `GET /api/avatar/manifest` (アバター一覧・メタデータ・バージョン情報) の追加。
     * `GET /api/avatar/bundle/{id}.zip` (Live2D モデル・テクスチャ・モーション ZIP 配布) の追加。
  2. **Android アバター管理画面**:
     * アバター一覧表示、ダウンロード進捗管理、キャッシュ更新・削除・選択 UI の実装。
  3. **WebView Live2D ビューア & BridgeEventBus 連携**:
     * `WebViewAssetLoader` を使用した安全なローカルアバターモデル読み込み。
     * `MuseBridgeService` の `BridgeEventBus.events`（`SharedFlow`）と WebView を接続。
     * 口パク（`evaluateJavascript`）、表情・モーション同期、キャラ横の漫画風吹き出し表示を実装。
     * **バックグラウンド分離維持**: アプリがバックグラウンドに回った際は WebView を休止させてリソースを節約しつつ、音声ストリーミング（ExoPlayer）および SSE 受信は継続。

---

### 3. 次フェーズ B（PC側の最終仕上げ）
* **対象**: PC (Windows)
* **タスク詳細**:
  1. **PC 版デスクトップビューア (Tauri v2)**:
     * 背景透過（Transparent）、枠なし（Borderless）、最前面表示（Always on Top）、画面左下常駐化。
     * クリックスルー無し（UI操作可能）＆ システムトレイ（タスクトレイ）メニュー化。
  2. **音声入力・その他整備**:
     * 必要に応じて PC 側の音声入力（Win + H 等）環境の整備。

---

## 🔄 状態・設計方針の維持
* `MuseBridgeService`（通信・バックグラウンド音声再生・Notification・再接続）と `BridgeEventBus` と `UI` の層分離設計を厳格に維持。
* アバター表示追加時もバックグラウンド音声再生および SSE 受信の安定性を最優先とする。
