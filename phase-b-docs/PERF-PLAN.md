# PERF-PLAN.md — KonomiTV Viewer Android 高速化分析（Phase A2）

対象: `src/`（v1.19 / versionCode 20）。作成: 2026-12-16（Phase A2・読み取り専用分析。コード変更なし）。
前提資料: `DESIGN-SMART.md`（Compose 不使用・色トークン固定）、`CLEANUP-PLAN.md`（APK 構成・L1〜L9）。

---

## 0. 読み方と前提

- **行番号は v1.19 の `src/` 実ファイル**のもの。対象は「ファイル名 / クラス名 / 関数名」で示す（Compose 不使用のため）。
- **数値の扱い**: 本書に**実測値は一つも無い**。ビルドも実機計測もしていない。書いてある時間・件数は全て「ソースからの推定」か「要実測」と明記した。Phase B は §6 の基準計測から始めること。
- **v1.19 で実装済みの高速化**（プレビュー昇格・段階的起動・接続プーリング・EPG キャッシュ・ロゴ永続キャッシュ・区間計測ログ）は再提案しない。ただし §2-1 で「**実装済みのプーリングと EPG キャッシュが、起動直後の同期処理で打ち消されている**」ことをコード上で確認したので、その解消は提案に含める（新規の打ち手であり、重複ではない）。
- **絶対制約**: クライアント側のみ／色変更禁止／署名（debug ビルド経路）変更禁止／挙動の意味変更禁止。結果が変わるものは §4「⚠挙動」に分けた。
- **対象外**: L3（32bit ABI 切り捨て）、L4/L5（R8 有効化・release 化）はユーザー判断待ちのため分析しない。なお「debug ビルドタイプのまま `debuggable` を false にする（R8 なし・debug 鍵のまま）」も L5 と論点（`debuggable=false` による ART 最適化・`run-as` 不可）が重なるため、本書では評価せず**判断材料として存在のみ記す**。

---

## 1. `src/` の全体像（main 43 ファイル）

| 区分 | ファイル（役割） |
|---|---|
| 起動・共通 | `ViewerApplication`（lazy で SettingsStore / ApiClient / Coil ImageLoader / EpgCache / ClientSync を保持）、`MainActivity`（下部タブ 4 画面を**全て onCreate で生成**）、`SettingsStore`（SharedPreferences）、`ApiClient`（OkHttp + kotlinx.serialization）、`ClientSync`（サーバーの利用者設定同期）、`AppUpdate`（GitHub Releases 確認） |
| テレビ / 録画一覧 | `CatalogPage`（RecyclerView。チャンネル一覧と録画一覧の 2 役）、`ChannelCard`（MaterialCardView のカード）、`CatalogImages`（Coil 読み込み）、`CatalogColumns`、`RecordingSort`、`ChannelNames` |
| 番組表 | `TimetablePage`（24 時間×全局のセルを**全て View で生成**）、`TimetablePreview`（プレビュー再生）、`TimetableLogo`、`EpgCache`（ディスク＋メモリの SWR キャッシュ）、`Phase3Models`（EPG モデル・時刻ユーティリティ）、`Phase3Screens`（予約・検索・詳細ダイアログ） |
| 再生 | `PlaybackActivity`（2,118 行。UI 構築・再生・ザッピング・実況・Cast・PiP）、`StartupPlayback`（ExoPlayer 生成・段階的起動の LoadControl）、`PlaybackCalls`（OkHttp DataSource とキャンセル）、`TeeDataSource` / `CaptionExtractor`（TS から字幕 PES 抽出）、`CaptionPlayback`（JNI で字幕描画）、`PlaybackOverlay`（実況・字幕 Canvas）、`LiveJikkyoSession`（実況 WebSocket）、`LiveProgramPanel`、`PlaybackSessions`（MediaSession / Service / ミニプレーヤー連携）、`MiniPlayer`、`PlaybackCast` / `CastHlsRelay`、`PlaybackClip` / `ClipPanel` / `ClipRange`、`PlaybackCapture`、`AdaptiveQuality`、`TuneTiming`（区間計測ログ）、`PlaybackTarget` |
| その他 UI | `SettingsPage`、`RecordingPresetDialog`、`RemoteNavigation`（フォーカスリング・D-pad） |

---

## 2. 対象面ごとのボトルネック仮説と根拠

凡例: **[事実]** = コードを読んで確定した処理の流れ。**[要実測]** = その処理が体感上どれだけ支配的かは計測しないと分からないもの。

### 2-1. 起動（コールドスタート〜チャンネル一覧表示）

**B-S1【最重要】起動直後の同期成功で、一覧・接続・EPG キャッシュが全部リセットされる [事実]**
1. `MainActivity.onCreate()` が `SettingsPage` を生成（`MainActivity.kt:85`）。`SettingsPage` の `init` 末尾が、ログイン済みなら `refreshSync(adopt = true)` を呼ぶ（`SettingsPage.kt:129`）。
2. `refreshSync()` は `sync.refresh()`（`GET /api/settings/client`）が成功し同期が有効なら、**内容が変わったかに関係なく** `onConnectionSaved()` を呼ぶ（`SettingsPage.kt:137-140`）。
3. `onConnectionSaved` の実体は MainActivity のラムダ（`MainActivity.kt:85-97`）で、`PlaybackSessions.stop()` → `api.resetConnections()`（コネクションプール破棄＋実行中の全リクエストをキャンセル、`ApiClient.kt:52-58`）→ `timetable.reset()`（**`cache.clear()` で EPG キャッシュとチャンネルキャッシュのファイルを全削除**、`TimetablePage.kt:127-142`）→ `channels.reset()` → 現在タブを再読込。
4. 一方 `showTab(TV)` は同じ onCreate 内でチャンネル一覧取得（`GET /api/channels`）を開始している。

→ ログイン済み・同期 ON の利用者では、起動のたびに:
- 一覧取得が途中でキャンセルされ、新しい TCP/TLS 接続を張り直してもう一度取得する（v1.19 の**接続プーリングが起動直後に無効化**）。
- 一覧が先に返った場合は「一覧が出る → 消える → 再表示」になりうる。
- EPG ディスクキャッシュが毎回消えるため、**v1.19 の EPG キャッシュはコールドスタートをまたいで効かない**。
- 体感への寄与（何 ms 遅れるか）は [要実測]。少なくとも「同期 API の応答待ち＋接続確立＋一覧の再取得」が直列に乗る構造。**ユーザーが同期を ON にしているかは要確認**（OFF なら本件の影響なし）。
- 併せて §8 F1（再生が止まる疑い）を参照。

