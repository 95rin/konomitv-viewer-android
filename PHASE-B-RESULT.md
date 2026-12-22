# Phase B 作業記録

## 着手前チェック

2026-12-16 JST。apksigner verify --print-certs と keytool で v1.19、debug 鍵、指定値の一致を確認。SHA-256 は `4bc78f9814fef9f7c02e675fe9a398cfbbb61a68d039ce74c38b6860ed1608a0`。元 APK は phase-b-backups/step-0/app-debug.apk に保存。

apkanalyzer apk file-size は 18,080,151 bytes。ZIP エントリの格納サイズ実測（bytes）は classes.dex 4,805,738、classes2.dex 161,065、classes3.dex 493,010、classes4.dex 3,981,654、classes5.dex 1,050,191、libviewer_caption.so は arm64-v8a 2,343,168、armeabi-v7a 1,280,896、resources.arsc 2,141,512、res/ 839,322、その他 94,148。ZIP 管理領域と署名等は別。

apkanalyzer dex packages --defined-only の定義メソッド計 124,161、com.google.common 16,092（12.96%）、GMS 9,321（7.51%）、Material 10,602（8.54%）。debugRuntimeClasspath で constraintlayout（2.0.1 → 2.2.0）、effect・muxer（1.5.1）に推移依存あり。CMakeCache は Debug。Black Shark 初期値は 1080×2160、440 dpi、font_scale 1.0、自動回転 1、user_rotation 0。

## F1 コード確認

Step 1 で SettingsPage.refreshSync の adopt/refresh 前後の clientSettings を文字列比較。アカウント同一・同期有効かつ設定不変ならフィードバックのみで、MainActivity の onConnectionSaved を経由した PlaybackSessions.stop()、接続再作成、EPG 消去には到達しない。設定変更時、接続保存、ログアウトの停止処理は維持。ミニプレーヤー回転・PiP 復帰の実再生は要実機セッション。

## 主軸の実装と実測

- Step 0 では KonomiStartup と KonomiEpg に固定イベント名、時間、件数を記録。URL、キー、資格情報は記録しない。
- P1 は上記 F1 参照。P2 は接続情報と世代で分離し、30 秒未満かつ放送終了前の一覧を再利用。接続リセット時に破棄。予約の再確認は強制取得。P3 は一覧反映後のアイドル時にプロセスで一度だけ Cast 初期化を試行。
- P4 は同期と局一覧、キャッシュ経由なら局更新と EPG を子コルーチンで並列取得。P6 は同一性でコメント描画情報を保持し、文字サイズ・強調語の変更時に更新。P5 はテーマ色をメインでまとめて解決し、座標・時刻・色・通販判定・読み上げ文を Default で前計算。元の時刻書式を共用。

Black Shark 8b25cbb7、接続先未設定の既存状態で各10回の force-stop → am start -W。単位は ms、中央値 / p90（昇順9番目）。gfxinfo は最後の起動直後のみ。生ログは phase-b-*.metrics。

|施策|TotalTime|oncreate|局一覧要求合計|一覧表示|Janky / p90 / p99|
|---|---:|---:|---:|---:|---|
| S0 | 1297.5/1337 | 492.5/515 | 0 | 0件 | 1 (9.09%) / 89ms / 750ms |
| P1 | 1275.5/1336 | 483/514 | 0 | 0件 | 1 (9.09%) / 77ms / 93ms |
| P2 | 1267/1306 | 474.5/505 | 0 | 0件 | 1 (9.09%) / 69ms / 81ms |
| P3 | 1286.5/1330 | 487.5/504 | 0 | 0件 | 1 (9.09%) / 73ms / 750ms |
| P4 | 1258.5/1301 | 477.5/504 | 0 | 0件 | 1 (9.09%) / 65ms / 750ms |
| P6 | 1310/1344 | 499.5/515 | 0 | 0件 | 1 (9.09%) / 81ms / 750ms |
| P5 | 1262.5/1301 | 478.5/501 | 0 | 0件 | 1 (9.09%) / 69ms / 77ms |

接続先未設定なので同期・一覧取得の削減量はこの表から判定できない。別途既存 v119 モックを adb reverse 経由で一時接続。起動時の一覧要求は各1回、番組表を開くと追加1回。各回別ポートでキャッシュなし、同期なし、360 セル、各1回。verification/phase-b/ 配下にログと画面を保存。

|施策|起動から一覧まで ms|EPG open→show ms|前計算 ms|描画 ms|
|---|---:|---:|---:|---:|
| P3 | 1251 | 786 | 描画に含む | 451 |
| P4 | 1201 | 793 | 描画に含む | 437 |
| P6 | 1235 | 845 | 描画に含む | 428 |
| P5 | 1197 | 690 | 90 | 268 |

