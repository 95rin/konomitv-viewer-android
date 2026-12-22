# KonomiTV Viewer v1.12 実装結果（録画の切り抜き + SNS 共有）

## 実装

- 録画の再生画面の操作欄に「切り抜き」を追加した（ライブには出さない）。押すと切り抜きパネルが開き、字幕・実況スイッチとキャプチャ行はその間だけ隠れる。パネルを開いている間は操作欄を自動で隠さない。
- 切り抜きパネル（`ClipPanel.kt`）
  - 始点・終点それぞれに「−1秒」「+1秒」「現在位置」を置いた。開いた時点では、再生位置から 30 秒間（録画の終わりで打ち切り）を選んだ状態になる。始点・終点の表示（0.1 秒単位）をタップすると、その位置へシークする。
  - 区間の長さを「長さ 0:27.0（上限 2:20）」のように表示する。140 秒を超えたとき、1 秒未満のとき、終点が始点より前のときは警告をオレンジで表示し、書き出しボタンを無効にする。
  - 縦画面では始点・終点を 2 段に、横画面では 1 段に並べる。
- 書き出し（`PlaybackClip.kt`）は Media3 Transformer 1.5.1 で行う。録画は読み取るだけ。
  - 再生とは別のストリーミングセッションを使い、書き出し中は 10 秒ごとに keep-alive を送る。開始時に再生は一時停止する。
  - 共有を前提に、画質設定が HEVC でも H.264 の同じ画質を要求する。
  - 1 回目は再エンコードしない（H.264/AAC のサンプルを MP4 にそのまま移す）。この方式では先頭がキーフレームになるため、直前のキーフレームからの数フレームを MP4 の edit list で非表示にしている。表示上の始点は指定どおり。
  - 次の場合は、指定区間ちょうどで映像・音声とも再エンコードして書き出し直す（端末のハードウェア H.264 エンコーダーと AAC エンコーダーを使用）。進捗表示は「再エンコードして書き出し中… n%」に切り替わる。
    - 1 回目の書き出しがネットワーク以外の理由で失敗した。
    - 書き出した MP4 の長さが、端末から読んで 140 秒を超えた。キーフレームまでの先読み分を数えるアプリがあるため、上限ぎりぎりの区間が 2:20 を超えないように確かめている。
  - MP4 の書き込みには、Android 標準の MediaMuxer ではなく Media3 の InAppMuxer を使う。検証中、MPEG-TS から移した H.264 サンプルを標準の MediaMuxer に渡すと、Black Shark（Android 15）でアプリごとネイティブクラッシュした（`MPEG4Writer` の FORTIFY abort）。プロセスごと落ちるため、フォールバックでは回避できない。
  - 進捗（%）と「中止」ボタンを表示する。中止すると書きかけのファイルを消して、編集状態に戻る。書き出し中にアプリを離れても書き出しは続き、戻ったときに共有シートを開く。
- 書き出したあとの処理
  - 「切り出して共有」は、v1.9 のキャプチャと同じ `ACTION_SEND` の共有シートを開く。添付するのは `video/mp4`（読み取り権限付きの FileProvider URI）と、局名・番組名・`#KonomiTV` の文。X・Facebook・Threads など、端末にある共有先を選べる。
  - 「ギャラリーに保存」は `Movies/KonomiTV` に保存する。Android 10 以降は MediaStore を使う。Android 8・9 では、保存時にストレージの書き込み許可を求める。
  - 同じ区間・画質なら、書き出し済みのファイルを使い回す（共有のあとに保存しても、書き出し直さない）。一時ファイル `cache/clips/` は 1 日で削除する。
- versionCode 13 / versionName 1.12。

変更ファイル
- 新規: `ClipRange.kt`（区間の計算と上限判定）、`ClipPanel.kt`、`PlaybackClip.kt`、`app/src/test/.../ClipRangeTest.kt`
- 変更: `PlaybackActivity.kt`（切り抜きボタンとパネルの組み込み。共有文の作成をキャプチャと共通化）、`PlaybackCapture.kt`（共有シートの MIME 型を引数化）、`res/xml/capture_paths.xml`（`clips/` を追加）、`app/build.gradle.kts`（version と依存関係 `media3-transformer` / `media3-effect` / `media3-muxer` 1.5.1）

## 検証

### ビルド
- `./gradlew assembleDebug testDebugUnitTest`: BUILD SUCCESSFUL。Kotlin のコンパイル警告はない。
- 単体テスト 19 件がすべて成功した。内訳は `ClipRangeTest` 4 件（新規。初期区間、140 秒の上限判定、範囲外の丸め、時刻表示）と、既存の `AdaptiveQualityTest` 4 件、`CaptionExtractorTest` 2 件、`EpgCacheTest` 9 件。
- `app/build/outputs/apk/debug/output-metadata.json`: applicationId `jp.qko.konomitvviewer`、versionCode 13、versionName `1.12`。`aapt2 dump badging` でも同じ値。`apksigner verify` と `zipalign -c -P 16 4` も通過した。
- APK サイズは 14,826,453 バイト（v1.10 の 14,498,567 バイトから約 0.3 MB 増）。

