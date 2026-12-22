# KonomiTV Viewer v1.9 実装結果

## 実装

- 縦・横のプレーヤー操作欄に「キャプチャ」と「画像を保存」を追加した。ライブ・録画とも `PixelCopy` で映像面を PNG にする。フレーム未描画時や取得失敗時はトーストを表示する。[Android PixelCopy](https://developer.android.com/reference/android/view/PixelCopy)
- 「キャプチャ」を押すと Android の共有シートが開き、端末で利用できる X や Threads などの共有先を選べる。読み取り権限付きの FileProvider URI と、局名・番組タイトル・`#KonomiTV` を `ACTION_SEND` に添付する。ライブ番組情報がない場合は局名とハッシュタグを渡す。[Android Sharesheet](https://developer.android.com/training/sharing/send)
- 「画像を保存」から `Pictures/KonomiTV` に保存できる。Android 10 以降は MediaStore、Android 8・9 は保存時にストレージ書き込み権限を求めてギャラリーに登録する。[Android MediaStore](https://developer.android.com/training/data-storage/shared/media)

## ビルド

- `./gradlew assembleDebug` と `./gradlew assembleDebug testDebugUnitTest` が成功。既存の字幕抽出テスト 2 件が通過した。
- パッケージ `jp.qko.konomitvviewer`、`versionCode 10`、`versionName 1.9` を APK から確認した。APK 署名と ZIP アラインメントの検証も通過した。[Debug APK](app/build/outputs/apk/debug/app-debug.apk)

## 実機でのモック検証

Android 15 の Black Shark を使用した。既存インストールを保つため検証用アプリ ID の APK を使い、`adb reverse` 経由でモック KonomiTV に接続した。共有検証では Android の共有シートから受信確認用アプリを選び、渡された URI から PNG を開いて共有文を照合した。

| 項目 | 結果 |
| --- | --- |
| 縦画面のライブ | PNG（1080 × 607）と「検証チャンネル [生] ニュース [字] #KonomiTV」を受信した。共有先からプレーヤーに戻ると再生が再開した。[共有プレビュー](verification/v19/portrait-share-preview.png)・[受信した PNG](verification/v19/portrait-frame.png) |
| 横画面のライブ | PNG（1920 × 1080）と縦画面と同じ共有文を受信した。共有先から戻って全画面を終了できた。[共有プレビュー](verification/v19/landscape-share-preview.png)・[受信した PNG](verification/v19/landscape-frame.png) |
| ギャラリーへの保存 | 「画像を保存」で PNG（1080 × 607）が `Pictures/KonomiTV` に作成され、MediaStore に `image/png` として登録された。[保存した PNG](verification/v19/gallery-frame.png) |
| 録画再生 | HLS のモック録画から PNG（1080 × 607）と「字幕と実況の検証録画 #KonomiTV」を受信した。モックに局名がない場合も番組名を共有できた。[受信した PNG](verification/v19/recorded-frame.png) |
| フレーム取得の失敗 | モックが映像を返さないチャンネルで「キャプチャ」を押すと、「映像をキャプチャできませんでした。」と表示された。[失敗時の画面](verification/v19/failure-toast.png) |

共有された PNG は、操作ボタン、字幕、文字スーパー、実況が表示されていた場面でも映像面のみだった。共有先の X・Threads での投稿、保護映像、Android 8・9 での保存は実機検証の対象外。

## 既存機能の回帰確認

- ライブの再生・一時停止、字幕・実況の切り替え、番組表と番組詳細、録画一覧からの HLS 再生をモックで確認した。縦画面の番組情報パネルと横画面の全画面切り替えも確認した。
- チャンネル種別タブの切り替えと、ピンアイコン・長押しの両方でのピン留め、解除、空表示を確認した。アプリ再起動後もピン留めが保持された。
- ライブの「録画開始」で「高画質」、番組表の録画予約で「長時間」を選択した。番組表で「高画質」が初期選択され、それぞれの予約要求に選んだプリセットの設定が入り、モックが HTTP 201 を返した。録画予約の確認範囲はモック API まで。
