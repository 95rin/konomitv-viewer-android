# v1.9: 画面キャプチャ + SNS 共有 (X / Threads)

プロジェクト: ~/konomitv-viewer-android (KonomiTV Viewer for Android)
前提: v1.8 (versionCode 9) の現行コードが対象。今回で versionCode 10 / versionName "1.9"。

ユーザー要望: 視聴中の画面をキャプチャして X や Threads に投稿する機能が欲しい。

## 実装方針
- プレーヤーの操作列に「キャプチャ」ボタンを追加する (縦・横とも使えること)。
- 押すと再生中の映像の現在フレームを静止画として取得する。
取得方式は現在のプレーヤー実装に合わせる (TextureView の bitmap 取得、
SurfaceView なら PixelCopy)。映像部分のみでよい (UI は含めない)。
- 取得直後に Android の共有シート (ACTION_SEND) を開く:
- 画像 (PNG または JPEG) を添付する (FileProvider 経由の URI で渡す)
- テキストに放送中のチャンネル名と番組タイトルを含める
(例: 「NHK総合1・東京 ブラッサム (54) #KonomiTV」。
番組情報が取れない場合はチャンネル名だけでもよい)
- ユーザーが共有先として X / Threads 等を選んで投稿する形にする
(アプリ内から直接 API 投稿はしない)
- 共有シートとは別に、端末のギャラリー (Pictures) へ保存する選択肢も用意する
(共有シート経由で保存できる場合はそれでも可)。
- キャプチャに失敗した場合 (保護された映像等) は、その旨をトースト等で伝える。

## 完了条件
- `./gradlew assembleDebug` 成功、versionCode 10 / versionName "1.9"
- モック再生でフレーム取得 → 共有シート表示 (画像とテキストが入っていること) までを
実機で確認し、V19-RESULT.md に書く
- 既存機能 (再生/番組表/録画/字幕/実況/ピン留め/デザイン/プリセット選択) を壊さない
