# KonomiTV Viewer for Android v1.17

## 実装

番組表ヘッダーは標準文字サイズで高さ **86 dp**。上段は左にロゴ、右に Ch 番号。下段は左揃えで局名を最大 2 行表示する。列幅 132／148／176 dp でロゴ枠はそれぞれ **76／92／96 × 42 dp**。Ch 番号は残り幅で文字サイズを調整し、文字拡大時は時刻ヘッダーとともに局ヘッダーを伸ばす。取得できないロゴは画像アイコンで表示する。

右側のプレビュー情報にも **96 × 42 dp** の左寄せロゴを表示する。アスペクト比を保つ `FIT_START` を使い、Coil のデコード寸法は各ロゴ枠に合わせる。番組表の表示範囲に応じた要求と認証情報ごとのキャッシュ分離は既存実装を利用した。テレビ一覧は番組情報とロゴが同じカードに収まる既存の寸法を採用した。

## SKY 局名

2026-12-11 に取得した本番 KonomiTV-M3U ゲートウェイカタログ（2026-12-05 時点、元データは EDCB EnumService の ONID 10 の SDT 局名）から、**113 件**の `display_channel_id` と局名を Kotlin の対応表に収録した。全件で `display_channel_id` は一意で `epg_channel_id` と一致する。例は `sky657 → KNTV`、`sky667 → AT-X`、`sky946 → パラダイステレビ`。

`ChannelInfo` と `LiveChannel` はどちらも API の `display_channel_id` を保持する。これを完全一致で照合し、サーバー名が「プレミアム＋数字」のときに実名を表示する。モックも Ch 657 の ID に `sky657`、サーバー名に「プレミアム33425」を返す。仮名に含まれる SID やチャンネル番号による推定は行わない。対応表にない局と実名を返す局はサーバー名で表示する。予約・選局・サーバー検索は既存の ID とクエリを使用する。

ルートの `sky-names-20261211.json` は再生成と照合のため保持した。`python3 verification/v117/generate_names.py` で生成し、`--check` で元データ全 113 件との完全一致を確認した。

| 表示箇所 | 適用 |
| --- | --- |
| 番組表 | ヘッダー、番組セルとヘッダーのアクセシビリティ説明、プレビュー情報 |
| テレビ | 一覧カードとピン留め操作のアクセシビリティ説明 |
| 番組・予約 | 番組詳細、録画予約確認、予約一覧・詳細。番組検索は `channel_id` を取得済みのライブ局に照合できる場合に表示 |
| 再生 | ライブの各遷移元で実名を渡し、起動時にもライブ選局 ID で照合。再取得後のオーバーレイ、番組情報、メディアセッションの通知メタデータにも実名を使う。ミニプレーヤーは同じ再生対象を利用 |
| 録画 | リスト・タイルのメタデータの先頭、録画詳細、再生へ渡す局名。局名順は実名を使用し、検索は実名とサーバーの仮名の両方に対応 |
| 局の特定ができない箇所 | `channel` がない録画・照合できない番組検索結果では局名欄を省略。録画 ID だけの再生対象からは局名を推定しない |

## 最終 APK

| 項目 | 結果 |
| --- | --- |
| ビルド・単体テスト | `./gradlew assembleDebug testDebugUnitTest` 成功。29 件、失敗・エラー・スキップ各 0 件 |
| 局名テスト | KNTV、パラダイステレビ、対応表外、地デジ、実名のままの SKY、null・空文字の挙動を確認 |
| 出力メタデータ | `applicationId=jp.qko.konomitvviewer`、`versionCode=18`、`versionName=1.17`、`variantName=debug` |
| APK | [app-debug.apk](app/build/outputs/apk/debug/app-debug.apk) |
| サイズ | **18,013,757 bytes** |
| SHA-256 | `83e1f90a107e294fa31201845b2e116d8ab579095a21cc82fe42cd585ca05112` |
| 署名 | `apksigner verify --verbose --print-certs` 成功。Android Debug 証明書、APK Signature Scheme v2 |
| 端末 | Black Shark（`8b25cbb7`）に `adb -s 8b25cbb7 install -r` で上書き |

## Black Shark とローカルモックでの検証

[検証用モック](verification/v117/mock.py) は SKY 9 局、地デジ、64 件の録画、ライブ映像、予約受付を提供する。Ch 658 は余白付きロゴ、Ch 674 はロゴ取得失敗、Ch 999 は実名対応表外。Ch 657／658／659／667／688／946 と長い局名の表示を確認した。接続先に使用したのはローカルモックのみ。

