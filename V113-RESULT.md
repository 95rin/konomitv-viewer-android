# KonomiTV Viewer v1.13 実装結果（PiP + アプリ内ミニプレーヤー + バックグラウンド再生）

## 実装

### 構成
- 既存の構成は「MainActivity（タブ）＋ PlaybackActivity（再生画面）」の 2 Activity で、指示書が想定していた単一 Activity ではなかった。プレーヤーまわり（字幕・実況・自動画質・keep-alive・視聴履歴・切り抜き）が PlaybackActivity に密結合しているため、全面的な作り直しはしなかった。代わりに **PlaybackActivity を破棄せずに背面で生かし続け、同じ ExoPlayer を各画面で共有する** 方式にした。
  - PlaybackActivity を専用タスクに分けた（`launchMode="singleTask"`、`taskAffinity="${applicationId}.player"`、`excludeFromRecents`）。PiP 遷移とメイン画面との行き来を素直に扱うため。履歴には 1 件だけ出て、戻り口はメイン画面のミニプレーヤーになる。
  - 新規 `PlaybackSessions.kt`: 再生中のプレーヤー・対象番組・PiP 状態などをプロセス内で共有する。Media3 `MediaSession` と `PlaybackService`（`MediaSessionService`）もここで管理する。
  - `onStop` で再生を解放していた処理は、プレーヤーが正常なら解放しないように変えた（ホーム・画面オフ・他アプリ・ミニプレーヤー）。解放するのは、ユーザーが停止したとき、再生に失敗したとき、別の番組に切り替えたときだけ。keep-alive・視聴履歴・チャンネル情報の更新も背面で動き続ける。
  - 画質変更や字幕の再同期では ExoPlayer が作り直されるが、セッションは `setPlayer` で新しいプレーヤーに付け替えるので、通知は消えない。

### 要件1: システム PiP
- Android 12 以上は `setAutoEnterEnabled(true)` を使う。有効になるのは再生中だけ（一時停止中、失敗時、切り抜きの書き出し中は無効）。Android 11 以前は `onUserLeaveHint()` から `enterPictureInPictureMode()` を呼ぶ。
- アプリ自身がほかの画面を開くとき（共有シート、メイン画面への切替、通知許可ダイアログ）は自動 PiP を止める。
- 操作バーに PiP ボタンを追加した（アイコンのみ。縦画面でタイトル欄を潰さないため）。
- アスペクト比は映像サイズ×画素アスペクト比から求める（1440×1080 の放送も 16:9 になる）。範囲は 1:2.39〜2.39:1 に収める。映像がまだないときは 16:9。`sourceRectHint` も設定した。
- PiP 中は操作 UI、読み込み表示、縦画面の番組パネル、実況コメントを隠す。字幕は残す。戻ると元に戻る。
- PiP ウィンドウに再生/一時停止（RemoteAction）を出す。Black Shark では MediaSession からボタンが自動で出なかったため。
- PiP を × で閉じたら停止する（YouTube と同じ）。
- マニフェストは `supportsPictureInPicture="true"`、`configChanges="orientation|screenSize|smallestScreenSize|screenLayout|keyboardHidden"`。

### 要件2: アプリ内ミニプレーヤー
- 再生画面で「戻る」またはシステムの戻るを押すと、再生を止めずにメイン画面へ戻る。メイン画面の右下に 16:9 のミニプレーヤーが出る（新規 `MiniPlayer.kt`）。
  - 幅はページ領域の 42%。横画面では高さを 45% までに抑える。ページ領域の上に置くので下部タブとは重ならず、12dp 浮かせてある。
  - 番組表・テレビ・録画・マイページのどのタブでも出る。
  - 本体をタップすると全画面プレーヤーに戻る。続きから再生し、再接続はしない。
  - × で再生を止めてサービスも終了する。一時停止/再開ボタンもある。
  - 再生に失敗した場合は、ミニプレーヤーにそのメッセージを出す。
- 同じチャンネル・録画を選び直すと、再生中のプレーヤーに戻るだけで再接続しない。別の番組を選ぶと再生画面を作り直して切り替える。
- 映像の出力先は 1 つなので、全画面プレーヤー → ミニプレーヤー → 全画面プレーヤーの間で受け渡す。PiP 中と全画面表示中は、ミニプレーヤーを出さない。