**B-S2 MainActivity が 4 画面と付随部品を全部先に作る [事実] / 寄与は [要実測]**
- `MainActivity.onCreate()` で `CatalogPage`×2、`Phase3Screens`、`TimetablePage`（内部で `TimetablePreview` が `PlayerView` を生成、`TimetablePreview.kt:43`）、`SettingsPage`（行・Switch 多数）、`MiniPlayer`（`PlayerView`、`MiniPlayer.kt:29`）、`AppUpdate` を生成（`MainActivity.kt:45-112`）。最初に見えるのはテレビタブだけ。
- `PlayerView` は生成時にレイアウトを inflate するため、低スペック TV ボックスでは数十 ms 規模になりうる（一般的傾向からの推定・要実測）。

**B-S3 起動直後に GitHub のアップデート確認が並走 [事実] / 寄与は [要実測]**
- `updates.check(manual = false)`（`MainActivity.kt:146`）が `api.github.com` への DNS/TLS を一覧取得と同時に行う（`AppUpdate.kt:57-86`）。低スペック端末では TLS ハンドシェイクの CPU と競合しうる。

**B-S4 一覧表示は毎回ネットワーク待ち [事実]**
- テレビタブの取得関数（`MainActivity.kt:51-66`）はキャッシュを見ずに `fetchChannels()` する。`EpgCache.readChannels()` は番組表専用。キャッシュ先行表示は表示内容が古くなるため §4 W1（⚠挙動）。

### 2-2. ライブ再生開始とザッピング

既存の `TuneTiming`（`TuneTiming.kt`）の区間は `resolve_ms → (manifest_ms) → first_byte_ms → (first_segment_ms) → decoder_ms → first_frame_ms`。**ライブ（`kind=mpegts`）では manifest_ms と first_segment_ms は常に NA**（HLS 専用の計測、`TuneTiming.kt:27-28`）。起点 `started` は、ザッピングではキーを押した時刻（`PlaybackActivity.kt:806, 822`）、一覧からの再生ではインテント生成時刻（`:2103`）。したがって **`resolve_ms` に「クライアント側で詰められる部分」がほぼ全部入る**。

**B-Z1 ザッピングは Activity を丸ごと作り直す [事実]**
- `changeChannel()`（`PlaybackActivity.kt:796-828`）: 240ms 待機 → `releasePlayback()` → `recreate()`。作り直しで `createViews()`（PlayerView・操作 UI 全部、`:850-1059`）、`StartupPlayback`（新しい ExoPlayer、`StartupPlayback.kt:16-27`）を毎回生成する。
- 旧プレーヤーの `ExoPlayer.release()`（`:2003`）は、内部スレッドがコーデックを解放するまでメインスレッドを待たせる仕様（Media3 の既定動作）。解放時間は端末依存 [要実測]。
- `resolve_ms − 240`（待機ぶん）が「作り直し＋取得」のコストの目安になる。

**B-Z2 作り直し直後は `channelCatalog` が空 → 次のザッピングで `/api/channels` を全件取得してから切り替える [事実]**
- `channelCatalog`（`:139`）は Activity のフィールドなので作り直しで空になる。`startChannelUpdates()` の初回取得（`:1720`）が返る前に次のキーを押すと、`fetchLiveChannel()`（`:1703-1704`、全放送種別の全局＋現在/次番組）を**切替の前に**待つ（`:816-817`）。連続ザッピングほど当たりやすい。

**B-Z3 再生開始と同時に 5〜6 本の API が走る [事実] / 競合の寄与は [要実測]**
- `onStart()` → `startJikkyo()`（`:1840-1869`: 必要なら `/channels`、`/jikkyo`、`/niconico/auth`、`/users/me` を直列）と `startChannelUpdates()`（`:1706-1731`: ロゴのバイト列、`/settings/server`、`/channels`）。ストリーム本体と同じサーバーへ同時に出る。サーバー側の処理競合が `first_byte_ms` に効いているかは要実測。
- ロゴは `fetchChannelLogo()` で毎回ネットワークから取得しており（`:1712`）、v1.19 で入れた Coil の永続キャッシュを通っていない。

**B-Z4 MediaSession とサービスがザッピングごとに破棄・再生成される [事実] / 寄与は [要実測]**
- 旧 Activity の `onDestroy()` → `PlaybackSessions.closed()` → `releaseSession()`（`PlaybackSessions.kt:105-115, 211-220`）で MediaSession 解放とサービス停止、新 Activity の `attach()`（`:136-163`）で再生成と `startService`。通知も一度消えて出直す。

**B-Z5 最初の再生で Cast を同期初期化 [事実] / 寄与は [要実測]**
- `createViews()` 内の `PlaybackCast(...)`（`PlaybackActivity.kt:1054`）が `CastContext.getSharedInstance(context)`（`PlaybackCast.kt:25`）をメインスレッドで呼ぶ。プロセス内初回は Play Services の初期化を伴い、再生開始（onStart）より前に実行される。

**B-Z6 ライブ TS の抽出器は全種類を試す [事実] / 寄与は小と推定**
- `ProgressiveMediaSource.Factory(sourceFactory, DefaultExtractorsFactory())`（`:1488`）。TS と分かっているが sniff で複数抽出器を試す。データ到着後の数 ms 程度と推定。

※ 段階的起動（`StartupLoadControl` の 250ms バッファで開始、`StartupPlayback.kt:30-35`）は実装済みなので対象外。

### 2-3. EPG（取得・パース・描画）

**B-E1 番組表は 24 時間×全局の全セルをメインスレッドで View 生成し、セルごとに文字を 2 回計測する [事実] / 総時間は [要実測]**
- `TimetablePage.render()`（`TimetablePage.kt:263-433`）→ 番組ごとに `programCell()`（`:512-571`）。1 セル = LinearLayout＋TextView 2 個、さらに**行数判定のため `time.measure()` / `title.measure()` を即時実行**（`:532-533`、日本語の文字レイアウト計算）。
- 1 番組あたり `parseInstant()` が 4 回（`:378-379` と `broadcastTime()` 内 2 回、`Phase3Models.kt:181-193`）、`String.format` 2 回、テーマ属性の解決 `MaterialColors.getColor` が 1〜2 回（`:548-553`）、`timetableGenreColor()`（`Phase3Models.kt:218-224`）。
- セル数はソースから推定すると地デジで数百、BS で千を超えうる（局数×1 日の番組数）。実数は要実測。
- キャッシュ表示 → ネット応答が異なれば `render()` が**もう一度全部**走る（`EpgCache.kt:195-211` の `loadWithCache`、`TimetablePage.kt:233-241`）。

**B-E2 初回表示までの API が直列 [事実]**
- チャンネルキャッシュが無いとき: `refreshChannels()` が `sync.refresh()` → `fetchChannels()` を直列（`TimetablePage.kt:207-213`）、その後 `fetchTimetable()`。3 往復。
- チャンネルキャッシュはあるが番組表が新鮮でないとき: `fetch` の中で `refreshChannels()`（2 往復）を終えてから `fetchTimetable()`（`:178-182`）。ここでも 3 往復が直列。`key` は既に確定しているので（`:176`）、番組表の取得はチャンネル更新の結果に依存していない。

