# v1.37 戻る2回で終了確認

## 変更ファイルと実装方式

- `app/src/main/java/jp/qko/konomitvviewer/MainActivity.kt` に AndroidX の `OnBackPressedDispatcher` を使った戻る処理を追加。戻る履歴のない下部ナビゲーションの各タブをルートとして扱う。詳細ダイアログや再生用 Activity は各画面の戻る処理を維持する。
- `app/build.gradle.kts` の versionName を 1.37、versionCode を 38 に更新。

初回は短い Toast で案内し、`SystemClock.elapsedRealtime()` で測った間隔が 2,000 ミリ秒以内なら終了確認を表示する。表示前にカウントを消去し、「終了する」を選んだ場合のみ `finishAndRemoveTask()` を呼ぶ。タブ変更時とウィンドウのフォーカス喪失時にもカウントと Toast を消去する。

## 実機での確認観点（未実施）

- ルートでリモコンの戻るを1回押すと案内だけが出る。2秒を超えて押すと再度案内が出る。
- 2秒以内の2回目で「終了しますか？」が開き、「終了する」で終了する。
- 「キャンセル」、外側タップ、戻るで閉じた後は次の1回で案内だけが出る。
- 詳細画面の戻るは詳細を閉じる。タブ変更や詳細表示を挟んだ場合は初回から数える。通常再生・IPTV 再生では従来の戻る動作を維持する。

## 検証結果

- `./gradlew assembleDebug` 成功（2分19秒）。`app/build/outputs/apk/debug/app-debug.apk` を生成。変更対象外の非推奨 API の警告あり。
- `app/build/outputs/apk/debug/output-metadata.json` で versionName 1.37、versionCode 38 を確認。
- `git diff --check` 成功。