### 要件3: バックグラウンド再生
- Media3 `MediaSessionService`（`foregroundServiceType="mediaPlayback"`）。再生中はフォアグラウンドサービスになる。
- 通知とロック画面には番組名とチャンネル名、再生/一時停止、「停止」（× のカスタムボタン）を出す。通知をタップすると再生画面に戻る。
- ライブの番組が切り替わったら、通知の番組名も更新する。`replaceMediaItem` で同じ URI のアイテムを差し替えるだけなので、再読み込みは起きない。Media3 1.5.1 の `ProgressiveMediaSource.canUpdateMediaItem` が URI 一致で true を返すことをバイトコードで確認した。
- 外部（通知、ロック画面、Bluetooth など）から使える操作は、再生/一時停止と停止だけにした。シークは字幕の再同期が必要なため、再生画面だけで行う。
- `setAudioAttributes(USAGE_MEDIA, handleAudioFocus=true)`、`setHandleAudioBecomingNoisy(true)`（イヤホンを抜くと一時停止）、`setWakeMode(WAKE_MODE_NETWORK)` を設定した。
- サービスが終わるのは、× の操作（ミニプレーヤー、通知、PiP）、再生の失敗、別番組への切替、再生画面の終了、履歴からのスワイプのとき。プレーヤーがない状態ではサービスは残らない。
- 権限: `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MEDIA_PLAYBACK`、`POST_NOTIFICATIONS`、`WAKE_LOCK`。Android 13 以上では、最初の再生時に 1 回だけ通知の許可を求める。
- 画面オフ時に映像デコーダを止める処理（任意項目）は実装していない。

### 既存機能との両立
- 切り抜き・キャプチャ・画像保存・字幕/実況スイッチ・画質・録画開始は、全画面プレーヤーでだけ使える（ミニプレーヤーと PiP には出さない）。PiP に入るときに切り抜きパネルが開いていれば閉じる。書き出し中は自動 PiP しない。
- 録画予約後に番組表を更新する仕組みは、`startActivityForResult` から共有フラグ（`PlaybackSessions.reservationsChanged`）に変えた。プレーヤーが別タスクになり、結果が返らないため。
- 自動画質、EPG キャッシュ、キャプチャ/切り抜きの処理そのものは変更していない。

### 挙動の変化（ユーザーから見て）
- 「戻る」で再生が終わらなくなった。ミニプレーヤーに縮小される（YouTube と同じ）。完全に止めるには、ミニプレーヤー・通知・PiP の × を使う。
- 音声フォーカスを扱うようになったため、ほかのアプリが音を出すと一時停止または音量低下する。イヤホンを抜くと一時停止する。

変更ファイル
- 新規: `PlaybackSessions.kt`（共有状態、MediaSession、`PlaybackService`）、`MiniPlayer.kt`、`res/drawable/ic_playback_{close,play,pause,pip}.xml`、`res/values/strings_playback.xml`（通知チャンネル名「再生中」）
- 変更: `PlaybackActivity.kt`、`MainActivity.kt`、`AndroidManifest.xml`、`app/build.gradle.kts`（versionCode 14 / versionName 1.13、`media3-session:1.5.1` を追加）

## 検証

### ビルド
- `./gradlew assembleDebug testDebugUnitTest`: BUILD SUCCESSFUL。Kotlin の警告はない。単体テスト 19 件（AdaptiveQuality 4、CaptionExtractor 2、ClipRange 4、EpgCache 9）はすべて成功した。
- `output-metadata.json`: applicationId `jp.qko.konomitvviewer`、versionCode 14、versionName `1.13`。`aapt2 dump badging` でも同じ値で、上記 4 つの権限が入っている。`apksigner verify` も通過した。
- APK は 15,374,263 バイト。SHA-256 は `39318612e0be60227d5d0fce8f11a8054e4aa1e8d49451f58bd206c1782881d3`。

### 実機（Black Shark 8b25cbb7、Android 15）＋モック
既存のインストール（v1.12）を残すため、検証用アプリ ID `.v113test` の APK を使った。接続先は `adb reverse` 経由の v1.12 用モック（ライブ MPEG-TS と 200 秒の HLS 録画）。状態は `dumpsys media_session`、`dumpsys activity`、`dumpsys audio` とスクリーンショットで確認した。