**B-E3 JSON は「バイト列 → String → デコード」の 2 段コピー [事実] / 寄与は [要実測]**
- `ApiClient.decode()`（`ApiClient.kt:307-315`）が `body.bytes()` → `decodeToString()` → `decodeFromString()`。EPG は番組ごとに `description` と `detail`（`Phase3Models.kt:18-19`、詳細ダイアログで使用中のため削れない）を含み、応答が大きい。デコード自体は IO スレッドなのでメインスレッドは止めないが、一時メモリと GC が増える。

**B-E4 描画: 罫線を 1 本の巨大 Path で描く・通販セルの半透明 [事実] / 影響は [要実測]**
- 番組境界は全セル分の矩形を 1 つの `Path` にまとめて `drawPath`（`:348, 376, 412-416, 356`）。
- 通販番組セルは `alpha = 0.65f`（`:559`）。子を持つ View の alpha はフレームごとにオフスクリーン合成になる（Android の既定動作）。BS など通販が多い面でスクロール時の GPU 負荷になりうる。

### 2-4. 一覧 / EPG グリッドのスクロール

- **チャンネル一覧（RecyclerView）**: `CatalogAdapter.onBindViewHolder()`（`CatalogPage.kt:554-593`）→ `ChannelCard.bind()`（`ChannelCard.kt:107-131`）が bind のたびに正規表現でバッジ装飾（`decoratedTitle()`、`:151-169`）、`programTime()` で日時パース 4 回＋整形、`parseInstant()` 2 回。`loadCatalogImage()`（`CatalogImages.kt:9-31`）は bind ごとに認証ヘッダー組み立てと SHA-256。いずれもメインスレッド。1 回は小さいが、TV の 4 列グリッドで高速スクロールすると 1 フレームに複数枚 bind が重なる [要実測]。DiffUtil は非同期（ListAdapter）で問題なし。
- **ChannelCard の生成コスト**: MaterialCardView＋TextView 9＋MaterialButton＋LinearProgressIndicator。`compact` 切替（列数変化）で viewType が変わり全カード作り直し（`CatalogPage.kt:269-284, 535-539`）。頻度は低い。
- **番組表グリッド**: スクロール自体は ScrollView/HorizontalScrollView の移動だけで、表示リストは再生成されない。ただし子 View が数百〜千以上ある 1 枚の FrameLayout を毎フレーム描画対象として走査し、加えて B-E4 の Path と半透明合成がある [要実測]。
- **Coil**: 画像サイズは View サイズまたは明示 `size()`（`TimetableLogo.kt:24-26`）で縮小デコード済み。メモリキャッシュはヒープの 15%（`ViewerApplication.kt:16`）。問題は見当たらない。

### 2-5. メモリ・バッテリーの無駄

- **再生中の常駐ループがバックグラウンドでも回る [事実]**: `overlayUpdates` が 33ms 周期（`PlaybackActivity.kt:1624-1629`）、`progress` が 250ms 周期（`:1590-1623`）。いずれも `lifecycleScope` で、Activity が停止（画面オフ・ホーム・ミニプレーヤー）しても `releasePlayback()` まで止まらない。画面に出ていないのに毎秒 30 回 `findViewById` と字幕更新・再描画要求を行う。
- **実況描画が毎フレーム同じ計算をやり直す [事実]**: `PlaybackOverlay.drawComments()`（`PlaybackOverlay.kt:66-103`）がコメントごと・フレームごとに `replace()/take()` で文字列生成、`measureText()`、`Color.parseColor()` を `runCatching` 付きで実行。ライブの色は `#RRGGBB` に正規化済み（`LiveJikkyoSession.kt:192, 201-204`）だが、**録画のコメント色の形式はサーバー次第で、`"orange"` など Android が知らない色名だと毎フレーム例外生成になる**（要確認）。
- **字幕描画（JNI）がメインスレッド [事実]**: `CaptionPlayback.update()`（`CaptionPlayback.kt:56-87`）→ `NativeCaption.render()` と `Bitmap.createBitmap()` を overlay ループ内（メインスレッド）で実行。ネイティブが Debug 構成（最適化なし）でビルドされていればさらに遅い（CLEANUP L2、要確認）。
- **再生中の `/api/channels` 30 秒ポーリング**（`:1719-1729`）はバックグラウンド再生中も継続（コメント `:386` の設計どおり）。間引くと通知の番組名更新が遅れるため §4 W4。
- **EpgCache のメモリ保持 6 件**（`EpgCache.kt:185`）: 1 件 = 1 日×1 放送種別の全番組（説明・詳細つき）。合計の常駐量は要実測（heap dump）。
- **録画一覧の全件取得が最大 100 ページ直列** [事実]: 並べ替え・検索時の `loadAllRecordings()`（`CatalogPage.kt:349-382`）。タブを離れると `leaveRecordings()` → `reset()` でキャッシュを捨てる（`:188-190`）ため、戻って検索するたび全件再取得（保持は §4 W2）。

---

## 3. 施策の詳細

各施策: 変更内容 / 体感改善と根拠 / 計測方法 / リスクと検証 / 規模（小 ≒ 1 ファイル数十行、中 ≒ 2〜3 ファイル、大 ≒ 構造変更）。

### P1. 起動時同期で「内容が変わらなければ」リセットしない（B-S1）
- **変更**: `SettingsPage.refreshSync()` で、`sync.refresh()` / `adoptOnLogin()` の前後で `settings.clientSettings`（保存済み JSON 文字列）を比較し、**変化があったときだけ** `onConnectionSaved()` を呼ぶ。変化があった場合は現行どおり全リセット（結果同一）。
- **体感**: 同期 ON の利用者のコールドスタートで、チャンネル一覧の二重取得・接続の張り直し・一覧のちらつきが消える。EPG キャッシュがコールドスタートをまたいで残るため、**起動後に番組表を開くとキャッシュから即表示**される（v1.19 の設計意図どおりになる）。
- **計測**: §6 の起動ログで「`/api/channels` の発行回数（現状 2 回 → 1 回になるはず）」と「一覧が初めて表示されるまでの時間」を比較。`adb shell run-as jp.qko.konomitvviewer ls cache/epg_cache` でコールドスタート後もキャッシュファイルが残ることを確認（debuggable なので run-as 可）。番組表初回表示時間は P5 のログで。
- **リスク / 検証**: 同期した設定が実際に変わったとき（別端末でピン留め・28 時間表記を変更）に、従来どおり画面へ反映されること。ログイン直後の adopt（初回同期で設定が入る）で反映されること。⚠ 副作用として「MainActivity 再生成時に再生が止まる」現象（§8 F1）が、設定が変わらない場合は起きなくなる。これは不具合の解消だが挙動の変化なので、ユーザーに明示すること。
- **規模**: 小（`SettingsPage.kt` のみ）。

