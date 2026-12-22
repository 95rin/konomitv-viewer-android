# KonomiTV Viewer v1.27 実装結果

## 変更点

- `app/build.gradle.kts` で versionCode を 28、versionName を 1.27 に更新。minSdk は 26 のまま。JVM の XMLTV テストに限り kxml2 を追加。
- `IptvPlaylist.kt` で M3U の #EXTM3U にある url-tvg または x-tvg-url を取得。相対 URL はリダイレクト後の取得先を基準に解決する。EPG 用の設定項目は追加していない。
- 新規の `IptvGuide.kt` で OkHttp と XmlPullParser を使用。局 ID と表示名、放送開始・終了、題名、説明を読み取り、時差を反映した epoch ミリ秒で局ごとに昇順に整列する。取得・解析・保存・復元は Dispatchers.IO で実行。取得先ごとに解析結果と取得時刻を cacheDir 内の JSON に保存し、6時間未満なら再利用する。期限切れでも前回分を表示しながら更新し、失敗した場合は15分後に再試行する。
- `IptvPage.kt` と新規の `IptvDialogs.kt` で、カードに放送中の時間帯・番組名と次の番組名を表示。毎分更新し、EPG がない局では非表示。「番組表」は端末の現地時刻で今日・明日にかかる番組を表示し、放送中または次の番組から選択できる。詳細から視聴・録画・予約・予約取消が可能。リモコン用のフォーカス枠を適用。
- `IptvPlaybackActivity.kt` にライブ再生時だけ録画ボタンを追加。手動録画は停止するまで継続し、番組表からの録画は終了時刻まで継続する。ローカルファイルには Media3 の DefaultDataSource を使用。

## 端末内の録画

- 新規の `IptvRecordingService.kt` で dataSync 型のフォアグラウンドサービスを実装。録画ごとに独立したスレッド、通信、部分 WakeLock、局名・番組名・経過時間・停止操作付きの通知を使用。IPTV 画面でも進行中の録画を選んで停止できる。
- 新規の `IptvStream.kt` は .m3u8 の場合にマスターの最初の配信を選択し、メディアプレイリストを定期取得。シーケンス番号、番号がない場合は前回の URI 一覧で重複を避け、セグメントを順に連結する。それ以外は HTTP 応答を直接書き込む。EPG と録画の User-Agent は Mozilla/5.0。KonomiTV サーバーの API は使用せず、URL をログ出力しない。
- 新規の `IptvReservations.kt` で予約 ID、番組名、局 ID、局名、配信先、開始・終了時刻を非公開の SharedPreferences に JSON で保存。AlarmManager の setExactAndAllowWhileIdle を使い、正確なアラームを利用できないときは setAndAllowWhileIdle に切り替える。再起動時および正確なアラームの許可時に再登録する。「録画予約」で一覧・取消に対応。
- 保存先はアプリ専用外部ストレージの `files/iptv_recordings/`。開始日時・ファイル名用に整形した局名と番組名・識別子から命名し、書き込み中の .part は終了時に空なら削除、データがあれば .ts に変更する。「IPTV録画」で容量と開始・最終更新時刻を表示し、再生と確認後の削除が可能。

## 権限

`AndroidManifest.xml` に FOREGROUND_SERVICE_DATA_SYNC、SCHEDULE_EXACT_ALARM、RECEIVE_BOOT_COMPLETED と非公開のサービス・レシーバーを追加。既存の FOREGROUND_SERVICE、POST_NOTIFICATIONS、WAKE_LOCK を利用。Android 13 以降では録画・予約時に未許可なら通知権限を要求する。ストレージ権限の追加はない。

## 単体テストとビルド

- 新規の `IptvGuideTest.kt` で正負の時差・日付またぎ・局別の抽出・並び順・説明・不正な時刻、HLS の先頭配信とセグメント順・相対パス・終了タグを検証。
- 新規の `IptvStreamTest.kt` はループバック HTTP サーバーで両ヘッダー、User-Agent、マスターからの取得、重複区間を含む2回の取得と連結、直接配信のコピーを検証。
- JDK 21 で `./gradlew --offline testDebugUnitTest assembleDebug --max-workers=2` を実行。BUILD SUCCESSFUL（1分59秒）。ログは `v127-build.log`。
- `app/build/test-results/testDebugUnitTest/TEST-*.xml` 集計で既存64件と追加4件の計68件すべて成功。失敗・エラー・スキップはいずれも0件。
- `app/build/outputs/apk/debug/app-debug.apk` の生成を確認。`aapt dump badging` と `output-metadata.json` で versionCode 28 / versionName 1.27 を確認し、`apksigner verify` も成功。

## 実機で未検証の項目と制約

- インストール、実際の JPTV 配信・大規模 EPG の取得とキャッシュ更新、画面表示、D-pad 操作、通知の許可と停止、同時録画、スリープ・再起動をまたぐ予約、端末内の再生・削除は未検証。
- 正確なアラームが許可されていない場合は遅延やバックグラウンド起動制限の影響を受ける可能性がある。長時間録画は OS の dataSync 実行時間制限を受ける。
- HLS 録画は非暗号化の MPEG-TS セグメントを対象とし、暗号化、初期化セグメント付き fMP4、バイト範囲指定には非対応。通信失敗時は取得済みの部分まで保存する。プロセス強制終了時の .part 自動復旧には未対応。
