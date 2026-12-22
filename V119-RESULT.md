# KonomiTV Viewer v1.19 実装・検証結果

## ビルド

- applicationId `jp.qko.konomitvviewer`、versionCode `20`、versionName `1.19` を [output-metadata.json](app/build/outputs/apk/debug/output-metadata.json) と Black Shark の `dumpsys package` で確認した。
- [最終 APK](app/build/outputs/apk/debug/app-debug.apk) は従来の debug 署名。v1.18 と同じ署名証明書であることを `apksigner verify --print-certs` で確認した。
- v1.18 の元 APK を `~/workspace/konomitv-viewer-android/release/archive/konomitv-viewer-android-v1.18.apk` に保管し、`~/workspace/konomitv-viewer-android/release/konomitv-viewer-android.apk` を更新した。

## A. 選局計測

- **実装**　タップ・決定、リモコン操作の確定、プレビューからの全画面操作を起点とし、単調時計で URL 解決、HLS マニフェスト取得、最初のメディアバイト、HLS 初回セグメント取得完了、映像デコーダー初期化、初回フレーム描画を Logcat の `KonomiTune` に記録する。ライブの URL 解決はローカル処理。MPEG-TS のマニフェスト／セグメントは `NA` になり、最初の TS バイトで観測する。プレビュー昇格は全画面側の初回フレームを計る。
- **検証**　Black Shark `8b25cbb7`、ADB reverse 経由の v1.18 モック、地上放送1。A のライブ計測を v1.18 に入れた比較用 APK と最終 v1.19 APK を使用。両バージョンの Wi-Fi／モバイル目標画質を 720p に固定し、試行ごとにアプリを停止して計 5 回ずつ採取した。ライブ直接選局は標準の縦画面、番組表の比較は横 1920×1200・300 dpi で、480p プレビューが再生してから全画面へ移った。

| タップから初回フレーム | v1.18（ms） | v1.19（ms） | 中央値の差 |
| --- | --- | --- | --- |
| テレビ一覧 → ライブ | 636, 602, 589, 585, 593（中央値 **593**） | 564, 555, 685, 671, 557（中央値 **564**） | **29 ms 短縮（4.9%）** |
| 再生中プレビュー → 全画面 | 368, 375, 372, 369, 379（中央値 **372**） | 338, 350, 356, 358, 357（中央値 **356**） | **16 ms 短縮（4.3%）** |

- 縦画面ライブの累積中央値（v1.18 → v1.19）は URL 解決 224 → 212 ms、最初の TS バイト 372 → 363 ms、デコーダー初期化 527 → 506 ms。録画 HLS の別試行では URL 解決 241 ms、マニフェスト 376 ms、最初のメディアバイト 399 ms、初回セグメント完了 590 ms、デコーダー 552 ms、初回フレーム 614 ms。 [v1.18 ライブ](verification/v119/v118-timing.txt) · [v1.19 ライブ](verification/v119/v119-apk-timing.txt) · [v1.18 番組表](verification/v119/v118-preview-timing.txt) · [v1.19 番組表](verification/v119/v119-apk-preview-timing.txt) · [録画 HLS](verification/v119/hls-timing.txt)
- **未確認**　5 回のローカル測定で試行ごとのばらつきがある。実回線・実エンコーダーでの短縮量は未確認。モックは画質 URL で映像の解像度を変えていない。数値は初回フレームまでで、720p への復帰に要する待ち時間は含めていない。

## B. プレビュープレーヤーの昇格

- **実装**　「全画面で視聴」とダブルタップが同じ昇格処理を呼ぶ。プレビューの ExoPlayer、再生リクエスト、字幕キューを全画面へ渡し、共有 MediaSession に接続する。480p ソースを維持して表示し、安定後に同じ ExoPlayer 上で目標画質のソースへ切り替える。引き継ぎ未成立時はタイムアウトで解放する。
- **検証**　ボタン経由で映像が継続し、昇格時と 720p 切り替え時のプレーヤー ID が一致した（同一プロセスの `17125567`）。モックの最大同時ライブ接続数は 1 本。ダブルタップでの昇格、PiP の pinned 状態、戻る操作後のミニプレーヤー映像も確認した。 [昇格・画質ログ](verification/v119/v119-apk-preview-timing.txt) · [プレビュー](verification/v119/v119-apk-preview.png) · [全画面](verification/v119/v119-apk-fullscreen.png) · [720p](verification/v119/v119-upgraded.png) · [ミニプレーヤー](verification/v119/v119-mini.png) · [ダブルタップ](verification/v119/double-tap-timing.txt) · [PiP](verification/v119/v119-pip.png)
- **未確認**　本番での画質別エンコーダー再起動の待ち時間、同一チャンネルを複数端末で視聴する場合の継続性。

## C. 隣接チャンネルの先行準備

