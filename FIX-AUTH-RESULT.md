# 認証ヘッダー修正結果

[ApiClient.kt](app/src/main/java/jp/qko/konomitvviewer/ApiClient.kt) の変更差分を確認し、指示書の範囲内で以下を修正した。

- `request()` の両オーバーロードで `authorized` の既定値を `true` に変更した。ログイン状態では Bearer トークンを送信し、未ログイン時は既存の条件で付与を省略する。
- `POST /api/users/token` では `authorized = false` を明示した。
- `playbackCalls()` でアクセストークンが空でない場合に Cloudflare Access のヘッダーマップへ Bearer ヘッダーを追加した。ライブ MPEG-TS と録画 HLS の再生リクエストには、`PlaybackCalls` の既存の同一オリジン判定を通じて付与する。

## ビルド

- `./gradlew assembleDebug` は終了コード 0 で成功した（`BUILD SUCCESSFUL in 1m 26s`）。
- APK は [app-debug.apk](app/build/outputs/apk/debug/app-debug.apk)（15,662,120 バイト）。ZIP 整合性を確認した。
- ビルド時に SDK XML バージョンの警告が出た。
- 本番サーバーでの API 応答と実機での再生は未検証。