同期 ON の追加試験（P5 ビルド、verification/phase-b/sync.log）では mock が同一設定を返す条件で初回のみ設定変更、一覧要求2回・表示1204/1600 ms。次の2起動は設定不変で各1回、表示1289/1300 ms、同期完了1516/1528 ms。P1 の分岐を確認。P4 の並列化は同期なしの単発計測では効果を判定できない。P5 前後は描画 428 → 268 ms、別途前計算 90 ms。スクロール位置は現在時刻に追従するため全面の画素一致は評価しない。

P5 端末ビルドでモック gr001 → gr002 → gr003 の配信要求を確認。全局一覧の GET は起動時1回のみ。初回 resolve 123 ms、first_frame 720 ms、取得できた切替1回は resolve 396 ms（240 ms を引くと156 ms）、first_frame 884 ms。gfxinfo 集計は Janky 21/288（7.29%）、p90 18 ms、p99 200 ms。自動画質変更の行は選局から除外。verification/phase-b/tune-P5/ 参照。比較前の同条件データはなく効果量は未確定。

## Step 7

- L2 は CMake Debug のまま両 ABI に -O2 を付与。build.ninja と APK 内の so を確認。arm64 1,428,712 bytes、armv7 980,760 bytes。字幕・文字スーパーの実映像は要実機確認。
- L1 は ja/en に限定。resources.arsc は L7 時点で 785,872 bytes。L6 は旧 PNG 5枚を削除し v26 adaptive icon を維持。L7 は version、DebugProbes、Kotlin builtins を除外。ライセンス文は保持。
- L8 は effect の直接依存を削除、constraintlayout はバージョン制約に変更。muxer は推移依存だけでは PlaybackClip.kt の Muxer.Factory が解決できず、直接宣言を戻して成功。
- 未参照 fetchVersion、ServerVersionResponse、fetchThumbnail と leaveRecordings ラッパーを削除。CatalogPage の初期化ブロックを統合。任意の P8 と Json 統合は見送り。各ビルドの実サイズは PHASE-B-PROGRESS.md 参照。増分パッケージの空き領域により各段の差は純粋な削減量とは限らない。

## Step 8

実施順と変更内容。各項目で test と assembleDebug を実行。

|施策|変更|
|---|---|
|D1|Space・Radius と色指定なしの TextAppearance 7種を追加|
|D2|Ch 番号、波ダッシュ、統計の区切りを統一|
|D3|下部ナビ4種、統計2種をベクター化。画像代替は tint がなく旧版より濃くなることを実機で確認し、色不変を優先して旧リソースに復元|
|D10|設定フォーム最大640dp、行間の線、見出し、入力欄、山形アイコン|
|D11|ダイアログ余白、本文、複数行アクションの先頭行強調と左寄せ|
|D4|ボタンのインセット、矩形行の角、短いセルの線幅、ダイアログのフォーカス|
|D9|ライブ詳細の余白・ロゴ・ジャンル行|
|D12|タブ内側と読み込み状態の余白|
|D5|カード余白、局名、統計、NEXT、進捗バー、ピン操作領域|
|D6|録画サムネイルの角丸、タイトル・補足・検索行の余白|
|D8|ツールバー、時間表示、バナー、エラー枠、スイッチ、ミニプレーヤー、ClipPanel の dp 共用|
|D7|番組間1px、セル余白、ヘッダー、セレクタ、操作列、プレビュー。ボタン間隔は margin で確保|

## Step 9・10 と成果物

Phase3Screens → ServerFeatureDialogs、Phase3Models → EpgModels。UiCommon に dp・未設定文・エラー文・操作ボタン類を移動。RemoteNavigation を RemoteFocus と RemoteKeys に分離。MaterialR の別名を統一。PlaybackActivity と CatalogPage の分割はしていない。Git 管理外のため、レビュー基準は phase-b-backups/step-0。各ステップのバックアップは phase-b-backups/step-番号 に保存した。

- 最終 APK は `app/build/outputs/apk/debug/app-debug.apk`。増分パッケージを退避して再作成し、**14,992,473 bytes**。基準 18,080,151 bytes 比 **−3,087,678 bytes（−17.08%）**。resources.arsc 787,668 bytes、両 ABI の so を収録。
- output-metadata.json は jp.qko.konomitvviewer、debug、versionCode 21、versionName 1.20。apksigner verify --print-certs で SHA-256 `4bc78f9814fef9f7c02e675fe9a398cfbbb61a68d039ce74c38b6860ed1608a0`、v1.19 と一致。
- ./gradlew --offline test :app:assembleDebug 成功。debug / release の単体テストはいずれも9クラス33件、失敗・エラー・スキップなし。作成・署名した APK は debug。P11、R8、ABI 削減、本番サーバー変更なし。

## 変更ファイル

以下は step-0 と最終版の比較。施策別の概要は上記参照。

