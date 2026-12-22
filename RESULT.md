# Phase 1 実装結果

## Phase 1-1 環境とプロジェクト

- JDK 21 を確認。Gradle 8.9 Wrapper、AGP 8.7.3、Kotlin 2.0.21 で Android プロジェクトを構成。
- Android SDK Command-line Tools 23.0 を導入し、ライセンスに同意。Android 35、Build Tools 35.0.0、Platform Tools を導入。
- アプリ名 KonomiTV Viewer、applicationId `jp.qko.konomitvviewer`、minSdk 26、compileSdk / targetSdk 35。

## Phase 1-2 設定ストアと API

- 接続先の入力値と正規化した URL、Cloudflare Access、ユーザー名とログイン状態を管理。
- 接続先 URL が変わると以前のパスワードとアクセストークンを削除する。API と画像の HTTP リダイレクト応答はエラーとして扱う。
- パスワード、アクセストークン、Cloudflare Client Secret はアプリ専用の SharedPreferences に平文で保存。Android Keystore による暗号化は未実装。アプリのバックアップは無効。
- 実装した API
  - `GET /api/version`
  - `POST /api/users/token` (OAuth2 フォーム)
  - `GET /api/users/me` (ログイン済みの場合は Bearer)
  - `GET /api/channels`
  - `GET /api/channels/{id}/logo` (画像バイト列)
  - `GET /api/videos?order=desc&page=N`
  - `GET /api/videos/{id}`
  - `GET /api/videos/{id}/thumbnail` (画像バイト列)
- Phase 1 指定の API はすべて実装。配信、番組表、予約、管理操作、設定同期、実況などの API は後フェーズ。

## Phase 1-3 画面

- テレビ、録画、マイページの順で表示。マイページでは「保存」で URL と Cloudflare Access の変更を確定する。ログインは保存済みの接続先を使用する。
- テレビはチャンネル名と局ロゴを表示し、引っ張って更新できる。録画はサムネイル、タイトル、日時、長さを表示し、スクロールで30件ごとの次ページを追加する。画像には Coil を使用。
- テレビ・録画の項目をタップするとプレースホルダを表示する。ライブ・録画再生、番組表、予約、設定同期、ゴミ箱、履歴、字幕、実況は未実装。

## ビルドと確認

- `./gradlew assembleDebug` 成功。
- APK: `app/build/outputs/apk/debug/app-debug.apk` (10,503,128 バイト、10.02 MiB)。
- APK の署名、applicationId、minSdk 26、targetSdk 35 を確認。
- Mi MIX 2 (Android 15) とローカルのモックサーバーで確認。URL の保存前後、設定とログイン状態の再起動後の復元、ログイン・ログアウト、Cloudflare Access ヘッダー付きの一覧・画像リクエスト、テレビの引っ張り更新、HTTP 503 表示と再試行、録画の2ページ目と両プレースホルダを検証した。
- 実運用の KonomiTV サーバーとの接続は未検証。