### P2. チャンネル情報をプロセス内で共有し、ザッピングの事前取得を省く（B-Z2）
- **変更**: `ViewerApplication` に「最後に取得した `List<LiveChannel>`・取得時刻・接続先」を持たせ、`MainActivity` のチャンネル取得、`PlaybackActivity.startChannelUpdates()`、`fetchLiveChannel()` がここを読み書きする。`PlaybackActivity` は作り直し直後でも**取得から 30 秒以内**の共有データがあれば `channelCatalog` に使う。30 秒は現行の更新周期（`:1728`）と同じなので、データの古さの上限は現状と変わらない。`program_present` の終了時刻を過ぎていれば使わず取得する。
- **体感**: 連続ザッピングで「切替前の `/api/channels` 全件取得」が消え、`resolve_ms` がその往復ぶん短くなる（推定）。作り直し直後の `startChannelUpdates()` 初回取得も、新鮮なら省けるためストリーム開始時の同時リクエストが 1 本減る。
- **計測**: `KonomiTune` ログの `resolve_ms` を、0.5〜1 秒間隔の連続ザッピング 20 回で中央値・p90 比較。`fetchLiveChannel` が走った回数を一時ログで数える。
- **リスク / 検証**: 接続先変更・ログアウト時に共有データを必ず破棄（`onConnectionSaved` 経路で消す）。番組の切り替わり時刻をまたぐザッピングで、バナーの番組名と実況の時刻基準（`programStart` → `liveProgramStart`、`:1850-1854`）がずれないこと。
- **規模**: 小〜中（`ViewerApplication.kt`、`PlaybackActivity.kt`、`MainActivity.kt`）。

### P3. Cast の初期化を再生開始の前から外す（B-Z5）
- **変更**: 次のどちらか。(a) MainActivity で一覧表示後のアイドル時（`Looper.myQueue().addIdleHandler`）に `CastContext.getSharedInstance(applicationContext)` を `runCatching` で一度だけ呼んで温めておく。(b) `PlaybackCast` の生成を初回フレーム描画後に遅らせる（`cast` は既に nullable で `?.` 運用なので受け皿はある）。まず (a) を推奨（再生画面のコードに触れない）。
- **体感**: アプリ起動後の**最初の再生**の立ち上がりから Cast 初期化時間が抜ける。2 回目以降は現状でも速いので変化なし。
- **計測**: コールドスタート直後の 1 回目の再生で `resolve_ms` を比較（10 回×force-stop）。Perfetto / Android Studio Profiler の System Trace で `PlaybackActivity.onCreate` 内の `CastContext` 区間を確認。
- **リスク / 検証**: Play Services の無い端末（一部 Android TV / Fire TV 系）で例外にならないこと（`runCatching` 必須）。Cast ボタンの表示・接続・切断・ローカル復帰が従来どおり。
- **規模**: 小（`MainActivity.kt` または `PlaybackActivity.kt`）。

### P4. 番組表の初回取得を並列化（B-E2）
- **変更**: `TimetablePage.load()` / `refreshChannels()` で、(1) `sync.refresh()` と `fetchChannels()` を `async` で並列に、(2) `fetch` 内の「チャンネル更新 → 番組表取得」を、番組表取得と並列にし、両方を待ってから現行と同じ順序で反映する。チャンネル更新が失敗した場合は現行と同じく例外を投げる（エラー表示の意味を変えない）。
- **体感**: 番組表を開いて表示されるまでの待ちが、直列 3 往復 → 並列で最長 1〜2 往復ぶんに（推定）。P1 でチャンネルキャッシュが残るようになると (2) の経路が主になる。
- **計測**: P5 で追加する `KonomiEpg` ログの「open → show」時間をキャッシュ無し（`pm clear` 後ログイン）/ チャンネルキャッシュのみ の 2 条件で比較。
- **リスク / 検証**: 取得中に日付・種別を切り替えたときのキャンセル（`job?.cancel()`）が両方の子リクエストに及ぶこと（構造化並行性で自然に満たす）。ピン留め種別（`key.pinned` が `sync.pinned` に依存、`:221`）は、key 確定前に同期結果が必要な (1) の経路では従来どおり同期結果を待ってから key を作る。
- **規模**: 小（`TimetablePage.kt`）。

### P5. 番組表セルの前計算とテーマ属性の一括解決（B-E1）
- **変更**:
  1. `render()` の前に、`Dispatchers.Default` で全番組について「top / bottom 座標、時刻文字列、背景色（ジャンル色のブレンド結果）、通販判定、contentDescription」を計算した軽量データを作る。`broadcastTime()` の文字列は**現行関数をそのまま使い**、`Instant` のパースを 1 回にまとめる（出力文字列は同一）。
  2. `MaterialColors.getColor`（surface / secondaryContainer）と `ruleColor` を `render()` 冒頭で 1 回だけ解決（色の値・参照トークンは不変）。
  3. メインスレッドは View 生成と行数計測だけを行う。
- **体感**: 番組表の表示・日付/種別切替・キャッシュ → 最新への差し替え時の「固まり」が短くなる（パースと整形がメインスレッドから外れる）。どれだけ減るかは要実測。
- **計測**: `render()` 全体と内訳（前計算 / View 生成 / 計測）を `android.os.Trace.beginSection("KonomiEpg.render")` と `SystemClock.uptimeMillis()` の差分ログ（`KonomiEpg render_ms=… cells=…`）で記録。Perfetto でメインスレッドの長いフレームを確認。地デジ / BS で各 10 回。
- **リスク / 検証**: 色・文字列が 1 px / 1 文字も変わらないこと（変更前後のスクリーンショットをピクセル比較、DESIGN-SMART §6 と同じ手順）。28 時間表記 ON/OFF、通販減光 ON/OFF、予約済みセル、ジャンル色のユーザー設定。**DESIGN-SMART D7（番組表）と同じ関数を触るので、P5 を先に入れて D7 は最後のまま**とする。
- **規模**: 中（`TimetablePage.kt`、必要なら `Phase3Models.kt` に純関数を追加）。

### P6. 実況描画の毎フレーム計算をコメント単位でキャッシュ（B-メモリ・バッテリー / スクロール感）
- **変更**: `PlaybackOverlay` でコメントごとに「表示用文字列（改行置換・300 文字切り詰め）」「色（parse 結果、失敗時 WHITE）」「`laneHeight` と size ごとの文字幅」を 1 回だけ計算して保持（`IdentityHashMap` か、コメントと並列の配列。`JikkyoComment` は data class なので同内容の別コメントを潰さないよう同一性で持つ）。`drawComments()` は値を引くだけにする。ハイライト判定も `highlighted` 変更時のみ再計算。
- **体感**: コメントが多い場面（録画の盛り上がり・人気番組のライブ）で、メインスレッドの描画時間が減り、操作 UI・シークバーのカクつきと発熱が減る（推定）。表示結果は同一。
- **計測**: コメントの多い**録画**を同じ位置から再生（再現性がある）し、`adb shell dumpsys gfxinfo jp.qko.konomitvviewer framestats` の Janky frames と 90/99 パーセンタイルを比較。Profiler の CPU で `PlaybackOverlay.onDraw` の割合。
- **リスク / 検証**: 画面回転・PiP で `laneHeight` が変わったとき幅を再計算すること。ミュート語・ハイライト語の変更が即反映されること。コメント検索の結果が変わらないこと。
- **規模**: 小（`PlaybackOverlay.kt`）。

