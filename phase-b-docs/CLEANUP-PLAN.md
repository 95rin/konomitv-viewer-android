# CLEANUP-PLAN.md — KonomiTV Viewer Android 整理と軽量化の計画

対象: `src/`（v1.19 / versionCode 20、配布 APK 18,080,151 バイト）。作成: 2026-12-16（Phase A・読み取り専用）。
**大前提: 振る舞いを変えない。** 振る舞いが少しでも変わる項目には「⚠振る舞い」と明記する。

---

## 0. 前提と制約

- 配布 APK は **debug ビルド**で、アプリ内アップデート（`AppUpdate.kt`：GitHub Releases の `konomitv-viewer-android.apk` を DL → パッケージインストーラ）で更新している。
- `build.gradle.kts` に `buildTypes` / `signingConfigs` / `minify` の記述は**一切無い** → debug 既定（R8 なし・`debuggable=true`・ビルドした PC の `~/.android/debug.keystore` で署名）。
- 本分析ではビルドもしておらず、APK 本体もこのディレクトリに無い。**サイズの数値はすべてソースと依存構成からの推定**で、実測値ではない。Phase B の最初に §1-3 の手順で実測すること。

### ⚠ 最重要リスク：署名

アップデートで入れる APK の署名が 1 bit でも違うと、Android はインストールを拒否する（「既存のパッケージと競合」）。回避するにはアンインストールが必要で、**`android:allowBackup="false"`（AndroidManifest）なので接続先 URL・Cloudflare Access の Client ID/Secret・ログイン情報・ピン留め等の端末内設定が全て消える**。
署名が変わる原因になるもの:
1. `release` ビルドタイプへの切り替え（署名設定を書かない場合は未署名/別鍵）
2. 別の PC・新しい VM・ユーザープロファイル再作成でのビルド（`debug.keystore` が新しく生成される）
3. CI への移行

→ **Phase B に入る前に、現在の配布 APK に使った `debug.keystore` をバックアップし、その SHA-256 指紋を記録すること**（鍵ファイルの中身やパスワードはチャット・リポジトリに書かない）。指紋確認は `apksigner verify --print-certs <配布APK>` とビルド後 APK の比較で行う。

---

## 1. APK 18.08MB の内訳推定

### 1-1. 構成要素ごとの根拠と推定