| 項目 | 結果 |
| --- | --- |
| ① 再生中にホーム → PiP | 録画・ライブの両方で `mode=pinned` のタスクになり、595×335（16:9）の PiP で再生が続いた（焼き込み時刻が進行）。操作 UI と実況は隠れ、字幕は表示された。[画面](verification/v113/pip-home.png) |
| PiP から復帰 | 展開ボタンで全画面に戻り、操作 UI（戻る・画質・全画面・PiP・切り抜き・キャプチャ等）が戻った。[画面](verification/v113/expanded-controls.png) |
| PiP の再生/一時停止 | PiP メニューのボタンで PAUSED → PLAYING に切り替わった。[画面](verification/v113/pip-actions.png) |
| PiP を × で閉じる | セッション消滅、サービス終了、プレーヤータスク消滅。 |
| ② 再生中に戻る → ミニプレーヤー | メイン画面の右下、タブの上にミニプレーヤーが出て、再生が続いた。[録画タブ](verification/v113/mini-recordings.png) |
| 番組表・テレビタブへ移動 | どちらでもミニプレーヤーが出たまま再生が続いた（PLAYING）。[番組表](verification/v113/mini-timetable.png)・[テレビ](verification/v113/mini-tv.png) |
| ミニプレーヤーをタップ | 全画面プレーヤーに戻り、続きから再生された（02:33 から継続）。[画面](verification/v113/mini-expanded.png) |
| ミニプレーヤーの × | セッション消滅、サービス終了、プレーヤータスク消滅、ミニプレーヤー非表示。 |
| 同じチャンネルを再タップ | 再生画面に戻るだけで、ライブストリームの新しいリクエストは 0 件だった。 |
| 別番組への切替（録画 → ライブ、ライブ → 録画） | ミニプレーヤー表示中に別の番組を選ぶと、その番組の再生に切り替わり、通知の表示も更新された。PlaybackActivity は常に 1 つだけ。 |
| ③ 再生中に画面オフ（全画面プレーヤーから） | `mWakefulness=Dozing` の間、35 秒以上 `AudioTrack state:started`、セッションは PLAYING。サービスは `isForeground=true types=mediaPlayback`。 |
| 画面オフ（ミニプレーヤー表示中） | 20 秒後も PLAYING、AudioTrack は started。画面を点けるとミニプレーヤーに映像が戻った。 |
| 通知 | 「検証番組／字幕と実況の検証チャンネル」、一時停止、×（停止）を表示した。× で停止とサービス終了を確認した。通知をタップすると再生画面に戻った。[画面](verification/v113/shade.png) |
| ロック画面 | 同じメディアコントロールが出た。[画面](verification/v113/lockscreen.png) |
| メディアキー（再生/一時停止） | セッション経由で PAUSED/PLAYING が切り替わった。 |
| 通知の許可 | 最初の再生時に Android 13 以上の許可ダイアログが 1 回出た。 |

### 既存機能の回帰確認（同じ端末とモック）
- ライブの縦画面レイアウト（番組パネル、字幕/実況、実況設定、キャプチャ、画像を保存）を確認した。[画面](verification/v113/live-portrait.png)
- キャプチャ → 共有シートが開いた。その間に PiP には入らず、戻ると再生画面で再生が続いていた。[画面](verification/v113/capture-chooser.png)
- 画質を 480p → 360p に変えると、プレーヤーが作り直されたあともセッションが新しいプレーヤーに付いていき、メディアキーで再開できた。
- 録画の「切り抜き」パネルが開き（切り出して共有・ギャラリーに保存・閉じる）、閉じると字幕・実況・切り抜き・キャプチャが戻った。[画面](verification/v113/clip-open.png)
- 検証中、アプリのクラッシュ（FATAL EXCEPTION）は logcat に出なかった。

### 未確認・制限
- **実際の KonomiTV サーバーではまだ試していない**（モックのみ）。長時間のライブ視聴や、実際の番組切り替わりで通知の番組名が更新されるかは、実機で未確認（コード上の根拠は上記のとおり）。
- 音声は `AudioTrack` が started であることで確認した。耳では聞いていない。
- Android 11 以前の `onUserLeaveHint` による PiP、Android 12 未満の端末全般。検証端末は Android 15 だけ。
- 最近使ったアプリからのスワイプで停止すること（`onTaskRemoved`）、背面再生中の自動画質低下、プレーヤーからの録画予約 → 番組表の更新（フラグ経由）は実機で動かしていない。
- メイン画面（ミニプレーヤー表示中）でホームを押しても PiP にはならず、音声再生と通知で続く。PiP に入れるのは全画面プレーヤーからだけ。
- 通知とロック画面にサムネイル・ロゴは出していない。分割画面は考慮していない。画面オフ時に映像デコーダを止める処理（任意）は未実装。
- 自動 PiP は、端末側でこのアプリの PiP 許可が切られていると動かない。手動の PiP ボタンを押すとトーストで案内する。

モックとスクリプトは `verification/v113/` に置いた。検証用アプリ（`.v113test`）と、今回追加した `adb reverse`（19284/19285）は削除した。端末上の本番アプリ（v1.12）には手を付けていない。端末には以前の作業で残った `.v14test`〜`.v17test` と、別ポートの `adb reverse` が残っている（今回は触っていない）。

[Debug APK](app/build/outputs/apk/debug/app-debug.apk)（SHA-256 `39318612e0be60227d5d0fce8f11a8054e4aa1e8d49451f58bd206c1782881d3`）

ロールバック用に、変更前のソース（v1.12）を `~/konomitv-viewer-android-pre-v113-20261210-164420.tgz` に保存してある。