### P7. バックグラウンド中は overlay ループを間引く（B-メモリ・バッテリー）
- **変更**: `PlaybackActivity.onStop()` でバックグラウンド継続（`continuesInBackground()`）になる場合、overlay ループを 1 秒周期にし、`captions.update()`（キューの吸い出しと字幕状態の更新）だけを続けて `invalidate()` はしない。`onStart()`（PiP 含む）で 33ms 周期に戻す。`progress` ループ（履歴・自動画質・段階的起動の判定を含む）は**触らない**。
- **体感**: 画面オフ・ホーム・ミニプレーヤー時の電池消費と発熱が減る（推定）。画面に出ている間の表示は同一。字幕の内部状態は吸い出しを続けるので、復帰時の字幕も同一。
- **計測**: 画面オフでライブを 30 分再生し、前後の `/proc/<pid>/stat` の utime+stime 差（`adb shell cat /proc/$(pidof jp.qko.konomitvviewer)/stat`）を比較。または `dumpsys batterystats --reset` → 30 分 → `dumpsys batterystats jp.qko.konomitvviewer` の CPU 時間。
- **リスク / 検証**: ミニプレーヤー表示中（MainActivity 前面、PlaybackActivity は停止）は字幕・実況が出ない現行仕様であることを確認してから入れる（ミニプレーヤーは別の `PlayerView` で overlay を持たない、`MiniPlayer.kt:29`）。PiP では従来どおり 33ms。復帰直後の実況コメント位置（`liveCommentOffset`）が変わらないこと。
- **規模**: 小（`PlaybackActivity.kt`）。

### P8. JSON をストリームのまま直接デコード（B-E3）
- **変更**: `ApiClient.decode()` を、OkHttp のコールバック内で `json.decodeFromStream<T>(body.byteStream())` する形にし、`bytes → String` の 2 段コピーをやめる。`SerializationException → ApiError.InvalidResponse`、HTTP エラー → `BadStatus`（`peekBody`）は現行と同じ変換を保つ。CLEANUP §4 の `Json` 設定 1 本化と同時に行うと手戻りがない。
- **体感**: 大きい応答（EPG・録画一覧・チャンネル一覧）で一時メモリと GC が減り、低メモリ端末での取得〜表示が安定する（推定・小〜中）。
- **計測**: Profiler の Memory で EPG 取得時の割り当て量（Allocations）とGC回数を比較。P5 のログで「応答受信 → show」時間。
- **リスク / 検証**: 途中切断時の例外型が `IOException` のまま上がること（エラー文言 `loadFailure()` の表示が同じ）。空ボディ・不正 JSON で従来と同じ「サーバーの応答形式が正しくありません」。
- **規模**: 小（`ApiClient.kt`）。

### P9. 再生画面の局ロゴを Coil（永続キャッシュ）経由に（B-Z3）
- **変更**: `startChannelUpdates()` の `fetchChannelLogo()` → `BitmapFactory.decodeByteArray()`（`PlaybackActivity.kt:1711-1714`）を、`viewer.catalogImages` を使った読み込み（`loadCatalogImage` と同じキー規則）に置き換える。
- **体感**: 再生開始・ザッピングごとのロゴ取得リクエストが消え（2 回目以降はディスクキャッシュ）、ストリーム開始時の同時リクエストが 1 本減る。
- **計測**: 一時ログで再生開始時の API 発行数。`first_byte_ms` の変化（期待は小、要実測）。
- **リスク / 検証**: LiveProgramPanel のロゴ表示サイズ・縦横比が同じこと。認証ヘッダー付き接続（Cloudflare Access）で取得できること。
- **規模**: 小（`PlaybackActivity.kt`、`LiveProgramPanel.kt` の `setLogo` 受け口）。

### P10. アップデート確認を一覧表示の後へ（B-S3）
- **変更**: `updates.check(manual = false)` を、チャンネル一覧の初回表示完了後（`submitList` のコールバック）または数秒後に遅らせる。
- **体感**: 低スペック端末で起動直後の CPU・通信の競合が減る（小、要実測）。アップデートダイアログが出る時刻が少し遅れるだけで、出る条件・内容は同じ。
- **計測**: §6 の起動ログ（一覧表示までの時間）。
- **リスク / 検証**: 画面回転・タブ切替をまたいでも二重に確認しないこと（`savedInstanceState == null` の条件を維持）。
- **規模**: 小（`MainActivity.kt`）。

### P11. 番組表の先読み（アイドル時・非モバイル回線のみ）
- **変更**: テレビタブの一覧表示から数秒後（アイドル時）、今日・既定種別（前回の種別）の番組表が `EpgCache` に新鮮な状態で無ければ取得して保存だけする。番組表表示中は翌日分を同様に先読み。`isCellular()` 相当の判定で**モバイル回線では行わない**。
- **体感**: 番組表タブを開いた瞬間に表示される（キャッシュ経路）。日付送りも即時。表示内容は通常取得と同じ（`FRESH_FOR` 30 分の規則もそのまま）。
- **計測**: P5 のログで「open → show」の分布（先読みヒット時はディスク読み＋render のみになる）。
- **リスク / 検証**: 通信量とサーバーの EPG 生成負荷が増える（ユーザーの自宅サーバー。**事前にユーザー了承を推奨**）。接続先変更時に先読みを止めること。予約変更時の `clearTimetables()` 後に古い先読みが書き戻されないこと（キーとジョブのキャンセルで担保）。
- **規模**: 小〜中（`TimetablePage.kt` か新規の小クラス、`MainActivity.kt`）。

### P12. 録画一覧の全件取得を並列化（2-5）
- **変更**: `loadAllRecordings()` で 1 ページ目の `total` から総ページ数を出し、2 ページ目以降を同時 3〜4 本で取得、**ページ順に**統合（現行の `linkedMapOf` の上書き順を保つ）。進捗表示は件数ベースのまま。
- **体感**: 録画の並べ替え（ローカル並べ替え系）・検索を始めたときの「取得中… n / total 件」の待ちが短くなる（総ページ数に比例して短縮、推定）。
- **計測**: 一時ログで全件取得の所要時間。録画件数（ページ数）とともに記録。
- **リスク / 検証**: サーバーへの同時負荷（自宅サーバーの録画 DB）。取得中の録画追加でページ境界がずれる問題は現行と同等。途中失敗時のエラー表示が同じ。
- **規模**: 小（`CatalogPage.kt`）。CLEANUP §5 の CatalogPage 分割より先に入れるか後にするかは Phase B で一本化。