- **実装**　保存済み OpenAPI と KonomiTV 0.14.1 のルーターを実装前の経路判断に使用した。ライブは HLS マニフェストを公開せず、MPEG-TS の GET で `LiveStream.connect` が呼ばれ、Offline ではエンコードタスクが起動する。テレビ一覧と番組表の表示・フォーカスに合わせて前後最大 2 局の URL を端末側で生成し、45 秒・最大 64 件で再使用する。実際の GET は選局後だけ。240 ms のリモコン集約を維持した。 [ライブ配信仕様](https://github.com/tsukumijima/KonomiTV/blob/v0.14.1/server/app/routers/LiveStreamsRouter.py)
- **検証**　テレビ一覧でのリモコンフォーカス移動、番組表の表示・更新では、モックにライブ配信リクエストが発生しなかった。ライブ視聴中の ADB 方向キー連打では地上放送1から地上放送3に切り替わり、中間局への接続は発生しなかった。 [HTTP/1.1 モックログ](verification/v119/keepalive-events.txt) · [ライブ接続ログ](verification/v119/mock-events.txt) · [連打時の画面](verification/v119/v119-remote-burst.png)
- **未確認**　実サーバーにパッチや独自 HLS API が追加された構成。アプリの対象は確認済みの MPEG-TS 経路。

## D. 初回バッファと段階起動

- **実装**　ライブ開始時はバッファ済み 250 ms からの開始を許し、連続再生が 3 秒に達したら Media3 標準の開始条件に戻す。高画質設定のライブは最大 480p で起動し、安定後に開始時の目標へ上げる。再バッファは標準条件を使う。自動画質の降格条件とクールダウンを残し、手動変更・自動降格が段階起動の目標を取り消す。マイページに既定 ON のスイッチを追加した。録画 HLS は従来の画質で起動する。
- **検証**　モックで 480p の初回表示と 720p への自動切り替え、段階起動 OFF で 720p から直接再生することを確認。プレビュー昇格後の切り替えでも ExoPlayer が維持された。
- **未確認**　実映像での見た目、低速回線を用いた端末上の降格後の再バッファ、本番エンコーダーでのアップグレード間隔。降格判定は既存の JVM テストを通過した。

## E. HTTP 接続プール

- **実装**　API・Media3・画像で同じ OkHttp クライアントを使用し、5 本のアイドル枠・5 分の接続プールを明示。接続先・アクセスヘッダーの変更とログアウト時はライブセッションを止め、旧クライアントの通信をキャンセルし、接続プールを新しいものに切り替える。
- **検証**　HTTP/1.1 モックで同じ送信元ポートからのチャンネル一覧・局ロゴ・EPG 複数回のアクセスを記録した。録画 HLS の連続セグメント要求も同じ TCP 接続を再利用した。 [接続記録](verification/v119/keepalive-events.txt)
- **未確認**　本番のリバースプロキシ／TLS 経路の再利用率と実アカウントでログアウト後の接続観測。

## F. EPG 永続キャッシュ

- **実装**　既存 JSON スキーマを維持し、ストリーム読み書きで JSON 全文の文字列を確保する処理を省いた。比較対象がメモリにあり同じ番組表ページが返った場合は、ページ本体を再度書かず、ディスク上の鮮度時刻を更新する。変更のあったページだけ置き換える。30 分の鮮度、更新ボタンの強制取得、接続変更時の無効化は維持。
- **検証**　キャッシュの再読込、鮮度、破損、強制更新、接続先分離、同じ応答の再検証でファイル内容が変わらず再起動後も鮮度が残ることを JVM テストで確認。Black Shark では「更新」で `/api/programs/timetable` が再取得された。 [更新画面](verification/v119/v119-epg-refresh.png)
- **未確認**　本番規模データでのパース時間・メモリ使用量の定量比較。サーバー API はページの全データを返すため、今回の差分処理は端末上のページ単位。

## G. ロゴ／サムネイルの永続キャッシュ

- **実装**　Coil のディスクキャッシュを `noBackupFilesDir/catalog_images` に移し、旧キャッシュを移行できる場合は再利用する。局ロゴと録画サムネイルは共有 64 MiB 上限・LRU で保存し、URL と認証ハッシュの組み合わせでキーを分離する。従来の認証付き画像取得を維持した。
- **検証**　Black Shark の永続領域に画像キャッシュが生成され、アプリを強制停止して録画一覧を再度開いた後も、表示済み画像の多くが再 GET なしで使われた。 [画像キャッシュ容量](verification/v119/image-cache-size.txt) · [録画一覧](verification/v119/v119-recordings.png) · [通信ログ](verification/v119/keepalive-events.txt)
- **未確認**　64 MiB 上限を超える物量を使った端末上の LRU と、複数の実アカウント資格情報を切り替える検証。

## H. KonomiTV / EDCB の読み取り調査

- **調査範囲**　保存済みの本番 OpenAPI スナップショット（KonomiTV 0.14.1）、公式ソース、2026-12-04〜05 の保存済みサーバーログを読んだ。今回の本番選局は 0 局。KonomiTV、EDCB、SlamBridge の設定・コード・稼働状態には変更を加えていない。 [KonomiTV 0.14.1 ライブルーター](https://github.com/tsukumijima/KonomiTV/blob/v0.14.1/server/app/routers/LiveStreamsRouter.py)
- **QSV の履歴実測**　タスク起動・エンコード開始・バッファリング・ONAir がそろった 16 件を集計。タスク起動→ONAir は **2.282〜8.987 秒**。エンコード開始→バッファリングは **0.522〜1.420 秒（中央値 1.101 秒）**。例として 12 月 5 日 06:39 の地デジ 1080p はタスク起動→エンコード開始 3.707 秒、エンコード開始→バッファリング 0.642 秒、バッファリング→ONAir 2.061 秒だった。0.642 秒には入力プローブや最初の出力なども含まれ得る。QSV 初期化単体とネットワーク転送の時間は分離できていない。
- **A との突き合わせ**　ライブで対応する観測点は HLS セグメント完了ではなく MPEG-TS 初回バイト。A の `first_byte_ms` はクライアント側、上記 ONAir はサーバー側のイベントである。実サーバーの同一リクエストに対する新規 A 計測を採取していないため、両者の時間差と録画 HLS のコールドスタート実測は未確認。
- **MPEG-TS 直接配信**　ライブは保存済み OpenAPI と公式実装の両方で `/api/streams/live/{channel}/{quality}/mpegts` があり、Android は既にこの経路を使用する。ライブへの同方式追加による短縮余地は 0。録画の公開 API は HLS を提供する。録画を直接配信する場合はサーバールーター・配信セッションと Android のソース選択を追加し、シーク、字幕、認証、視聴再開、Cast・切り抜きを検証する必要がある。録画元が MP4 のケースもあり、一律に録画ファイルを TS として送ることはできない。 [ライブ配信仕様](https://github.com/tsukumijima/KonomiTV/blob/v0.14.1/server/app/routers/LiveStreamsRouter.py) [録画配信仕様](https://github.com/tsukumijima/KonomiTV/blob/v0.14.1/server/app/routers/VideoStreamsRouter.py)
- **録画 HLS の先頭短縮**　約 6 秒を基準とする仮想セグメントの先頭だけを 2 秒にできれば、実時間速度で出力される場合に生成待ちを理論上約 4 秒短縮できる。実際の差はエンコード速度・入力キーフレーム・固定の起動待ちに依存する。可変長の先頭に合わせてプレイリスト、セグメント番号と入力位置の対応、GOP、後続連続性、シークと既存 segment map を検証する必要があり、公開 API のパラメータだけで先頭長を指定する経路は確認できなかった。本番の改善量は未計測。 [セグメント計画](https://github.com/tsukumijima/KonomiTV/blob/v0.14.1/server/app/streams/VideoSegmentPlanner.py) [録画セッション](https://github.com/tsukumijima/KonomiTV/blob/v0.14.1/server/app/streams/VideoStream.py)

## 回帰確認と出荷

- `./gradlew --offline assembleDebug testDebugUnitTest` 成功。単体テスト 33 件、失敗・エラー・スキップ 0。モックの録画再生（HLS）、録画一覧の SKY 実名、録画予約一覧、番組表更新、プレビュー昇格、ミニプレーヤー、PiP を確認した。 [録画再生](verification/v119/v119-recording-hls.png) · [録画一覧](verification/v119/v119-recordings.png) · [録画予約](verification/v119/v119-reservations.png)
- Cast 実機、切り抜きの書き出し、物理 Fire TV リモコン、PiP 以外での長時間背面再生、実アカウント・実チューナー、予約の新規作成・編集は今回の端末検証範囲外。切り抜き範囲とリモコンのキー割り当ては既存単体テストで確認した。
- 最終 APK とローカル release コピーはバイト一致。MD5 は `8beca800285676c22dbdc7c54e8fc907`、SHA-256 は `3f987dcb78c998961ae3a37e92848111831bbcaa2722b3105f67783bbd345c8f`。
- 共有 Google Drive は接続済みアカウントでファイル名と `KonomiTV` を検索したが対象が出ず、ブラウザはログイン画面に遷移した。アップロードと Drive 側 MD5 照合は未実施。共有先にアクセスできるアカウントで既存の `KonomiTV-Viewer-Android.apk` を開き、「版を管理」から release コピーを新しい版としてアップロードする。アップロード後にダウンロードして `md5sum` を実行し、上記 MD5 と照合する。
- GitHub で最新公開版が v1.18 であることを確認した。リリース作成ページで GitHub ログインが求められ、v1.19 は未公開。リポジトリの公開権限を持つアカウントで、リリース作成画面からタグとタイトルに `v1.19` を指定し、対象コミットを確認して `~/workspace/konomitv-viewer-android/release/konomitv-viewer-android.apk` を添付して公開する。 [リリース作成画面](https://github.com/95rin/konomitv-viewer-android/releases/new)
- Black Shark を **1080×2160、440 dpi、文字倍率 1.0、回転ロック `accelerometer_rotation=0`／`user_rotation=0`** に復元。検証用 ADB reverse 2 件を除去し、事前に退避したアプリデータの一致を確認した。インストール済み APK は v1.19。 [復元記録](verification/v119/device-restored.txt)