- タブレット相当 1024 × 640 dp と縦持ちスマホ幅約 393 dp で、画面内に収まった局列のロゴ・局名・Ch 番号に見切れや重なりがないことを目視した。ロゴの区別、失敗時のアイコン、実名の 2 行折り返し、縦横罫線、現在時刻の赤線を確認した。表示範囲への追加スクロールでロゴ要求が発生した。
- SKY のヘッダータップでプレビューを開始し、Mnet への切替でロゴと紫背景が追随した。ダブルタップで本再生に遷移し、再生画面に Mnet が表示された。戻るとミニプレーヤーで映像が続いた。局切替と全画面遷移のモックログでライブ接続は最大 1 本。テレビ一覧はタブレット相当で 3 列。
- Ch 946 の未来番組「未来の映画」の詳細と録画予約確認にパラダイステレビが表示された。モックが予約を受け付け、番組セルが予約色に変わった。
- 録画の 5 ソートを画面上の先頭項目で確認した。新しい順は #400、古い順は #365、番組名順は #365 → #366 → #400、局名順は グリーンch の #60 → #51 → #42、長い順は #400（79 分）が先頭。録画検索「KNTV」は局名が KNTV の 8 件に絞り込み、リストとタイルおよび録画詳細で実名を確認した。
- 列幅 132／148／176 dp を最終 APK で確認した。スマホ幅の文字サイズ 150% では 132 dp 列で長い実名が 2 行に折り返し、画面内に収まった Ch 番号は全桁表示された。既存の固定幅の時刻軸では時刻ラベルに省略が残る。
- 仮名「プレミアム33425」の数字部分「33425」による録画検索でも同じ KNTV の 8 件が表示された。

## スクリーンショット

| 画面 | 画像 |
| --- | --- |
| タブレット幅の SKY 番組表 | [132 dp](verification/v117/tablet-sky.png)、[148 dp](verification/v117/tablet-sky-Normal.png)、[176 dp](verification/v117/tablet-sky-Wide.png)、[Ch 946・対応表外 Ch 999](verification/v117/tablet-sky-end.png) |
| プレビュー・本再生 | [KNTV プレビュー](verification/v117/tablet-preview.png)、[Mnet に切替](verification/v117/tablet-preview-switch.png)、[Mnet 本再生](verification/v117/playback.png)、[ミニプレーヤー](verification/v117/tablet-mini-player.png) |
| 一覧と詳細 | [テレビ SKY 3 列](verification/v117/tablet-tv-sky.png)、[録画リスト](verification/v117/tablet-recording-list.png)、[録画タイル](verification/v117/tablet-recording-tiles.png)、[KNTV 検索](verification/v117/tablet-recording-search.png)、[録画詳細](verification/v117/recording-detail.png) |
| 未来番組 | [詳細](verification/v117/future-detail.png)、[予約確認](verification/v117/future-reservation.png)、[予約成功](verification/v117/future-reserved.png)、[番組表への反映](verification/v117/tablet-reserved-grid.png) |
| スマホ幅と地デジ | [スマホ SKY](verification/v117/phone-sky.png)、[スマホ SKY・文字 150%](verification/v117/phone-font-150.png)、[地デジ番組表](verification/v117/tablet-gr.png) |

未来番組の詳細・予約確認・予約成功の 3 枚は、最終のヘッダー上下揃えと録画メタデータ順を調整する前の v1.17 ビルドで撮影した。番組表への予約反映は最終 APK で確認した。

## 復元と未確認項目

- 検証用設定とキャッシュを削除し、退避したアプリ設定とキャッシュを復元した。通知許可の状態も検証前に戻した。モックは停止し、検証用の ADB リバースを解除した。
- **1080 × 2160 px・440 dpi・文字 100%・縦向き回転ロック**に復元した。画面サイズと密度に上書きがなく、`accelerometer_rotation=0` と `user_rotation=0` であることを確認した。
- iPlay 実機、2026-12-05 時点のカタログからの局名変更や鮮度、本番ロゴの余白による実際の見え方は未確認。番組検索と予約一覧の局名の実機確認、TalkBack の読み上げ、通知の実表示、PiP、Cast、切り抜き、録画本再生、認証別キャッシュの個別実機回帰も未確認。