### P13. 最初に見えないページの遅延生成（B-S2）
- **変更**: `TimetablePage`・録画 `CatalogPage`・`SettingsPage` を `lazy` にし、タブを初めて開いたときに生成。ただし次を**必ず保つ**:
  - 起動時の同期（`SettingsPage` init の `refreshSync(adopt = true)`）は MainActivity 側から起動時に実行する（遅延生成で同期のタイミングが変わると挙動変化になる）。
  - `onStart()` の `timetable.reservationsChanged()`（`MainActivity.kt:151-154`）は、未生成なら `viewer.epgCache.clearTimetables()` だけ行う（現行も非表示時はキャッシュ消去のみ）。
  - `onConnectionSaved` の `timetable.reset()` 等も、未生成なら `epgCache.clear()` 等の等価処理に置き換える。
- **体感**: コールドスタートの onCreate が短くなる（`PlayerView` inflate 等が抜ける、低スペック TV で効く、要実測）。
- **計測**: `adb shell am start -W -S -n jp.qko.konomitvviewer/.MainActivity` の `TotalTime` を 10 回。Perfetto で `MainActivity.onCreate` の長さ。
- **リスク / 検証**: 中。下部タブとリモコンのフォーカス移動（`bottomNavigationFocus` の結線、`:109-111`）、状態復元（`savedInstanceState` の `tab`・`channelTab`）、録画予約からの番組表更新コールバック。
- **規模**: 中（`MainActivity.kt` 中心）。

### P14. 番組表セルの文字レイアウトを裏で前計算（B-E1 の残り）
- **変更**: P5 の前計算スレッドで、タイトル・時刻の `PrecomputedTextCompat` を、テンプレート TextView の `TextViewCompat.getTextMetricsParams()` で作っておき、セルでは `TextViewCompat.setPrecomputedText()` で設定してから現行どおり `measure()` する。
- **体感**: P5 後も残るメインスレッドの文字計測（推定で render の大半）を短縮。
- **計測**: P5 と同じログで `measure` 内訳の比較。
- **リスク / 検証**: 中。パラメータ（文字サイズ・書体・`includeFontPadding`・改行方式）が 1 つでも違うと `setPrecomputedText` が例外を投げる。fontScale 変更時の作り直し。行数判定の結果（何行出るか）がピクセル比較で同じこと。
- **規模**: 中（`TimetablePage.kt`）。P5 の後。

### P15. EpgCache のメモリ保持件数の見直し（計測してから）
- **変更**: heap dump で `EpgCacheFile` の保持量を測り、大きければ `MEMORY_ENTRIES` を 6 → 2〜3 に。表示結果は同じ（あふれた分はディスクから読む）。
- **計測**: Android Studio の heap dump で `EpgResponse` の Retained size、`dumpsys meminfo` の Java Heap。
- **リスク**: 低。日付を何度も往復する操作でディスク読み込みが増える（P5 のログで確認）。
- **規模**: 小（`EpgCache.kt` 定数 1 か所）。

### P16. 番組表の描画負荷（計測してから）
- **変更候補**: (a) 罫線を `Path` ではなく `drawRect` のループ（または `FloatArray` の一括描画）にする。アンチエイリアス無しの軸平行矩形なので同じピクセルになるはず（ピクセル比較で確認）。(b) 通販セル（alpha 0.65）が描画のボトルネックと分かった場合のみ、そのセルに `LAYER_TYPE_HARDWARE` を設定してオフスクリーン合成を使い回す（見た目は同じ合成方式）。**`hasOverlappingRendering=false` は色が変わるので使わない**（§4 W7）。
- **計測**: 番組表を一定速度でスクロール（`adb shell input swipe` を 20 回）しながら `dumpsys gfxinfo … framestats`、Profiler の GPU レンダリング。
- **規模**: 小。D7 の罫線ヘアライン化と同じ箇所なので、D7 と同時に扱うかを Phase B で決める。

### P17. ザッピング時の MediaSession / サービス引き継ぎ（B-Z4）
- **変更**: `switchingTarget` 中の `closed()` / `detach()` では session とサービスを解放せず保持し、新しい Activity の `attach()` で `session.player` を差し替える。切替が失敗・中断したら現行どおり解放。
- **体感**: ザッピングごとのセッション破棄・再生成とサービス再起動が消え、通知のちらつきも消える。時間短縮は要実測。
- **リスク**: 中。旧プレーヤー解放から新プレーヤー接続までの間、session が解放済みプレーヤーを指す。通知・ロック画面・Bluetooth ボタンからの操作がこの間に来たときの挙動、リーク（切替失敗時）を検証。
- **規模**: 中（`PlaybackSessions.kt`、`PlaybackActivity.kt`）。

### P18. ライブ TS の抽出器を直接指定（B-Z6）
- **変更**: ライブは `TsExtractor` だけを返す `ExtractorsFactory` を使う。
- **体感**: 小（sniff の数 ms、推定）。
- **リスク**: サーバーが TS 以外（エラーページ等）を返したときのエラー種別が変わりうる（表示文言は同じ「再生できませんでした」系の想定、要確認）。優先度低。
- **規模**: 小。

### P19.（Phase C 候補）ザッピングを Activity 作り直しなしで行う（B-Z1）
- **変更**: `changeChannel()` の `recreate()` をやめ、同じ Activity・同じ `PlayerView`・同じ ExoPlayer に新しい MediaSource を設定し、局ごとの状態（実況、番組パネル、字幕キュー、履歴、録画ボタン、Cast 等）を明示的に初期化する。
- **体感**: ザッピングの `resolve_ms` から「View 全体の再構築」「ExoPlayer の生成と同期解放」「MediaSession 再構築」がまとめて消える。**ザッピング体感に最も効く本命**（推定）。
- **リスク**: **高**。現行は「作り直しで全状態を確実に初期化する」設計（`:239` のコメント）で、`lateinit` 共有状態が非常に多い。初期化漏れは「前の局の実況が流れる」「録画ボタンが前の番組を指す」など気づきにくい不具合になる。CLEANUP §5 の `PlaybackActivity` 分割（`PlaybackRemoteKeys` / `PlaybackJikkyo` 等）を先に済ませてから着手するのが安全。
- **計測**: `resolve_ms`・`first_frame_ms` の中央値 / p90（連続ザッピング 50 回）。
- **規模**: 大（`PlaybackActivity.kt` 全般）。

### P20.（Phase C 候補）番組表の仮想化
- **変更**: 表示範囲＋余白ぶんのセルだけを View 化し、スクロールに応じて生成・再利用する（または列単位のカスタム描画 View）。
- **体感**: 番組表の表示・切替が局数・番組数にほぼ依存しなくなる（推定・大）。
- **リスク**: **高**。リモコン操作（`remoteColumns` が全セルの View を前提、`TimetablePage.kt:65-66, 435-475`）、フォーカスリング、TalkBack（セルの contentDescription）を作り直す必要。DESIGN-SMART D7 とも衝突。
- **規模**: 大。

