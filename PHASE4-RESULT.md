# Phase 4 実装結果

## 4-1 ARIB 字幕の抽出

- Media3 の DataSource を `TeeDataSource` でラップした。ライブ MPEG-TS と録画 HLS のメディアセグメントの読み取りを字幕抽出器へ渡す。HLS のプレイリストと鍵のリクエストには既存の DataSource を使う。
- 188 バイトの TS パケットから PID `0x103` の PES を再構成し、ID3v2.3/v2.4 の `PRIV` フレームで owner が `aribb24.js` のものを抽出する。PES の 33 ビット PTS（90 kHz）、`0x80` の字幕または `0x81` の文字スーパーに対応する種別、識別子に続く ARIB 生データを `CaptionSample` キューへ渡す。
- 字幕スイッチは既定 ON。OFF で抽出を止めてキューを消去する。字幕が ON の録画シークでは、読み込み済み HLS セグメントも再取得できるよう再生ソースを開き直し、キューと PTS の基準を作り直す。
- 自作 TS フィクスチャの JVM 単体テスト 2 件。分割読み取りと複数 TS パケットにまたがる PES から両種別・PTS・データを抽出し、連続カウンタ欠落後に次の PES へ復帰することを検証した。

## 4-2 libaribcaption と描画

- NDK r27c と CMake 3.31.6 を Gradle の `externalNativeBuild` に設定した。libaribcaption をコミット `4a4ef0899cd077bb2de5f79b29ea18a0dc055a49` に固定し、FreeType と静的にリンクした JNI ライブラリを `arm64-v8a` と `armeabi-v7a` 向けにビルドした。両ライセンスを APK に収録した。[libaribcaption](https://github.com/xqq/libaribcaption)
- JNI では Android の日本語フォントを使用する。字幕と文字スーパーを別のデコーダーで処理し、画像・表示矩形・表示開始時刻・表示期間を Kotlin に返す。最初の PTS とその時点の再生位置を対応付け、PlayerView の映像領域に矩形をスケーリングして描画する。一時停止中は再生位置で表示を保持し、シークや画質変更時は描画状態と同期基準を初期化する。

## 4-3 ニコニコ実況

- ライブは `GET /api/channels/{id}/jikkyo` から視聴・コメント WebSocket の接続情報を取得し、コメントの時刻を番組開始からの秒数に変換する。ライブ映像の再生開始時に番組内時刻と再生位置を結び付ける。録画は `GET /api/videos/{id}/jikkyo` の iOS 互換モデルを使用し、録画開始からの秒数を再生位置として使用する。
- 実況スイッチは既定 ON で字幕スイッチの隣に置いた。右から左へのスクロール、上下固定、色・サイズ、語句または投稿者 ID によるミュート、語句のハイライトとコメント検索に対応する。
- ログイン時に `GET /api/niconico/auth` を確認する。iOS と同様に応答が OAuth の連携 URL を返す形式の場合は、`GET /api/users/me` のニコニコユーザー ID で連携済みかを判定する。連携済みでニコニコのライブ視聴 WebSocket が投稿可能になった場合に投稿ボタンを表示する。未認証時および録画は表示専用。

## Mi MIX 2（Android 15）でのモック検証

- [モックサーバー](verification/phase4/mock.py) は ffmpeg で HLS/MPEG-TS の映像を生成し、TS に合成した字幕 PES を挿入する。録画の実況 JSON とライブ視聴・コメント WebSocket を提供する。実行には ffmpeg と Python の `websockets` 14 以上が必要。端末から接続する場合は `adb reverse tcp:18764 tcp:18764` と `adb reverse tcp:18765 tcp:18765` を設定し、アプリの接続先を `http://127.0.0.1:18764` にする。`--authenticated` で連携済みの応答を有効にできる。
- ライブと録画 HLS の両方で字幕・文字スーパーを抽出した。録画 HLS の先頭では、`logcat -s AribCaption:D` に `TS sample CAPTION PTS=126000` と `TS sample SUPERIMPOSE PTS=171000` が出力された。
- 両種別の画像が映像に重なり、ライブと録画のコメントが右から左へ流れることを連続した画面キャプチャで確認した。録画では固定コメントも確認した。[ライブ画面](verification/phase4/mi-mix-2-live.png) · [録画 HLS 画面](verification/phase4/mi-mix-2-hls.png)
- 録画の一時停止中に撮った 2 枚の画面は同一だった。字幕 OFF で字幕と文字スーパーが消え、実況 OFF でコメントが消えた。再有効化後、約 6 秒から 36 秒へ移動すると、移動後の位置に対応するコメントと字幕が表示された。720p から 360p に変更した後も、36 秒付近と一時停止状態が維持された。
- 未ログイン状態でライブ実況が流れ、投稿ボタンが表示されないことを確認した。連携済みのモック応答では、認証確認の後に投稿ボタンが表示され、アプリから入力したコメントをローカル WebSocket が受信した。

- 録画のコメント検索で「録画実況 3 秒」が見つかり、ミュート語句に一致するコメントが映像から消えることを確認した。ハイライトの設定操作を確認した。モックの対象コメントは元から黄色のため、色の変化は個別に検証していない。

## ビルドと未検証範囲

- `./gradlew --offline :app:testDebugUnitTest :app:assembleDebug` と `./gradlew assembleDebug` が成功した。
- [app-debug.apk](app/build/outputs/apk/debug/app-debug.apk) は 15,662,120 バイト。applicationId `jp.qko.konomitvviewer`、minSdk 26、targetSdk 35、デバッグ署名、両 ABI の JNI ライブラリ収録を確認した。
- 実機検証は Mi MIX 2 の arm64 とローカルモックで実施した。実運用の KonomiTV・ニコニコ実況、OAuth 連携手続き、32 ビット端末での動作は未検証。モックの画質切替は画質別 URL と再生状態を検証した。配信する映像は各画質で共通。
