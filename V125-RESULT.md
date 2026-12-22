# KonomiTV Viewer v1.25 実装結果

## 変更点

- `app/build.gradle.kts` の versionCode を 26、versionName を 1.25 に更新。
- `app/src/main/java/jp/qko/konomitvviewer/CatalogPage.kt` に純粋な状態遷移関数 `SwipePhase.move` を追加。DOWN 時に RecyclerView が IDLE の場合のみ追跡を開始し、MOVE 中のスクロール状態では打ち切らない。
- DOWN からの累積移動量で、横移動がタッチスロップを超え、かつ縦移動の2倍を超えると親のインターセプトを禁止する。縦移動がスロップを超えて横移動以上なら追跡を終了。ロック後はスロップ内でも縦移動が横移動以上になると禁止を解除して終了する。確定前の長押しタイムアウトでも解除する。
- 横優位のまま56dp以上になると宛先を決め、端で宛先がなくてもタッチを消費してカードのクリックを防ぐ。タブ選択は UP 時のみ。複数指・CANCEL では破棄する。

## 単体テスト

`app/src/test/java/jp/qko/konomitvviewer/ChannelSwipeTest.kt` に6件追加。スロップと2対1の境界、スロップを超える下ブレと親への禁止要求、縦優位での終了、ロック後の縦方向への転換と解除、確定前後のタイムアウト、56dpでの宛先と端での消費を検証した。

`app/build/test-results/testDebugUnitTest/TEST-*.xml` 集計で既存55件と追加6件の計61件すべて成功。失敗・エラー・スキップはいずれも0件。

## ビルドと実機

- `./gradlew --offline testDebugUnitTest assembleDebug --max-workers=2` は BUILD SUCCESSFUL（2分31秒）。ログは `v125-build.log`。
- APK は `app/build/outputs/apk/debug/app-debug.apk`。同じディレクトリの `output-metadata.json` で versionCode 26 / versionName 1.25 を確認。
- Black Shark に `adb -s 8b25cbb7 install -r app/build/outputs/apk/debug/app-debug.apk` で上書きインストール成功。`adb -s 8b25cbb7 shell dumpsys package jp.qko.konomitvviewer` で versionCode=26 / versionName=1.25 を確認。
- 既存の `shared_prefs/viewer_settings.xml` の接続先は更新後も `http://127.0.0.1:18222`。既存の adb reverse は端末18222→ホスト18222、端末7020→ホスト17022の2件を維持。mock の新規作成・設定変更、回転設定の変更なし。
- 実機でのスワイプ操作検証は未実施。本番接続、GitHub リリース、Google ドライブ更新、出荷用コピーは行っていない。