---

## 4. ⚠挙動（結果・表示内容・タイミングの意味が変わるもの。実施はユーザー判断）

| # | 案 | 速くなる点 | 何が変わるか |
|---|---|---|---|
| W1 | テレビタブを前回取得のチャンネル一覧で先に表示し、裏で更新 | コールドスタートで一覧が即出る（起動体感は最大級） | 数秒〜最大 24h 前の「放送中の番組」「視聴数」が一瞬表示される。鮮度上限を数分に絞っても「古い情報が見える」ことは変わらない |
| W2 | 録画一覧の全件キャッシュをタブ離脱後も保持 | 録画タブに戻ったときの再取得・検索の待ちが消える | 新しい録画が引っ張って更新するまで出ない。スクロール位置も保持されるようになる |
| W3 | ザッピングの 240ms 待ちを短縮、または 1 回目の押下は即切替 | `resolve_ms` が直接短くなる | 素早く 2 回押したとき途中の局を一瞬選局する（チューナー確保が増える）。押し方による結果が変わる |
| W4 | バックグラウンド再生中の `/api/channels` 30 秒ポーリングを間引く／番組終了時刻に合わせる | 電池・通信 | 通知・ロック画面の番組名、視聴数の更新が遅れる |
| W5 | `/settings/server`（バックエンド種別）、`/niconico/auth`、`/users/me` をプロセス内でキャッシュ | 再生開始時の同時リクエスト減 | サーバー側の設定変更・ニコニコ連携の変更がアプリ再起動まで反映されない |
| W6 | 実況の接続開始を初回フレーム後に遅らせる | ストリーム開始時の競合減 | **非推奨**: 遅らせた間のライブコメントを取りこぼす |
| W7 | 番組表の通販セルで `hasOverlappingRendering=false` | 半透明合成のコスト削減 | **禁止**: 背景と文字が別々に半透明になり色が変わる（色トークン固定ルール違反） |
| W8 | TS 抽出で非 IDR キーフレームから表示開始（`FLAG_ALLOW_NON_IDR_KEYFRAMES` 等） | 初回フレームが早まる可能性 | **非推奨**: 開始直後に映像が乱れうる |

---

## 5. 優先順位（体感効果 ÷ リスク）

採点: 効果 大=3 / 中=2 / 小=1、リスク 低=1 / 中=2 / 高=3、スコア = 効果 ÷ リスク。同点は規模の小さい順。効果は全て推定で、§6 の計測で入れ替えてよい。

| 順 | 施策 | 対象面 | 効果 | リスク | スコア | 規模 | 主な計測 |
|---|---|---|---|---|---|---|---|
| 1 | **P1** 起動時同期のリセット省略 | 起動・EPG | 大（同期 ON 時） | 低 | 3.0 | 小 | 起動ログ・`/channels` 回数・キャッシュ残存 |
| 2 | **P2** チャンネル情報のプロセス内共有 | ザッピング | 中 | 低 | 2.0 | 小〜中 | `resolve_ms`（連続ザッピング） |
| 3 | **P3** Cast 初期化の前倒し | 初回再生 | 中（要実測） | 低 | 2.0 | 小 | 初回 `resolve_ms`・System Trace |
| 4 | **P4** 番組表初回取得の並列化 | EPG | 中 | 低 | 2.0 | 小 | `KonomiEpg` open→show |
| 5 | **P6** 実況描画のキャッシュ | 再生中の滑らかさ | 中 | 低 | 2.0 | 小 | gfxinfo framestats |
| 6 | **P5** 番組表セルの前計算 | EPG | 中 | 低 | 2.0 | 中 | `KonomiEpg render_ms` |
| 7 | P11 番組表の先読み | EPG | 大 | 中 | 1.5 | 小〜中 | open→show 分布 |
| 8 | P8 ストリームデコード | EPG・一覧 | 小〜中 | 低 | 1.0 | 小 | Allocations |
| 9 | P9 再生画面ロゴを Coil へ | 再生開始 | 小 | 低 | 1.0 | 小 | API 発行数 |
| 10 | P10 アップデート確認の後回し | 起動 | 小 | 低 | 1.0 | 小 | 起動ログ |
| 11 | P15 EpgCache メモリ件数 | メモリ | 小 | 低 | 1.0 | 小 | heap dump |
| 12 | P16 番組表の描画負荷 | スクロール | 小（要実測） | 低 | 1.0 | 小 | framestats |
| 13 | P7 バックグラウンドのループ間引き | バッテリー | 中 | 中 | 1.0 | 小 | CPU 時間 |
| 14 | P12 録画全件取得の並列化 | 録画検索 | 中 | 中 | 1.0 | 小 | 取得時間 |
| 15 | P13 ページの遅延生成 | 起動 | 中 | 中 | 1.0 | 中 | `am start -W` |
| 16 | P14 PrecomputedText | EPG | 中 | 中 | 1.0 | 中 | render 内訳 |
| 17 | P17 MediaSession 引き継ぎ | ザッピング | 小〜中 | 中 | 0.75 | 中 | `resolve_ms` |
| 18 | P18 TsExtractor 直指定 | 再生開始 | 小 | 低〜中 | 0.75 | 小 | `first_frame_ms` |
| — | P19 作り直しなしザッピング | ザッピング | 大 | 高 | 1.0 | **大** | `resolve_ms` / `first_frame_ms` |
| — | P20 番組表の仮想化 | EPG | 大 | 高 | 1.0 | **大** | render_ms・framestats |

### Phase B の主軸（Codex 実装担当向け）

**主軸 = 順位 1〜6（P1, P2, P3, P4, P6, P5）**。いずれもクライアント内で完結し、表示結果を変えず、1 施策 1〜2 ファイルで戻しやすい。

- 実施順の推奨: **§6 の基準計測 → P1 → P2 → P3 → P4 → P6 → P5**。P1 は P4・P11 の効果の前提（チャンネルキャッシュが残るようになる）なので最初。
- 各施策は「1 施策 = 1 コミット = 1 ビルド」で、§6 の計測値を前後で記録する。
- 主軸と同時に入れてよい小粒: P8（CLEANUP §4 の Json 1 本化と一緒に）、P9、P10。
- P11（先読み）は効果が大きいが通信量・自宅サーバー負荷が増えるので、**ユーザー了承後**に主軸の次へ。
- P19・P20 は Phase C（PlaybackActivity 分割・D7 完了後）。

### 既存の Phase B ブリーフとの衝突

