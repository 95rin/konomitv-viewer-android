# M1 修正結果（v1.20 / versionCode 21）

## 変更内容

変更したソースは `app/src/main/java/jp/qko/konomitvviewer/SettingsPage.kt` のみ。差分は以下の3か所。

- 138行目で `refreshSync` に `forceReset: Boolean = false` を追加。
- 148行目で既存の `sync.identity == account && sync.enabled` ガード内の条件を `forceReset || settings.clientSettings != before` に変更。
- 234行目で明示的なログイン成功時だけ `refreshSync(adopt = true, forceReset = true)` を呼ぶ。

起動時と同期トグルON時は既定値のまま。バージョン、署名設定、P11、R8、ABI、画面デザイン、文言に変更なし。本番サーバーのファイル操作なし。

## 検証結果

- `./gradlew --offline test :app:assembleDebug` は BUILD SUCCESSFUL（2分53秒）。テスト結果XMLを集計し、Debug・Release ともに9クラス33件すべて合格。失敗・エラー・スキップ各0件。
- 最終APKは `app/build/outputs/apk/debug/app-debug.apk`（15,499,275 バイト）。
- 最終APKと `phase-b-backups/step-0/app-debug.apk` をそれぞれ `apksigner verify --print-certs` で検証。両方の Android Debug 署名証明書の SHA-256 は指定値 `4bc78f9814fef9f7c02e675fe9a398cfbbb61a68d039ce74c38b6860ed1608a0` と一致。
- Black Shark に `adb -s 8b25cbb7 install -r app/build/outputs/apk/debug/app-debug.apk` を実行し、Success を確認。

## コード確認（実機でのログイン操作は未実施）

1. **同一アカウントへの再ログイン**　ログアウト時の `SettingsStore.clearLogin()` はパスワードとトークンを削除し、利用者設定を保持する。再ログインで `api.login()` が成功し、同期処理後もアカウントが同じで同期ONなら、`forceReset` が真のため設定比較を行わず `onConnectionSaved()` に到達する。MainActivity 側で API 接続、番組表、チャンネル、録画をリセットし、表示中のタブに応じて再読込する。同期OFFのままならガードを通らない。
2. **起動時の設定不変同期**　初期化時（135行目）の `refreshSync(adopt = true)` は `forceReset` が偽。同期前後の設定が同じなら条件全体が偽となり、`onConnectionSaved()` を呼ばない。P1 のスキップを維持する。
