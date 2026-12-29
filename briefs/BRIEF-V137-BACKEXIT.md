# BRIEF V137: 戻る2回で終了確認ダイアログ

## 目的
KonomiTV Viewer for Android（jp.qko.konomitvviewer、現行 v1.36 / versionCode 37）に、リモコン操作時の誤終了を防ぐ「戻る2回押し→終了確認」を追加する。ユーザー指示（2026-12-29）。

## 要件
1. メイン画面（MainActivity のルート状態）で戻るキーを **2秒以内に2回** 押したら、終了確認ダイアログを表示する。
   - 文言: タイトル「終了しますか？」、メッセージ「KonomiTV Viewerを終了します」程度。ボタンは「終了する」「キャンセル」。
   - 「終了する」でアプリを終了（finishAndRemoveTask 等、通常の終了でよい）。
   - 「キャンセル」およびダイアログ外タップでは何もしない（1回目カウントもリセット）。
2. 1回目の戻る押下では、目立たない形で「もう一度押すと終了確認」と分かるフィードバックを出す（Toast「もう一度戻るを押すと終了確認を表示します」でよい）。
3. サブ画面・詳細画面など、通常の戻る遷移が存在する状態では従来どおりの戻る動作を優先し、この仕組みは働かせない（ルートでのみ有効）。
4. 再生画面（PlaybackActivity / IptvPlaybackActivity 等）には適用しない（対象は MainActivity のみ）。
5. ハードウェアの戻るキー（KEYCODE_BACK）と、画面内 UI の戻る操作の両方で一貫するのが望ましいが、必須はハードウェアキー経路。無理に UI 側まで広げない。

## 制約
- 変更は MainActivity 周辺の最小範囲。再生・通信・設定キー・API には触らない。
- バージョン: versionCode 38 / versionName "1.37"。
- assembleDebug が通ること。output-metadata.json で 1.37 (38) を確認すること。

## 成果物
- 変更したソース（muse-1 の ~/konomitv-viewer-android）
- 結果書 V137-RESULT.md（変更ファイル、実装方式、確認観点）をプロジェクト直下に置く。