- 変更 `app/build.gradle.kts`
- 変更 `app/src/main/cpp/CMakeLists.txt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/ApiClient.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/AppUpdate.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/CatalogPage.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/ChannelCard.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/ClipPanel.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/EpgCache.kt`
- 追加 `app/src/main/java/jp/qko/konomitvviewer/EpgModels.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/LiveProgramPanel.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/MainActivity.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/MiniPlayer.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/Models.kt`
- 追加 `app/src/main/java/jp/qko/konomitvviewer/PerformanceLog.kt`
- 削除 `app/src/main/java/jp/qko/konomitvviewer/Phase3Models.kt`
- 削除 `app/src/main/java/jp/qko/konomitvviewer/Phase3Screens.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/PlaybackActivity.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/PlaybackOverlay.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/RecordingPresetDialog.kt`
- 追加 `app/src/main/java/jp/qko/konomitvviewer/RemoteFocus.kt`
- 追加 `app/src/main/java/jp/qko/konomitvviewer/RemoteKeys.kt`
- 削除 `app/src/main/java/jp/qko/konomitvviewer/RemoteNavigation.kt`
- 追加 `app/src/main/java/jp/qko/konomitvviewer/ServerFeatureDialogs.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/SettingsPage.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/TimetableLogo.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/TimetablePage.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/TimetablePreview.kt`
- 追加 `app/src/main/java/jp/qko/konomitvviewer/UiCommon.kt`
- 追加 `app/src/main/java/jp/qko/konomitvviewer/UiTokens.kt`
- 変更 `app/src/main/java/jp/qko/konomitvviewer/ViewerApplication.kt`
- 追加 `app/src/main/res/drawable/ic_chat.xml`
- 追加 `app/src/main/res/drawable/ic_chevron_end.xml`
- 追加 `app/src/main/res/drawable/ic_nav_calendar.xml`
- 追加 `app/src/main/res/drawable/ic_nav_library.xml`
- 追加 `app/src/main/res/drawable/ic_nav_person.xml`
- 追加 `app/src/main/res/drawable/ic_nav_tv.xml`
- 追加 `app/src/main/res/drawable/ic_visibility.xml`
- 削除 `app/src/main/res/mipmap-hdpi/ic_launcher.png`
- 削除 `app/src/main/res/mipmap-mdpi/ic_launcher.png`
- 削除 `app/src/main/res/mipmap-xhdpi/ic_launcher.png`
- 削除 `app/src/main/res/mipmap-xxhdpi/ic_launcher.png`
- 削除 `app/src/main/res/mipmap-xxxhdpi/ic_launcher.png`
- 変更 `app/src/main/res/values/styles.xml`

## DESIGN-SMART §6 と残課題

- **画面比較**　Black Shark で変更前後各4タブを縦・横・横320dpi（幅1080dp）・文字倍率1.3で撮影。verification/phase-b/check-*.png はタブごとに左が変更前、右が変更後。縦は最終 v1.20、その他は D7 時点（代替画像を戻す前）。設定の横幅制限、タブ、カード、録画サムネイルを目視確認。実 TV・タブレットでの確認は要実機セッション。
- **リモコン**　方向キーでテレビカードのフォーカスリングと局切替を確認。番組表・設定のキー操作も試行したが、撮影時に別タブへ移動しており全経路の合格判定は保留。全カード・MENU・戻る・EPG ボタン列往復・設定全行・各ダイアログ・PopupMenu は要実機セッション。
- **拡大文字**　1.3 の番組表ヘッダー・テレビカードは撮影範囲で重なりなし。再生ツールバー、短番組の行数、360dp 横、PiP、Cast、切り抜きとの組み合わせは要実機セッション。
- **色**　verification/phase-b/colors.txt で縦画面の背景 #fef7ff、文字 #49454f、枠 #cac4d0、線 #79747e、primary #6750a4 等を前後で確認。固定 ARGB 値と alpha リテラルの増減なし。設定の chevron は従来 detail の colorOnSurfaceVariant を明示参照。D3 の代替画像のみ旧リソースを維持。全ピクセル・全要素の一致、ジャンル全色、28時間表記、通販減光、予約別の検証は未完了。
- **端末**　途中で別アプリが前面に出たため、混入した画像を削除して対象アプリが前面にある場合だけ入力・撮影するよう変更。最終縦画面取得後に他アプリが前面となり追加の再撮影を終了。接続設定は当初未設定。検証用の一時設定・ポート転送は解除し、1080×2160、440 dpi、文字倍率1.0、自動回転1、user_rotation 0 に復元確認。
- **追加計測**　手動連打、同一録画での実況負荷、Cast 初回・接続切断、実放送の字幕と文字スーパー、地デジ/BS 各10回のキャッシュ別計測、Perfetto、スクロール20回、メモリ、長時間消費電力、通信条件別の比較は要実機セッション。モックの単発値から本番での高速化率は断定しない。P5 の明示的な計測は前計算と描画全体までで、View 生成と行数計測の個別時間は未分離。
- ビルドログ、署名結果、依存ツリー、dex 内訳は verification/phase-b/build-logs/ に保存。自動更新の公開・配布、サーバー変更は行っていない。