| 区分 | 根拠（ソース上の事実） | 推定サイズ（APK 内） | 確度 |
|---|---|---|---|
| **DEX（Java/Kotlin コード）** | R8 無効なので依存ライブラリ全クラスが丸ごと入る。主な依存: Media3 9モジュール（exoplayer, hls, datasource-okhttp, ui, session, transformer, effect, muxer, cast）＋ Media3 が依存する **Guava**、media3-cast 経由の **Google Play Services（cast-framework / base / basement 等）**、Material Components 1.12、AppCompat/AndroidX Core/Fragment/Lifecycle、Kotlin stdlib・coroutines・kotlinx.serialization、OkHttp/Okio、Coil、NanoHTTPD、アプリ本体（約 10k 行） | 圧縮後 **7〜10MB**（非圧縮 dex 合計 15〜20MB 程度） | 中（要実測） |
| **ネイティブライブラリ `libviewer_caption.so`** | `ndk.abiFilters = arm64-v8a, armeabi-v7a`（**2 ABI**）。`CMakeLists.txt` で libaribcaption（commit 4a4ef08）＋ **FreeType を静的に埋め込み**（`ARIBCC_USE_EMBEDDED_FREETYPE ON`）、C++ STL も AGP 既定で静的リンク。debug バリアントは CMake が **Debug 構成（最適化なし）**でビルドされる（AGP の既定動作。要確認: ビルドログの `CMAKE_BUILD_TYPE`）。minSdk 26 のため `.so` は APK 内で**非圧縮格納**（AGP 既定 `useLegacyPackaging=false`）＝サイズがそのまま効く | 1 ABI あたり **1.5〜3MB**、2 ABI で **3〜6MB** | 中（要実測） |
| **resources.arsc ＋ res/** | アプリ自身のリソースは極小（drawable 6、mipmap PNG 5枚 計 25KB、nodpi PNG 15KB、文字列 2）。大半は Material / AppCompat / Media3-UI / Play Services / MediaRouter の**全言語の文字列**とレイアウト・drawable。targetSdk 35 のため resources.arsc は非圧縮格納 | **2〜4MB** | 中（要実測） |
| フォント | **APK にフォントは入っていない**（`res/font` も `assets/fonts` も無い。libaribcaption は端末のシステムフォントを使う設計 — 要確認: `FontProvider` の選択はライブラリ既定） | 0 | 高 |
| assets | `assets/licenses/` 2ファイル（FreeType.txt 6.7KB, libaribcaption.txt 1KB） | 約 8KB | 高 |
| META-INF・kotlin メタデータ・署名 | `kotlin/*.kotlin_builtins`、各ライブラリの `META-INF/*.version` 等 | 0.1〜0.3MB | 低〜中 |

合計の推定レンジは 12〜20MB で、実測 18.08MB と矛盾しない。**大きいのは DEX と .so の 2 つ**、次がリソース。

### 1-2. 依存ライブラリの使用状況（import の実数から）

| 依存 | 使用箇所 | 判定 |
|---|---|---|
| `androidx.constraintlayout:constraintlayout:2.2.0` | **import 0件**、XML レイアウトも無し | 直接は未使用。ただし Material Components が constraintlayout に依存している可能性があり（**要確認**: `./gradlew :app:dependencies`）、その場合は宣言を消しても旧バージョンが推移的に残るだけで**サイズはほぼ減らない** |
| `media3-effect` / `media3-muxer` | 直接 import 0件（`InAppMuxer` は transformer パッケージ） | `media3-transformer` の推移依存のはず（**要確認**）。宣言削除は整理目的のみ、サイズ効果なし |
| `media3-transformer` | `PlaybackClip.kt`（切り抜き書き出し） | 使用中・削除不可 |
| `media3-cast` + `mediarouter` | `PlaybackCast.kt`, `PlaybackActivity.kt`（Cast ボタン） | 使用中。Play Services 一式を連れてくる最大級の依存 |
| `media3-session` | `PlaybackSessions.kt`（通知・バックグラウンド再生） | 使用中 |
| `media3-ui` | `PlayerView`, `DefaultTimeBar`, `AspectRatioFrameLayout` | 使用中 |
| `nanohttpd` | `CastHlsRelay.kt` | 使用中 |
| `swiperefreshlayout` / `recyclerview` | `CatalogPage.kt` | 使用中 |
| `coil` | `CatalogImages.kt`, `ViewerApplication.kt` ほか | 使用中 |
| `appcompat` / `activity-ktx` / `lifecycle-runtime-ktx` / `material` / `okhttp` / `kotlinx-serialization-json` | 多数 | 使用中 |

### 1-3. Phase B 最初の実測手順（実装担当が実行）

1. 現行配布 APK に対して `apkanalyzer apk file-size` / `apkanalyzer files list` で `classes*.dex`・`lib/*/libviewer_caption.so`・`resources.arsc`・`res/` の実サイズを取る（または Android Studio の APK Analyzer）。
2. `apkanalyzer dex packages --defined-only` でパッケージ別のメソッド数を取り、Guava / Play Services / Material の比率を確認。
3. `./gradlew :app:dependencies --configuration debugRuntimeClasspath` で constraintlayout・effect・muxer が推移依存か確認。
4. ビルドログで CMake の `CMAKE_BUILD_TYPE`（Debug か）を確認。
5. 以降の各施策は「1 施策 = 1 ビルド」で前後の APK サイズを記録する。

---

## 2. 軽量化の打ち手（期待削減量はすべて推定）

| # | 打ち手 | 期待削減 | リスク | 署名 | 振る舞い |
|---|---|---|---|---|---|
| L1 | **ローケル絞り込み**（`androidResources { localeFilters += listOf("ja", "en") }`、AGP 8.7 では `defaultConfig.resourceConfigurations += listOf("ja","en")`） | 0.3〜1.5MB | 低 | 不変 | アプリ UI は元から日本語直書き。ライブラリ由来の文言（Cast ダイアログ等）が ja/en/既定以外の端末言語で英語になる程度 |
| L2 | **ネイティブを最適化ビルド**（`CMakeLists.txt` で `viewer_caption` と `aribcaption` に `-Os`（または `-O2`）、`-ffunction-sections -fdata-sections` ＋ `-Wl,--gc-sections`、`-Wl,--exclude-libs,ALL`。もしくは debug バリアントでも `CMAKE_BUILD_TYPE=MinSizeRel` を渡す） | .so が 20〜50% 減 → 0.6〜3MB | 低〜中 | 不変 | 出力は同一のはず。字幕描画が速くなる見込み。**字幕・文字スーパーの表示確認が必須**（外字・DRCS・ルビ） |
| L3 | **armeabi-v7a を外す**（arm64-v8a のみ） | 1.5〜3MB（1 ABI 分、非圧縮のため丸ごと） | **高** | 不変 | ⚠振る舞い：32bit のみの端末（廉価 Android TV/チューナーBOX に多い）では**インストール自体が `INSTALL_FAILED_NO_MATCHING_ABIS` で失敗**する。既に入っている端末では「更新できない」状態になる。**全利用端末で `adb shell getprop ro.product.cpu.abilist` を確認するまで実施禁止**（要確認） |
| L4 | **R8 を debug ビルドタイプで有効化**（`buildTypes.getByName("debug") { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro") }`）※署名は debug 鍵のまま | DEX 50〜70% 減 → **4〜7MB**、リソース縮小で追加 0.2〜1MB | **高** | 不変（debug 鍵のまま） | ⚠ 下記 §2-1 のキープ漏れがあると実行時クラッシュ。スタックトレースが難読化される（`mapping.txt` を版ごとに保管） |
| L5 | release ビルドタイプ ＋ `signingConfig = signingConfigs.getByName("debug")` | L4 と同程度＋ `debuggable=false` による実行速度向上（ART がプロファイル最適化を行う） | 中〜高 | **同一鍵を明示すれば不変。指定し忘れると変わる** | `debuggable` が false になる（adb からの `run-as` 不可など開発手順への影響のみ）。L4 の後に検討 |
| L6 | レガシー mipmap PNG の削除（`mipmap-{m,h,x,xx,xxx}hdpi/ic_launcher.png`） | 約 25KB | 低 | 不変 | minSdk 26 のため常に `mipmap-anydpi-v26/ic_launcher.xml`（アダプティブ）が使われ、PNG は実行時に参照されない。ただし一部ランチャーが `roundIcon` に PNG を要求する例は無い想定（要確認: 実機ランチャーで表示確認） |
| L7 | `packaging.resources.excludes += listOf("META-INF/*.version", "META-INF/**/LICENSE*", "kotlin/**.kotlin_builtins", "DebugProbesKt.bin")` | 0.05〜0.3MB | 低〜中 | 不変 | `kotlin_builtins` は kotlin-reflect 使用時のみ必要（本アプリは reflect 不使用・要確認）。`DebugProbesKt.bin` はコルーチンデバッガ用 |
| L8 | 未使用依存宣言の削除（constraintlayout / effect / muxer） | ほぼ 0（§1-2 参照） | 低 | 不変 | 整理目的。推移依存の確認後に実施 |
| L9 | ABI 別 APK 分割 | 1 ABI 分 | 中 | 不変 | ⚠振る舞い：`AppUpdate` は単一アセット名 `konomitv-viewer-android.apk` 固定（`AppUpdate.kt:225`）なので、更新処理の改修が必要。**本計画では非推奨** |

推奨順: **L1 → L2 → L6/L7/L8 →（実機 ABI 確認後）L3 → L4 →（必要なら）L5**。L1+L2 だけで 1〜4MB、L4 まで行えば 18MB → 推定 7〜10MB。

### 2-1. R8（L4/L5）で壊れやすい箇所と必要なキープ

| 箇所 | 状況 | 対応 |
|---|---|---|
| **JNI（`caption_jni.cpp`）** | C++ 側が `Java_jp_qko_konomitvviewer_NativeCaption_*` の関数名でバインドし、`FindClass("jp/qko/konomitvviewer/CaptionImage")` / `CaptionFrame` とコンストラクタシグネチャ `(IIII[I)V` / `(JJ[Ljp/qko/konomitvviewer/CaptionImage;)V` を**文字列で**参照 | 3 クラスとも既に `@androidx.annotation.Keep` 付き（`CaptionPlayback.kt:7-14`）。念のため `proguard-rules.pro` に `-keep class jp.qko.konomitvviewer.NativeCaption { *; }` `-keep class jp.qko.konomitvviewer.CaptionImage { <init>(...); }` `-keep class jp.qko.konomitvviewer.CaptionFrame { <init>(...); }` を明記。**パッケージ名・クラス名・フィールド順の変更は C++ 側と同時でなければ禁止**（失敗時は `LinkageError` が握りつぶされ「字幕が出ないだけ」になり気付きにくい: `CaptionPlayback.kt:15-21`） |
| **kotlinx.serialization** | `@Serializable` が `Models.kt`, `Phase3Models.kt`, `JikkyoModels.kt`, `EpgCache.kt`（`private data class EpgCacheFile`, `private class ChannelsCacheFile`）にある。`decode<T>()` の reified 経由で serializer を取得 | 1.7.3 はライブラリ同梱の R8 ルールでコンパイラプラグイン生成 serializer を保持するが、**private クラス・companion 経由の取得は要検証**。公式 README の推奨ルール（`-keepclassmembers @kotlinx.serialization.Serializable class ** { *** Companion; }` 等）を追加。EPG キャッシュはファイルに JSON 保存しているので、**プロパティ名は JSON キーなので R8 でも変わらない**が、検証として「旧版で作ったキャッシュを新版で読めること」を確認 |
| **Cast の OptionsProvider** | `AndroidManifest.xml` の `<meta-data android:value="androidx.media3.cast.DefaultCastOptionsProvider">` は**文字列のクラス名**で、Cast SDK がリフレクションで生成。aapt2 は meta-data 値からキープルールを生成しない | media3-cast の同梱ルールで保持されるか**要確認**。保険として `-keep class androidx.media3.cast.DefaultCastOptionsProvider { <init>(); }` |
| Manifest 登録クラス | `ViewerApplication`, `MainActivity`, `PlaybackActivity`, `PlaybackService`, `CaptureFileProvider` | aapt2 が自動でキープ。対応不要 |
| Media3 拡張のリフレクション読み込み | `DefaultRenderersFactory` 等 | Media3 同梱ルールで対応済みのはず（要検証: 再生・HLS・切り抜き書き出し・Cast を一通り） |
| `org.json`（`AppUpdate`） | Android フレームワーク側 | 影響なし |
| クラッシュ解析 | 難読化されたスタックトレース | 版ごとに `mapping.txt` を保管（リポジトリ外でも可） |

**R8 導入時の必須確認シナリオ**: 起動→接続設定保存→ログイン→チャンネル一覧→ライブ再生（字幕 ON・実況 ON・コメント投稿）→番組表（プレビュー・EPG キャッシュ再読込）→録画再生（シーク・字幕・切り抜き書き出し/共有/保存・キャプチャ）→Cast→PiP→ミニプレーヤー→通知からの操作→録画予約追加/削除→アプリ内アップデート確認。

---

## 3. デッドコード・未使用リソース候補

| 候補 | 根拠 | 削除時の影響 |
|---|---|---|
| `ApiClient.fetchVersion()` ＋ `ServerVersionResponse`（`ApiClient.kt:66-67`, `Models.kt:152-155`） | 呼び出し元 0（main・test とも grep で宣言のみ） | なし |
| `ApiClient.fetchThumbnail()`（`ApiClient.kt:120-121`） | 呼び出し元 0（サムネは `thumbnailUrl()` ＋ Coil で取得） | なし |
| `RecordedVideoInfo.cm_sections` ＋ `CMSection`、`thumbnail_info` ＋ `ThumbnailInfo` / `ThumbnailTileInfo`（`Models.kt:5-28,36,39`） | フィールドの参照 0 | ⚠振る舞い（失敗時のみ）：`ThumbnailTileInfo` は必須フィールドを持つため、サーバーが不完全な `tile` を返すと**現状は録画一覧の取得ごと失敗**する。削除するとその失敗が起きなくなる（良い方向だが「変化」なので明記） |
| 参照されないモデルフィールド: `file_size`, `is_partially_recorded`, `previous_episode_id`, `is_tuner_viewable`, `niconico_user_name`, `niconico_user_premium` | grep で `Models.kt` の宣言のみ | `ignoreUnknownKeys = true` なので削除しても動作不変。効果はごく小さいので**優先度低**（サーバー API の写しとして残す判断も可） |
| `CatalogPage.leaveRecordings()`（`CatalogPage.kt:188-190`） | 中身が `reset()` の呼び出しだけ | 呼び出し側（`MainActivity.showTab`）を `reset()` に置換。動作不変 |
| `CatalogPage` の 2 つの `init` ブロック（`:213`, `:237`） | 同じクラスに分散 | 1 つに統合。実行順は宣言順なので統合時に順序を保つ |
| レガシー mipmap PNG 5枚 | §2 L6 | §2 L6 |
| 未使用 import 等 | 目視では未確定 | Android Lint（`./gradlew lint`）の `UnusedResources` / `UnusedImport` で機械的に洗い出す（要確認） |

※ 自作スクリプトによる全識別子の参照数集計は本環境の実行許可が得られず未実施。上表は個別 grep で確認できたものだけ。網羅は Phase B で Lint に任せる。

---

## 4. 重複ロジック候補（統合しても振る舞いを変えない形で）

| 重複 | 場所 | 統合案 |
|---|---|---|
| `Json { ignoreUnknownKeys; encodeDefaults; explicitNulls=false; coerceInputValues }` が完全同一 | `ApiClient.kt:59-64`, `EpgCache.kt:46-51` | `internal val viewerJson` を 1 か所に |
| 接続の同一性チェック `Triple(baseURL, cfAccessHeaders, accessToken)` と「接続先またはログイン状態が変更されました…」文言 | `Phase3Screens.kt:497,565,567`, `RecordingPresetDialog.kt:24,48,50`（`ClientSync.SyncIdentity` も類似） | `SettingsStore.connectionIdentity()` と共通の通知関数 |
| 「放送中か」判定 `now >= start && now < end` | `TimetablePage.kt:690`（EpgProgram）, `PlaybackActivity.kt:1733`（LiveProgram）, `Phase3Screens.kt:46,122`（インライン） | `isOnAir(start: String, end: String, now: Instant)` を `Phase3Models.kt` の時刻ユーティリティ群へ |
| 放送種別ラベル（地デジ/BS/…/ピン留め）と PINNED 定数 | `CatalogPage.kt:505-509`（`"PINNED"`）, `TimetablePage.kt:646-650, 741`（`"Pinned"`） | ラベル表は 1 つに。定数値は**別物のまま**でよい（CatalogPage の値は `onSaveInstanceState` の `channelTab` に保存されるので、変えるなら互換に注意） |
| 局番号表記 `"Ch: "` と `"Ch "` | `ChannelCard.kt:109`, `LiveProgramPanel.kt:69`, `TimetableLogo.kt:11` | `channelNumberLabel()` に寄せる（⚠表示文字列が変わる＝DESIGN-SMART D2 と同時に実施） |
| 時刻範囲の整形 3 系統（`programTime`, `Phase3Screens.times`, `MainActivity.recordingMetadata`, ほか `TimetablePage.programCell`/`TimetablePreview`） | 各ファイル | 書式関数を 1 ファイルに集約。文字列結果を変えない場合は純粋な移動、変える場合は D2 として扱う |
| MediaStore への保存（IS_PENDING → 書き込み → 公開、API 28 以下の旧方式） | `PlaybackCapture.kt:49-89`, `PlaybackClip.kt:243-281` | `publishToMediaStore(collection, relativePath, mime, name) { stream -> }` に共通化 |
| `selectableItemBackground` の取得 | `CatalogPage.kt:629`, `SettingsPage.kt:329` | `View.useSelectableBackground()` 拡張関数 |
| `dp()` の二重定義（**丸めが違う**） | `MainActivity.kt:265`（+0.5 で四捨五入）, `ClipPanel.kt:134`（切り捨て） | 共通版に統一。⚠振る舞い（見た目 1px 未満）：ClipPanel の余白が端末密度によって 1px 増える場合がある |
| TextView 生成ヘルパ（サイズ・行数・省略） | `ChannelCard.label()`, `LiveProgramPanel.line()`, `TimetablePreview.info()`, `TimetablePage.programText()/cell()` | DESIGN-SMART D1 の TextAppearance と合わせて共通化 |
| 録画プリセット選択 UI が 2 種類 | `RecordingPresetDialog.showRecordingPresetDialog()`（ラジオ選択・前回値を記憶）と `Phase3Screens.choosePreset()`（シリーズ予約用・ボタン列・記憶しない） | ⚠振る舞い：統合すると UI と「前回値の記憶」が変わる。**整理対象として記録のみ、実施はユーザー判断** |

---

## 5. コード整理（命名・分割）— すべて振る舞い不変の移動・改名

| 対象 | 問題 | 案 | 注意 |
|---|---|---|---|
| `PlaybackActivity.kt`（2,118 行） | 1 クラスに UI 構築・リモコン・PiP・Cast・実況・切り抜き・録画予約・履歴が同居 | 責務ごとに分割: `PlaybackControlsLayout`（`createViews`/`applyLiveLayout`/`applyOrientation`/`button`/`controlLayout`、約 `:630-1087`）、`PlaybackPip`（`:529-607`）、`PlaybackRemoteKeys`（`dispatchKeyEvent`/`remoteSeek`/`changeChannel`、`:735-848`）、`PlaybackLiveReservation`（`:1733-1810`）、`PlaybackJikkyo`（`:1840-1912`） | `lateinit` の共有状態が多い。1 回に 1 責務ずつ移し、各回で §2-1 のシナリオを通す |
| `Phase3Screens.kt` / `Phase3Models.kt` | 開発フェーズ名がクラス名に残っている | `ServerFeatureDialogs`（または `RecordingFeatures`）/ `EpgModels` | `@Serializable` はクラス名を JSON に出さない（多態シリアライズ無し・要確認）ので改名で EPG キャッシュ互換は壊れない |
| `MainActivity.kt` 末尾のトップレベル関数（`Context.dp`, `NOT_CONFIGURED`, `loadFailure`） | 画面クラスのファイルに共通ユーティリティ | `UiCommon.kt` へ移動 |
| `TimetablePreview.kt` 末尾の `compactAction` / `compactActionScroll` | `TimetablePage` からも使う共通部品がプレビューのファイルにある | `UiCommon.kt` へ移動 |
| `RemoteNavigation.kt` | フォーカスリング描画・キー割当・番組表の区間探索（`closestProgram`）が同居 | `RemoteFocus.kt`（描画）と `RemoteKeys.kt`（キー・区間ロジック、テスト済み）に分割。`RemoteNavigationTest` の参照先を合わせる |
| `CatalogPage.kt` | `paginated` フラグ 1 つでチャンネル一覧と録画一覧の 2 役（`fetch` と `fetchRecordings` の二重コンストラクタ引数） | 共通基底＋`ChannelCatalogPage` / `RecordingCatalogPage` に分割 | 状態遷移が複雑（`loading`/`fetchingAll`/`recordingCache`）。分割は最後でよい |
| 完全修飾名の混在 | `com.google.android.material.R.attr.*` と `MaterialR` エイリアスが混在 | `import com.google.android.material.R as MaterialR` に統一 | なし |

---

## 6. 推奨実施順序（全体）

1. **鍵のバックアップと指紋記録**（§0）、現行 APK の実測（§1-3）。
2. 振る舞い不変の小整理: §3 の確実なデッドコード、§4 の Json/Triple/isOnAir/selectableBackground、§5 のファイル移動・改名。テスト（`./gradlew test`、既存 9 本）で確認。
3. 軽量化（低リスク）: L1 → L2 → L6/L7/L8。各 1 ビルドで差分を記録。
4. 実機 ABI 確認後に L3。
5. L4（R8）を debug ビルドタイプで。§2-1 のキープ追加とシナリオ全通し。
6. `PlaybackActivity` 分割（責務ごとに段階的に）。
7. 必要なら L5。

## 7. 要確認リスト（推測で断定していない事項）

- [ ] 配布 APK の実内訳（DEX / .so / arsc）— §1-3
- [ ] constraintlayout・media3-effect・media3-muxer が推移依存か
- [ ] debug バリアントの CMake が Debug 構成か
- [ ] 利用中の全端末の `ro.product.cpu.abilist`（32bit 専用端末の有無）
- [ ] media3-cast 同梱 R8 ルールが `DefaultCastOptionsProvider` を保持するか
- [ ] kotlinx.serialization の private クラス（`EpgCacheFile`, `ChannelsCacheFile`）が R8 後もデコードできるか
- [ ] 多態シリアライズ（sealed + `@Serializable`）が無いこと（改名の安全性）
- [ ] 配布 APK の署名証明書指紋と、ビルド環境の `debug.keystore` の一致
