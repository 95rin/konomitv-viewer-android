# v1.36 修正結果（M1）

## 変更内容
`IptvPlaybackActivity.kt` に `onWindowFocusChanged()` を追加した。親クラスの処理後、フォーカスが戻ったときだけ `updateLayout()` を呼び、横画面ではシステムバーを隠し、縦画面では表示する既存の制御を再適用する。

今回のコード変更はこのファイルのみ。versionCode 37 / versionName 1.36 を維持し、再生経路・画質・設定キー・レイアウト・文言は変更していない。

## PiP 中の動作
既存の `updateLayout()` は `if (inPip) return` でシステムバーのコントローラーを取得する前に終了する。この処理を維持し、PiP 中はフォーカスが戻ってもバーを操作しないことをコード上で確認した。

## 検証
`./gradlew assembleDebug` は成功（BUILD SUCCESSFUL in 2m 3s、終了コード 0）。`app/build/outputs/apk/debug/app-debug.apk` を生成した。変更対象外のファイルで非推奨 API の警告が出た。実機での動作確認は未実施。
