# v1.37 (38) リモコン専用キーと録画メニュー

前便の戻る2回での終了確認とバージョンを維持した。今回の変更は `app/src/main/java/jp/qko/konomitvviewer/` 内の3ファイル。

- `MainActivity.kt` で各タブの GUIDE（CH LIST）と TV_INPUT（TTX）を既存の下部ナビゲーションに渡し、それぞれ番組表と IPTV に切り替える。テレビの INFO（INPUT）は既存の LiveProgramPanel を開き、再押下または戻るで閉じる。キーリピートでは再実行しない。
- `CatalogPage.kt` でフォーカス中の一覧項目を取得する。録画の INFO は選択モード中も既存の録画詳細を開く。テレビでは視聴中のライブを優先し、ライブ再生がなければフォーカス中のチャンネルを使う。対象がない場合は何も開かない。
- `RecordingToolbar.kt` で録画の長押しメニューを縦並びのボタンを持つ Material ダイアログに変更した。決定長押し、タッチ長押し、既存の MENU（m）操作で開き、「複数選択」に初期フォーカスを置く。上下で「削除」と行き来し、決定で既存処理へ進み、戻るで閉じる。開く前から押されていたキーのリピートと解放は無視する。複数選択中の長押しは従来どおり選択を切り替える。

## 範囲と確認事項

- テレビの番組情報は既存のキャッシュと一覧データを使用する。番組の切り替わり直後などは一覧更新まで古い情報が表示される場合がある。
- 全画面再生、通信、設定キー、API は変更していない。実機でのリモコン操作は未確認。

## 検証結果

- `./gradlew assembleDebug testDebugUnitTest` 成功（3分43秒）。SDK XML と変更対象外の非推奨 API に関する警告あり。
- `app/build/outputs/apk/debug/app-debug.apk` を生成。同ディレクトリの `output-metadata.json` で versionName 1.37、versionCode 38 を確認。
- `git diff --check` 成功。
