# M1 修正ブリーフ（KonomiTV Viewer v1.20 差し替え）

作業ディレクトリ: ~/konomitv-viewer-android（v1.20 / versionCode 21、Phase B 実装後）

## 目的
コードレビュー指摘 M1 の修正のみ行う。ユーザーの決定：**明示的なログインが成功したときに限って、従来どおり（v1.19 と同じ）リセット経路を通す。**

## 現状（SettingsPage.kt）
- Phase B の P1 で `refreshSync(adopt)` は、同期後に `settings.clientSettings` が `before` と同じなら `onConnectionSaved()` を呼ばなくなった（139-149 行目付近）。
- `login()` 成功時は `refreshSync(adopt = true)` を呼ぶ（234 行目付近）。
- ログアウトは `clearLogin()` で token のみ消去し `clientSettings` は残るため、同期 ON で同一アカウントに再ログインすると設定が一致し、リセット（`MainActivity.onConnectionSaved` 経由の `api.resetConnections()`・`timetable.reset()`・各タブ再読込）が走らない。これが M1 の挙動変更。

## 修正内容
1. `refreshSync` に「ログイン成功経由かどうか」を表す引数を追加する（例：`forceReset: Boolean = false`）。
2. `login()` の成功経路からの呼び出しだけを `forceReset = true` で呼ぶ。
3. `refreshSync` 内の `onConnectionSaved()` 呼び出し条件を `forceReset || settings.clientSettings != before` にする。呼び出し位置とガード（`sync.identity == account && sync.enabled` の内側）は現状のまま変えない（同期 OFF のログインでリセットしない点も含め v1.19 の挙動と一致させるため）。
4. 他の呼び出し元は `forceReset = false` のまま：初期化時の `refreshSync(adopt = true)`（135 行目付近、起動時の P1 スキップ維持）、同期トグル ON 時の `refreshSync()`（128 行目付近）。
5. 判定は「ログイン成功」というイベントで効かせること。設定 JSON の比較結果に依存させない（forceReset は比較とは独立に onConnectionSaved を呼ぶ）。

## 禁止事項
- M1 以外の挙動変更禁止。色・デザイン・文言の変更禁止。
- バージョンは versionCode 21 / versionName "1.20" のまま変更しない。
- P11・R8・ABI 変更禁止。本番サーバー側のファイルには一切触らない。
- 署名は従来の debug 経路のまま。

## 検証（すべて実施し、結果を記録すること）
1. `./gradlew --offline test :app:assembleDebug` を実行し、単体テスト 9 クラス 33 件が全件合格することと、ビルド成功を確認する。
2. `apksigner verify --print-certs` で最終 APK（app/build/outputs/apk/debug/app-debug.apk）の署名 SHA-256 がベースライン `4bc78f9814fef9f7c02e675fe9a398cfbbb61a68d039ce74c38b6860ed1608a0` と一致することを確認する（ベースライン APK は phase-b-backups/step-0/app-debug.apk）。
3. 最終 APK を Black Shark に `adb install -r` する。
4. コード確認（コードを追って結果に明記する）：
   - ① ログアウト → 同一アカウント再ログイン（ログイン成功）で、forceReset 経由で onConnectionSaved() に到達する。
   - ② 起動時の設定不変同期（初期化経由）では P1 スキップが維持され、onConnectionSaved() に到達しない。

## 成果物
- 結果を `FIX-M1-RESULT.md` に記録する：変更ファイルと変更要点、テスト結果、最終 APK のパスとサイズ、署名確認結果、上記コード確認 2 点の結果。