### 実機でのモック検証
- 端末は Android 15 の Black Shark。既存のインストールを残すため、検証用アプリ ID（`.v112test`）の APK を使い、`adb reverse` 経由でモック KonomiTV に接続した。
- モックは phase4 のものを 200 秒の HLS 録画（H.264 640×360 25fps、GOP 2 秒、AAC）に延ばして使った。
- 共有の受け取り確認には、`video/*` の `ACTION_SEND` を受ける検証用アプリを使った。受け取った URI から MP4 をコピーし、長さ・解像度・共有文を記録する。

| 項目 | 結果 |
| --- | --- |
| 切り抜きパネル（縦画面） | 「切り抜き」でパネルが開き、始点・終点・±1秒・現在位置・長さを表示した。[画面](verification/v112/clip-open.png) |
| 140 秒の上限 | 始点 00:05.9、終点 02:30.6（長さ 2:24.7）で警告が出て、「切り出して共有」「ギャラリーに保存」が無効になった。[画面](verification/v112/too-long.png) |
| 微調整 | 始点に「+1秒」を 2 回、終点に「−1秒」を 1 回押して、00:05.9→00:07.9、00:35.9→00:34.9（長さ 0:27.0）になった。 |
| 区間指定 → MP4 書き出し → 共有シート（再エンコードなし） | 区間 5.696〜37.130 秒が約 2.4 秒で書き出され、共有シートが開いた（[進捗表示の例](verification/v112/reencode-progress.png)・[共有シート](verification/v112/transmux-chooser.png)）。受け取り側では `video/mp4`、`jp.qko.konomitvviewer.v112test.captures`、3,776,888 バイト、640×360、共有文「字幕と実況の検証録画 #KonomiTV」を確認した（[受け取り画面](verification/v112/transmux-received.png)）。ffprobe での長さは 31.44 秒。映像・音声とも再エンコードなし（ExportResult は TRANSMUXED）。最初と最後のフレームに焼き込まれた時刻は 00:00:05.640 と 00:00:36.880 で、指定区間と 1 フレーム以内で一致した。[フレーム](verification/v112/transmux-first-last-frame.png) |
| ギャラリーに保存 | 区間 58.0〜100.0 秒が `Movies/KonomiTV` に保存された。MediaStore 上は `video/mp4`、長さ 41,920 ms、`is_pending=0`。 |
| 再エンコードへのフォールバック | 1 回目を強制的に失敗させる一時ビルドで確認した（確認後にソースを元に戻し、元に戻ったことを照合済み）。区間 26.582〜89.451 秒が `OMX.qcom.video.encoder.avc` と `c2.android.aac.encoder` で書き出され、長さは 62.88 秒、先頭フレームは 00:00:26.520 だった。共有シート経由で受け取りも確認した。[フレーム](verification/v112/reencode-first-last-frame.png) |
| 上限ぎりぎりの区間 | 区間 5.751〜145.219 秒（139.5 秒。直前のキーフレームまで 1.7 秒）。再エンコードなしの MP4 は端末から読むと 140 秒を超えたため、自動で再エンコードした。受け取った MP4 は 139.456 秒。 |
| 中止 | 1:44.6 の区間の書き出し中に「中止」を押した。「切り抜きの書き出しを中止しました。」と表示され、編集状態に戻った。共有シートは開かず、書きかけのファイルも残らなかった。[画面](verification/v112/cancel-toast.png) |
| 横画面 | 始点・終点が 1 段に並び、操作がすべて画面内に収まった。[画面](verification/v112/landscape.png) |

### 既存機能の回帰確認（同じ端末とモック）
- 切り抜きパネルを閉じると、字幕・実況スイッチとキャプチャ行が戻った。再生中は 4 秒後に操作欄が自動で隠れた。
- 録画の「キャプチャ」で PNG の共有シートが開き、共有文は従来どおり「字幕と実況の検証録画 #KonomiTV」だった。共有シートから戻ると再生画面に戻った。
- ライブ再生では映像・字幕・実況・キャプチャ・画像を保存が表示され、「切り抜き」は出なかった。
- 番組表キャッシュ・タブ・自動画質・録画予約のコードは変更していない。

### 検証できなかったこと
- X・Facebook・Threads への実際の投稿。検証端末にこれらのアプリが入っていないため、確認は共有シートで動画と共有文が渡るところまで。
- 実際の KonomiTV サーバーの録画（モックのみで検証）。KonomiTV が H.264 で配信する前提で、再エンコードなしの書き出しになる見込み。そうならない場合は、再エンコードに切り替わる。
- Android 8・9 での保存と、HEVC の画質設定からの切り抜き。

モックとスクリプトは `verification/v112/` に置いた。検証用アプリ（`.v112test` と受け取り確認用アプリ）、端末に保存したテスト動画、`adb reverse` の設定は、検証後に削除した。

[Debug APK](app/build/outputs/apk/debug/app-debug.apk)（SHA-256 `d2903c656e7ce6dcc19152b5ad979d17c831291110d06ae1af7b128b193df3f3`）

ロールバック用に、変更前のソース（v1.11）を `~/konomitv-viewer-android-v111-backup-202612101542.tgz` に保存してある。
