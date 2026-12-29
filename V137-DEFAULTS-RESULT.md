# v1.37 (38) 字幕・実況の初期設定

新規再生時は字幕と実況をともにオフに変更。バージョンは変更なし。

## 変更箇所

- `PlaybackActivity.kt` 156–157行で `captionsEnabled` と `commentsEnabled` の初期値を `false` に変更。
- `PlaybackActivity.kt` 268–269行で、保存状態がない場合と各キーがない場合の既定値を `false` に変更。保存値があれば従来どおり復元する。
- `PlaybackOverlay.kt` 31行で `commentsEnabled` の初期値を `false` に変更。

再生中のスイッチ操作と状態保存の処理は変更せず、永続化も追加していない。

## 検証

- `./gradlew assembleDebug` 成功（BUILD SUCCESSFUL）。変更箇所以外で非推奨 API の警告が3件。
- 対象2ファイルの `git diff --check` は問題なし。差分は上記5行のみ。
- 実機での動作確認は未実施。