- `BRIEF-CODEX-PHASE-B.md` の §5 ファイル移動・改名（`Phase3Models` 改名、`UiCommon.kt` への移動）は、P5・P13 と同じファイルを触る。**改名・移動を先に一括で済ませてから高速化に入る**か、逆にするかを一本化すること（混ぜるとレビュー差分が読めなくなる）。
- DESIGN-SMART D5（ChannelCard）・D7（番組表）は P5・P14・P16 と同じ関数を触る。高速化を先、D7 を最後（現行方針どおり）にし、D7 後に P5 のピクセル比較をもう一度行う。

---

## 6. 計測の共通手順（Phase B 着手前に v1.19 で基準値を取る）

配布物は debug（debuggable）ビルドなので、計測も同じ debug ビルドで行う（実運用と同条件）。各条件 10 回以上、中央値と p90 を記録。端末は普段使う TV 端末とスマホの 2 台以上。

1. **起動**
   - `adb shell am force-stop jp.qko.konomitvviewer` → `adb shell am start -W -n jp.qko.konomitvviewer/.MainActivity` の `TotalTime`（初回描画まで）。
   - これだけでは一覧表示まで測れないため、**計測ログを 1 本追加**する（Phase B の最初のコミット、挙動不変）: タグ `KonomiStartup` で `process_start`（`Process.getStartElapsedRealtime()`）からの経過として `oncreate`、`channels_request`、`channels_response`、`channels_shown`（`submitList` コールバック）、`sync_response` と、`/api/channels` の発行回数。URL・認証情報はログに出さない（`TuneTiming` と同じ方針）。
   - 条件: 同期 ON / OFF、Wi-Fi / モバイル。
2. **再生開始・ザッピング**: 既存の `KonomiTune` ログ（`adb logcat -s KonomiTune`）。一覧からの再生 20 回、連続ザッピング（0.5 秒間隔・2 秒間隔）各 20 回。ザッピングは `resolve_ms − 240` を「クライアント側の切替コスト」として併記。コールドスタート直後の 1 回目は別集計（P3 用）。
3. **EPG**: `KonomiEpg` ログを追加（`open`、`cache_hit`/`miss`、`response`、`render_ms`、`cells`）。地デジ / BS、キャッシュ有 / 無。Perfetto（`adb shell perfetto` か Android Studio の System Trace）でメインスレッドの長いフレーム。
4. **スクロール**: `adb shell dumpsys gfxinfo jp.qko.konomitvviewer reset` → 一定操作（`adb shell input swipe` 20 回、TV はリモコン長押し）→ `dumpsys gfxinfo jp.qko.konomitvviewer framestats` の Janky frames / 90・99 パーセンタイル。対象: テレビタブ（4 列）、番組表（縦・横）、録画タイル。
5. **メモリ**: 番組表で日付を 7 日送った後の `adb shell dumpsys meminfo jp.qko.konomitvviewer`（Java Heap / Graphics）と heap dump。
6. **バッテリー**: 画面オフでライブ 30 分の CPU 時間（P7 の手順）。

---

## 7. 軽量化項目（CLEANUP-PLAN）の仕分け

| 項目 | 判定 | 理由 |
|---|---|---|
| **L2 ネイティブ最適化ビルド** | **副次的に実施可・高速化にも効く** | 字幕描画 `NativeCaption.render()` は再生中にメインスレッドの overlay ループ内で動く（`CaptionPlayback.kt:36-46, 56-87`）。Debug 構成（最適化なし）なら最適化ビルドで字幕切替時のメインスレッド停止が短くなる。**速度目的なら `-Os` より `-O2`（または FreeType / libaribcaption を `-O2`）を推奨**（サイズ削減は `-Os` より小さくなる）。前提の `CMAKE_BUILD_TYPE` 確認（CLEANUP §7）を先に。字幕・文字スーパーの表示確認は必須 |
| L1 ローケル絞り込み | 副次的に実施可 | 速度とは独立（resources.arsc が小さくなるだけで、起動時間への効果はほぼ無いと推定）。高速化施策と同じファイルを触らない |
| L6 レガシー mipmap PNG 削除 | 副次的に実施可 | 速度・高速化施策と無関係 |
| L7 packaging excludes | 副次的に実施可 | 速度と無関係。`DebugProbesKt.bin` はデバッガ用で実行時は読まれない |
| L8 未使用依存宣言の削除 | 副次的に実施可 | 推移依存なら APK も速度も変わらない。高速化施策と競合しない |
| L9 ABI 別 APK 分割 | 対象外のまま | CLEANUP で非推奨（`AppUpdate` の改修が要る） |
| **L3 32bit ABI 切り捨て** | **今回の対象外** | ユーザー判断待ち。分析にも含めない |
| **L4 / L5 R8 有効化・release 化** | **今回の対象外** | ユーザー判断待ち。分析にも含めない（§0 の debuggable の注記も参照） |

CLEANUP §3〜§5（デッドコード・重複統合・改名）は速度に影響しないが、P5・P8・P13 と同じファイルを触るので順序の一本化が必要（§5 末尾）。§4 の `Json` 1 本化は P8 と同時に行うのが効率的。

---

## 8. 分析中に見つけた既存の問題（高速化とは別に報告）

**F1. MainActivity が作り直されると、再生中の番組が止まる疑い（要実機確認）**
- 根拠: §2-1 B-S1 の流れで、`onConnectionSaved` の先頭が `PlaybackSessions.stop()`（`MainActivity.kt:86`）。ログイン済み・同期 ON なら、MainActivity の生成（`onCreate`）のたびに、同期 API の応答後これが実行される。
- 起きうる場面: ミニプレーヤー表示中にスマホを回転（MainActivity は `configChanges` 指定なしで作り直し）、PiP 再生中にランチャーからアプリを開き直したとき MainActivity が既に破棄されていた場合、低メモリでシステムが MainActivity を破棄した後の復帰。
- 影響: ミニプレーヤー / PiP の再生がユーザー操作なしで止まる。あわせて EPG キャッシュが消える。
- 対応: P1 で「設定が変わらない場合」は解消する。設定が変わった場合も止めるべきかは別途判断（本来の目的は接続先変更時のリセットと思われる）。

---

## 9. 要確認リスト

- [ ] ユーザーが「設定をデバイス間で同期する」を ON にしているか（P1 の効果の有無が決まる）
- [ ] F1 の再現（ミニプレーヤー再生中にメイン画面を回転）
- [ ] 録画コメントの `color` がサーバーから `#RRGGBB` で来るか、色名（`orange` 等）が混ざるか（P6 の効果の大きさ）
- [ ] debug バリアントの CMake が Debug 構成か（L2 の速度効果の前提）
- [ ] 同梱の play-services-cast-framework のバージョン（P3 で非同期版 `getSharedInstance(Context, Executor)` を使う場合）
- [ ] EPG 1 日分の応答サイズとセル数（地デジ / BS）、`render()` の実時間（§6-3）
- [ ] `ExoPlayer.release()` とアクティビティ作り直しが `resolve_ms` に占める割合（P19 の着手判断）
- [ ] P11（番組表の先読み）の通信量・自宅サーバー負荷についてユーザーの了承
