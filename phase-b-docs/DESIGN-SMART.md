# DESIGN-SMART.md — KonomiTV Viewer Android デザイン洗練 実装仕様

対象: `src/`（v1.19 / versionCode 20）。作成: 2026-12-16（Phase A・読み取り専用分析）。
ユーザー要求: 「色味はそのままで、デザインをもっとスマートに」。

---

## 0. 前提の訂正（実装担当は必ず読むこと）

| ブリーフの記述 | 実際のソース | 根拠 |
|---|---|---|
| Jetpack Compose | **Compose は不使用**。全画面が Kotlin コードで View を組み立てる方式（XML レイアウトも無し） | `build.gradle.kts` に compose 依存なし。`grep -r "compose\|@Composable"` 0件 |
| 「コンポーザブル名」 | 本書では **クラス名 / 関数名** で対象を示す | 同上 |
| PlaybackOverlay = 再生画面 | `PlaybackOverlay.kt` は**実況コメントと字幕を描く Canvas** のみ。再生操作 UI は `PlaybackActivity.createViews()`（`PlaybackActivity.kt:850-1059`） | 実コード |
| Kotlin 52 ファイル | main 43 + test 9 = 52（一致） | `find` |

テーマは `Theme.Material3.Light.NoActionBar`（`res/values/styles.xml`）。ダークテーマ・Dynamic Color は**どちらも無い**。

---

## 1. 変更禁止の色トークン一覧

**ルール（全提案に適用）**
1. 下表の値を変えない。新しい色を足さない。
2. **どの要素がどのトークンを参照しているかも変えない**（例: 設定のセクション見出し＝`colorPrimary` を `colorOnSurfaceVariant` に付け替えるのも「色の変更」とみなす）。
3. 塗りの有無が変わる変更（Tonal ボタン→Text ボタンなど）は本書では**提案しない**。不透明度（alpha）も色の一部として固定する。
4. 新しく作るアイコン（D4）は、既存と同じ tint 経路（テーマ既定 / 既存の `setTint(primary)`）で描くこと。

### 1-1. テーマ・XML リソース

| トークン | 値 | 定義場所 |
|---|---|---|
| テーマ親 | `Theme.Material3.Light.NoActionBar`（ライト固定。色属性の上書きなし＝Material Components 1.12.0 の M3 baseline 既定値） | `styles.xml` `Theme.KonomiTVViewer` |
| `launcher_background` | `#2F222D` | `values/colors.xml`（アダプティブアイコン背景） |
| Cast ボタン tint `mediaRouteButtonTint` | `#8A63CD` | `styles.xml` `ThemeOverlay.Viewer.CastButton` |
| Outlined/Text ボタン文字色 | `@color/m3_text_button_foreground_color_selector` | `styles.xml` `Widget.Viewer.Button.Outlined` |
| Outlined 枠線色 | `@color/m3_button_outline_color_selector` | 同上 |
| Outlined/Text リップル | `@color/m3_text_button_ripple_color_selector` | 同上 |
| Tonal ボタン | `ThemeOverlay.Material3.Button.TonalButton` ＋ `@color/m3_tonal_button_ripple_color_selector` | `Widget.Viewer.Button.Tonal` |
| Outlined 背景 | `@android:color/transparent` | `Widget.Viewer.Button.Outlined` |
| ピンアイコン fill | `#000000`（MaterialButton の iconTint で上書き表示） | `drawable/ic_pin_filled.xml`, `ic_pin_outline.xml` |
| 再生系アイコン fill | `@android:color/white` | `drawable/ic_playback_{play,pause,close,pip}.xml` |

※ M3 baseline の実 hex 値はライブラリ側定義。必要なら Phase B で APK の resources.arsc から実値を採取（**要確認**。本書では推測値を記載しない）。

### 1-2. テーマ属性の参照（要素 → 属性の対応ごと固定）

| 属性 | 使用箇所 |
|---|---|
| `colorPrimary` | ChannelCard 進捗バー・統計アイコン tint（`ChannelCard.kt:25,52,183`）／設定セクション見出し文字（`SettingsPage.kt:293`） |
| `colorPrimaryContainer` / `colorOnPrimaryContainer` | 番組名の放送マーク［字］等のバッジ背景/文字（`ChannelCard.kt:26-27`）／番組表の選択中チャンネル見出し背景（`TimetablePage.kt:671`） |
| `colorOutlineVariant` | ChannelCard 枠線（`ChannelCard.kt:81`）／設定行の区切り線（`SettingsPage.kt:339`） |
| `colorOutline`（fallback `0xFF79747E`） | 番組表の罫線（`TimetablePage.kt:285`） |
| `colorSurfaceVariant`（fallback `0xFFEEEEEE`） | 番組表セル地色（`TimetablePage.kt:548`）／録画タイルのサムネ背景（`CatalogPage.kt:654`） |
| `colorSecondaryContainer` | 番組表の予約済みセル（`TimetablePage.kt:552`） |
| `colorOnSurface` | 設定行ラベル（`SettingsPage.kt:322`）／縦画面ライブの字幕・実況スイッチ文字（`PlaybackActivity.kt:694`） |
| `colorOnSurfaceVariant` | 設定の値表示・「›」（`SettingsPage.kt:303`） |
| `colorSurfaceContainerLow` | 縦画面ライブの操作パネル背景（`PlaybackActivity.kt:1028`） |
| `colorSurface`（fallback BLACK） | 縦画面ライブ下部（`PlaybackActivity.kt:1034`） |
| `selectableItemBackground` | 録画リスト行（`CatalogPage.kt:629`）／設定のリンク行（`SettingsPage.kt:329`） |
| システムバー | Main: `SystemBarStyle.light(TRANSPARENT, TRANSPARENT)`（`MainActivity.kt:40`）／Playback: `SystemBarStyle.dark(TRANSPARENT)`（`PlaybackActivity.kt:268`）、縦ライブ時 `isAppearanceLightStatusBars=false`（`:645`） |

### 1-3. コード内ハードコード色

| 値 | 用途 | 場所 |
|---|---|---|
| `0xFF8349E1`（3dp 線）/ `0x256F35C5`（塗り） | リモコンのフォーカスリング | `RemoteNavigation.kt:28-29` |
| `0xDD45237B` | 選局バナー背景 | `PlaybackActivity.kt:1018` |
| `0xA6000000` | 再生画面の上下スクリム・エラー表示枠 | `PlaybackActivity.kt:665,878,882,968` |
| `0x8C000000` | ミニプレーヤーの丸ボタン背景 | `MiniPlayer.kt:140` |
| `Color.BLACK` | 再生 root/stage/シャッター、ミニプレーヤー背景、番組表プレビュー message 背景 | `PlaybackActivity.kt:853,862`, `MiniPlayer.kt:32,53`, `TimetablePreview.kt:47` |
| `Color.WHITE` | 再生画面上の全文字・スイッチ文字、ミニプレーヤー文字/アイコン、ClipPanel 文字、プレビュー message | 各所 |
| `0xFFFFB74D` | 切り抜き範囲の警告文字 | `ClipPanel.kt:137` |
| `0xCCEF3434`（2dp） | 番組表の現在時刻線 | `TimetablePage.kt:358` |
| `0x33777777`（1dp） | 番組表の毎時線 | `TimetablePage.kt:370` |
| ジャンル色 11色 | 白`FFFFFF` ピンク`F50094` 赤`E1512D` オレンジ`FF9800` 黄`FFEB3B` 黄緑`8BC34A` 青緑`009688` 水色`03A9F4` 青`4E7AC1` 黄土`C59A2F` 茶`A3421F` | `Phase3Models.kt:205-215` |
| ジャンル色のブレンド率 `0.24f` / 通販番組 alpha `0.65f` | 番組表セル | `TimetablePage.kt:554,559` |
| 実況コメント色表 | white/red`FF0000`/pink`FF8080`/orange`FFC000`/yellow`FFFF00`/green`00FF00`/cyan`00FFFF`/blue`0000FF`/purple`C000FF`/black、既定`#FFFFFF`、縁取り BLACK、検索一致 `Color.YELLOW` | `LiveJikkyoSession.kt:202-204`, `PlaybackOverlay.kt:95-100`, `JikkyoModels.kt:10` |
| 字幕ビットマップ描画 paint WHITE | 字幕 | `PlaybackOverlay.kt:57` |

---

## 2. 現状の棚卸し（提案の根拠）

**余白（dp）**: 1, 2, 3, 4, 5, 6, 8, 10, 12, 14, 16, 18, 20, 24, 30 が混在。同種の要素でも値が揃っていない。
- ダイアログ本文の左右: `Phase3Screens.column()` 18 / `RecordingPresetDialog` 24 / 拡張オプション（`SettingsPage.kt:161`）20。
- ChannelCard の縦間隔 `addLine` = 8,3,6,10,2,12。compact 時は `top / 3` の**整数除算**で 2,1,2,3,**0**,4 になり、不規則（`ChannelCard.kt:200`）。
- 再生画面のボタン間隔: `marginStart/End = 3dp`（ボタン同士は 6dp、`PlaybackActivity.kt:1061`）。

**文字サイズ（sp）**: 8〜14(自動), 10, 12, 13, 14, 15, 16, 18, 22 の 9 段階以上。太字は `Typeface.BOLD` を個別に指定。

**形状**: 角丸 8dp（ボタン・ダイアログ・ミニプレーヤー）、12dp（ChannelCard）、0（録画サムネ・タイル・選局バナー・エラー枠・番組表セル）。

**アイコン**: 下部タブ・ChannelCard 統計・画像 placeholder が `android.R.drawable.*`（旧 Holo 系。端末メーカーで絵柄が変わる）。`MainActivity.kt:100-103`, `ChannelCard.kt:43-44`, `CatalogImages.kt:29-30`, `TimetableLogo.kt:16`。

**表記揺れ**: 局番号 `"Ch: 011"`（`ChannelCard.kt:109`, `LiveProgramPanel.kt:69`） vs `"Ch 011"`（`TimetableLogo.kt:11`）。時間範囲の波ダッシュ `〜`(U+301C: `TimetablePage.kt:520`, `LiveProgramPanel.kt:133`, `TimetablePreview.kt:184`) vs `～`(U+FF5E: `MainActivity.kt:245`, `Phase3Screens.kt:232,471`)。区切り `" · "` / `"  ·  "` / `" / "` / 2〜4個の空白。

**フォーカスリング**（`RemoteNavigation.showRemoteFocus`）: 全 View 共通の 3dp 線を View の外形（bounds）に描く。
- MaterialButton は `insetTop/Bottom`（4dp、compactAction は 2dp）で見た目の枠が内側にあるため、**リングがボタンより上下に 4dp はみ出す**。
- Shapeable 以外（番組表セル、設定行、録画行）は一律 8dp 角丸。番組表セルは角の無い矩形なので形が合わず、3dp 線が 32dp 高のセルの文字に被る（セル上 padding は 1dp）。
- 適用されているのはメイン/再生ウィンドウと一部ダイアログのみ（`Phase3Screens.Screen`, 日付/種別, 録画プリセット）。**confirm / notice / 番組検索 / 並び順 / 表示設定の各選択 / 拡張オプション / アップデート / 再生画面の各ダイアログにはリングが出ない**（`grep showRemoteFocus` 6件 vs `MaterialAlertDialogBuilder(` 21件）。

---

## 3. 提案（色以外のみ）

各提案は「対象 / 変更前 → 変更後 / 効果 / リスク」。dp・sp の数値は実装時の初期値で、実機確認で ±2 の微調整は可。

### D1. デザイントークンの導入（土台・見た目の変化なし）

- **対象**: 新規 `UiTokens.kt`（Kotlin 定数）、`res/values/styles.xml` に TextAppearance 追加。
- **変更前**: 数値を各所に直書き。
- **変更後**:
  ```kotlin
  internal object Space { const val XS = 4; const val S = 8; const val M = 12; const val L = 16; const val XL = 24 }
  internal object Radius { const val CONTROL = 8; const val CONTAINER = 12; const val DENSE = 4 }
  ```
  TextAppearance は **`parent=""` で textSize / textStyle / lineSpacingExtra だけを持たせ、`android:textColor` を絶対に書かない**（M3 の TextAppearance を継承すると色や letterSpacing が混入する恐れがあるため）。
  | スタイル名 | サイズ | 太さ | 用途 |
  |---|---|---|---|
  | `TextAppearance.Viewer.Headline` | 22sp | bold | LiveProgramPanel の番組名 |
  | `TextAppearance.Viewer.Title` | 18sp | bold | ChannelCard の番組名(通常)、再生ツールバーのタイトル |
  | `TextAppearance.Viewer.Subtitle` | 16sp | normal | 局名、設定行ラベル、録画リストのタイトル |
  | `TextAppearance.Viewer.Body` | 14sp | normal | 説明文、NEXT、値表示 |
  | `TextAppearance.Viewer.Caption` | 12sp | normal | 時刻・統計・補足 |
  | `TextAppearance.Viewer.Dense.Title` / `Dense.Caption` | 13sp / 10sp | normal | 番組表セル専用（現状値を維持） |
- **効果**: 以降の D2〜D12 を「値の置換」だけで実施できる。後戻りも容易。
- **リスク**: 単体では無し。`setTextAppearance` は textColor 未指定なら色を変えないが、適用後に既存の `setTextColor` / `textSize` 直指定が残っていると上書き順で結果が変わるので、**適用時は直指定を同時に削除**する。

### D2. 表記の統一（情報の整列）

- **対象**: `ChannelCard.bind()`、`LiveProgramPanel.bind()`、`TimetableLogo.channelNumberLabel()`、`MainActivity.recordingMetadata()`、`Phase3Screens.times()` / `recording()`、`TimetablePage.programCell()`、`TimetablePreview.updateProgram()`、`LiveProgramPanel.programTime()`。
- **変更前 → 後**:
  - `"Ch: 011 NHK総合"` → `"Ch 011  NHK総合"`（番組表と同じ `channelNumberLabel()` を使う）。
  - 時間範囲の波ダッシュを `〜`(U+301C) に統一、前後スペースの有無も揃える（範囲＝`"21:00〜21:54"`、日付付き＝`"2026/12/16 (水) 21:00 〜 21:54"`）。
  - 区切りを `" · "`（半角スペース＋中黒）に統一。`LiveProgramPanel` の `"    "`（4空白）・`"  "` も置換。
- **効果**: 画面間で同じ情報が同じ見た目になり、整っている印象が最も安く得られる。
- **リスク**: 低。テスト `ChannelNamesTest` 等は文字列整形を見ていない（要確認: 他テストへの影響は `./gradlew test` で確認）。TalkBack 読み上げ文（`contentDescription`）は変えない。

### D3. 下部タブ・統計・placeholder アイコンをアプリ内ベクターに置換

- **対象**: `MainActivity.onCreate()` の `BottomNavigationView` メニュー（`:100-103`）、`ChannelCard.stat()`（`:43-44`）、`CatalogImages.loadCatalogImage()` の placeholder/error、`timetableLogo()`。
- **変更前**: `android.R.drawable.ic_menu_slideshow / ic_menu_agenda / ic_media_play / ic_menu_manage / ic_dialog_email / ic_menu_view / ic_menu_gallery`（OS・メーカー依存の旧アイコン。コメント数に「封筒」アイコン）。
- **変更後**: 24dp の Material Symbols 系パス（tv / calendar_view_day / video_library / person / chat_bubble / visibility / image）を `res/drawable/ic_nav_*.xml` 等として追加。fill は既存ピンアイコンと同じく `#000000` とし、**表示色は従来どおり tint で決まる**（BottomNavigationView のテーマ既定 itemIconTint、統計は既存 `drawable.setTint(primary)`）。
- **効果**: 視覚的に一番「古さ」が出ている部分。全端末で同じ絵柄になる。
- **リスク**: 低。BottomNavigationView の tint はテーマ既定のまま（`itemIconTintList` を触らない）。旧アイコンが元から tint 前提でない場合に見え方の濃さが変わる可能性 → 実機比較で確認。

### D4. フォーカスリングの一貫化（色・不透明度は不変）

- **対象**: `RemoteNavigation.kt` `Window.showRemoteFocus()`、全ダイアログ生成箇所。
- **変更前 → 後**:
  1. **見た目の枠に合わせる**: `focused is MaterialButton` なら `InsetDrawable(ring, 0, insetTop, 0, insetBottom)` で包み、ボタンの可視形状に重ねる。
  2. **形状を種類別に**: Shapeable → 現行どおり shapeAppearance の角丸。番組表セル・設定行・録画行など矩形 View → `Radius.DENSE`(4dp)。判定は View の tag（例 `R.id.focus_shape_dense`）または小さなマーカーインターフェース。
  3. **線幅を密度別に**: 通常 3dp を維持、高さ 40dp 未満の View（番組表セル等）は 2dp。
  4. **全ダイアログに適用**: `MaterialAlertDialogBuilder(...).show()` を直接呼んでいる 15 箇所を、`showRemoteFocus()` まで行うヘルパー `AlertDialog.Builder.showWithRemoteFocus()` に置換（`Phase3Screens.confirm/notice/search/collection/syncedSettings/timetableSettings/genreSettings/runOperation`, `SettingsPage.extensionDialog`, `AppUpdate` 3箇所, `PlaybackActivity.showQualityOptions/showPostDialog/showCommentOptions/showCommentMatches`）。`PopupMenu`（録画の並べ替え、画質）は別ウィンドウで対象外 → 要確認（リモコンで選択項目が分かるかを実機で見る）。
- **効果**: リモコン操作時「今どこにいるか」が全画面で同じ表現になる。番組表で文字が隠れなくなる。
- **リスク**: 中。`foreground` を上書きする仕組みなので、`MaterialCardView`（自前の foreground を持つ）で LayerDrawable の順序が崩れないか確認。ダイアログのウィンドウにリスナーを付けるため、`dismiss` 後にリークしないこと（現行実装と同じく decorView 寿命に従うので問題ない見込み・要確認）。

### D5. ChannelCard の整理（テレビタブ）

- **対象**: `ChannelCard.kt`（`init`, `label()`, `stat()`, `addLine()`）。
- **変更前 → 後**:
  | 項目 | 前 | 後 |
  |---|---|---|
  | カード内 padding | 通常 14/8/14/14、compact 8/3/8/6 | 通常 16/12/16/16、compact 12/8/12/12 |
  | 外側 margin | 通常 12/6、compact 4/3 | 通常 12/6 のまま、compact 6/6（グリッド間隔を縦横同値に） |
  | 縦間隔 `addLine` | 8,3,6,10,2,12（compact は /3） | title 8 / time 4 / description 8 / next 12 / nextTime 4 / progress 12。compact は 4,2,4,8,2,8 を**明示指定**（整数除算をやめる） |
  | 太字 | 局名と番組名の両方が bold | 番組名のみ bold、局名は Subtitle(normal)。**medium ウェイトは使わない**（Android 標準の日本語フォントは Regular/Bold 中心で、medium 指定は和文が Regular 表示になり階層が消えるため） |
  | 統計行 | 13sp、アイコン 16dp | Caption 12sp、アイコン 14dp、アイコン-文字間 4dp、項目間 12dp（現状維持） |
  | NEXT | `"NEXT: 番組名"` を同じ本文スタイル | `"NEXT"` を Caption の小見出しにして改行、番組名を Body（D2 と同時に） |
  | 進捗バー | 既定の太さ | `trackThickness = 3dp`, `trackCornerRadius = 2dp`（色指定は触らない） |
  | ピンボタン | 48dp（compact 44）で局名行が高い | アイコン 20dp・タップ領域 48dp は維持し、`insetTop/Bottom` を 0 にして行高を局名ロゴ(36dp)に揃える |
- **効果**: 情報の優先順位（番組名 > 時刻 > 説明 > 次番組）が一目で分かり、カードの縦の揺れが無くなる。
- **リスク**: 中。カード高さが変わるとグリッドの段落ちやスクロール位置復元（`CatalogPage.updateColumns`）に影響しうる。compact の `minLines`（title 2 / description 2）を維持して高さ揃えを崩さないこと。ピンは `isFocusable = false`（リモコンは長押し/MENU でピン）なので D-pad 動線は不変。

### D6. 録画一覧（リスト／タイル）

- **対象**: `CatalogPage.kt` の `CatalogAdapter.Holder`, `TileThumbnail`, `recordingControls()`。
- **変更前 → 後**:
  - サムネイル（リスト 88×50dp、タイル 16:9）に角丸 `Radius.CONTROL`(8dp)：`outlineProvider` ＋ `clipToOutline = true`（背景色は現行の `colorSurfaceVariant` のまま）。
  - リスト行 padding 8/16（compact 8/8）→ 縦 12 / 横 16（compact 12/12）。サムネ-文字間 = 横 padding と同値 → 12 固定。
  - タイトル 16sp / サブ 14sp（compact 15/13）→ Subtitle / Body、compact は Body(14, 2行) / Caption(12, 2行)。サブタイトルとタイトルの間に 2dp。
  - 上部の操作列（並べ替え・表示切替・検索欄）：左右 padding 8 → 12、検索 `EditText` の `textSize 14f` を Body に。
- **効果**: サムネが角丸で揃い「カード的」な一貫性が出る。行間が広がり読みやすい。
- **リスク**: 低〜中。行高が増えると 1 画面の表示件数が減る（リストで約 1 割、推定）。`selectableItemBackground` は角丸外にはみ出すが従来と同じ。`loadNextIfNearEnd`（残り 4 行で次ページ）は件数ベースなので影響なし。

### D7. 番組表（TimetablePage / TimetablePreview）のノイズ削減

- **対象**: `TimetablePage.kt` `init`（操作ボタン列）, `render()`, `programCell()`, `channelHeader()`, `cell()`；`TimetablePreview.kt` `compactAction()`、レイアウト。
- **変更前 → 後**:
  1. **罫線の階層化**: 現状は列境界・番組境界・ヘッダ境界がすべて `colorOutline` の 1dp。→ 列境界とヘッダ下線は 1dp のまま、**番組間の境界（`boundaries` の横線）を 1px(ヘアライン)** にする。色・毎時線(`0x33777777`)・現在線は不変。
  2. **セル内余白**: `setPadding(5,1,4,1)` → `(6,2,6,2)`。テキスト幅 `textWidth` 計算は padding を参照しているので自動追従。
  3. **見出し**: `channelHeader` padding `4/5/4/3` → `6/6/6/4`、局名 13sp は維持。時刻列の `"時刻"` 見出しは Caption サイズに（文字は維持）。
  4. **操作ボタン列**（日付・地デジ・現在・番組検索・録画予約・更新）: 6 個とも同じ Outlined で並ぶのがノイズ源。→ 形状だけで 2 グループ化：「日付」「種別」はセレクタとして末尾に `▾` を付けた同スタイル、間に 12dp のスペーサを入れて「現在・番組検索・録画予約・更新」と分ける。ボタン間 4dp → 8dp、行の左右 padding 12dp を追加。
  5. **compactAction の高さ**: 42dp（inset 2 で可視 38dp）→ 高さ 48dp・inset 4dp（可視 40dp）。タッチ領域 48dp を満たす。
  6. **プレビュー欄**: 情報列の左 padding 10 → 12、各テキストの間に 2〜4dp。
- **効果**: 番組表の「線だらけ」感が減り、番組名が主役になる。操作列の役割が一目で分かる。
- **リスク**: **高（最後に実施）**。
  - `programCell()` は「高さに入る行数」を計測して時刻行・タイトル行を出し分けている。縦 padding を 1→2dp にすると、32dp 前後の短い番組でタイトルが 1 行減る可能性 → 縦は 2dp を上限とし、短番組で実機確認。
  - ヘアラインは高密度端末で見えにくくなる → 見えにくければ 1dp に戻す。
  - ボタン高さ +6dp ぶん番組表の表示領域が縮む。
  - リモコン: ボタン列の `DPAD_DOWN → focusCurrentProgram()`（`TimetablePage.kt:88-93`）はボタン子 View 全件に設定しているので、**スペーサ View を足す場合は `getChildAt` ループが MaterialButton だけを対象にするよう注意**（スペーサに key listener が付くだけで実害は無いが、フォーカス不可にしておく）。

### D8. 再生画面（PlaybackActivity のコントロール）

- **対象**: `PlaybackActivity.kt` `createViews()`, `controlLayout()`, `button()`, `playbackSwitch()`, `applyLiveLayout()`；`ClipPanel.kt`；`MiniPlayer.kt`。**`PlaybackOverlay`（コメント/字幕描画）は変更しない**（ニコニコ実況の表示仕様そのものなので）。
- **変更前 → 後**:
  | 項目 | 前 | 後 |
  |---|---|---|
  | ボタン間隔 | margin 3dp（間 6dp） | 4dp（間 8dp） |
  | ツールバー | タイトル 18sp/2行、padding なし | Title(18 bold→**Subtitle 16 bold**)/2行、ツールバー左右 padding 8dp |
  | 番組名サブ行 | padding 12/0/12/4 | 16/0/16/8（ツールバーの文字開始位置と揃える） |
  | 選局バナー | 角なし矩形、padding 16/8 | 同色の `GradientDrawable` に角丸 12dp、padding 16/10 |
  | エラー枠 `feedback` | 角なし、status padding 12/4 | 角丸 12dp、全体 padding 16/12、status-再試行の間 8dp |
  | 時間バー | 高さ 32dp、左右 16 | 維持。`timeLabel` を Caption 12sp、バーとの間 0→4dp |
  | 字幕/実況スイッチ | `SwitchCompat` padding 4/0/6/0 | padding 8/0/8/0（色系は SwitchCompat のまま。**MaterialSwitch への置換はしない**＝つまみ・トラックの色が変わるため） |
  | ClipPanel | 独自 `dp()`（四捨五入なし）、行 48dp | 共通 `Context.dp()` を使用（D1）、ラベル minWidth 112 は維持 |
  | MiniPlayer | 角丸 8、ボタン 36dp margin 4 | 角丸 12（`Radius.CONTAINER`）、ボタン 40dp margin 6（タップしやすさ） |
- **効果**: 文字ボタンが詰まって見える印象が和らぎ、オーバーレイ類（バナー・エラー）が同じ形状言語になる。
- **リスク**: 中。横画面ではボタンが 1 行に並びきらないと折り返し/はみ出しが起きる（`commentScroll` は HorizontalScrollView、`transportControls` と `captureRow` はそうではない）。最小幅 360dp 相当の横画面で要確認。`landscapeButtonPadding/MinWidth` は backButton の既定値をコピーする作りなので、ボタンスタイルを変えると全体が連動する点に注意。D-pad の MENU→`playPause.requestFocusFromTouch()` 動線は不変。

### D9. 番組詳細パネル（縦画面ライブ LiveProgramPanel）

- **対象**: `LiveProgramPanel.kt` `init`, `line()`。
- **変更前 → 後**: 本文 padding 16/12/16/20 → 16/16/16/24。行間 `title 10 / time 4 / description 10 / next 12 / stats 12` → `12 / 4 / 12 / 16 / 12`。局ロゴ 56×32 → ChannelCard と同じ 64×36。`"Ch: "` → D2。ジャンル Chip は既定スタイルのまま、ChipGroup の上 8dp。
- **効果**: ChannelCard と同じリズム・同じロゴサイズになり「同じアプリ」感が出る。
- **リスク**: 低（ScrollView 内のため高さ増は吸収される）。

### D10. 設定画面（SettingsPage）

- **対象**: `SettingsPage.kt` `form`, `section()`, `row()`, `link()`, `field()`, `status()`, `extensionDialog()`。
- **変更前 → 後**:
  1. **区切り線**: 全行の下に 1dp 線 → セクション内の行間のみ、左右 4dp インセット付き。セクション最終行の下の線は削除（見出しとの二重区切りをやめる）。線の色トークン（`colorOutlineVariant`）は不変。
  2. **セクション見出し**: padding 上 20 / 下 8 → 上 24 / 下 4。最初のセクションのみ上 8。
  3. **「›」**: 22sp の文字 → 20dp のベクター chevron（`ic_chevron_end.xml`、tint は現行と同じ `colorOnSurfaceVariant` を `imageTintList` で）。RTL 自動反転 `autoMirrored=true`。
  4. **大画面での行長**: `form` に最大幅 640dp（中央寄せ）。TV（1920px 幅）でラベルと値が画面両端に離れる問題を解消。
  5. **入力欄**: `field()` の topMargin 8 → 12、ボタン（保存・ログイン）の上 8dp。
  6. **ステータス文**（保存しました等）: padding 4/8 → 4/12、サイズ Body。色は変えない。
  7. 拡張オプションダイアログの padding 20/12 → 24/8（D11 と統一）。
- **効果**: 線のノイズが半分以下になり、セクション単位で読める。
- **リスク**: 低。`form` の `isFocusableInTouchMode` と `dismissKeyboard()` の `form.requestFocus()` は変えない。最大幅は ScrollView 子の幅を `onMeasure` で制限する方式なら D-pad の上下移動に影響しない。

### D11. ダイアログ系（Phase3Screens / RecordingPresetDialog）

- **対象**: `Phase3Screens.kt` `column()`, `Screen.line()`, `Screen.action()`；`RecordingPresetDialog.kt`。
- **変更前 → 後**:
  - 本文 padding 18/12 → 24/8（M3 ダイアログのタイトル左端 24dp と揃える）。RecordingPresetDialog（24/12/24/0）も 24/8/24/8 に。
  - `action()` は全幅 Outlined ボタンを縦に積む作り。複数行ラベル（予約一覧・検索結果の「番組名\n時刻 / 局」）が**中央揃え**で読みにくい → `gravity = START|CENTER_VERTICAL`、`textAlignment = VIEW_START`、上下 padding 12dp、ボタン間 8dp。1 行目（番組名）だけ太字にする `SpannableString`（色スパンは使わない）。ボタンの種類（Outlined）・色は不変。
  - `line()` の padding 6/8 → 4/8、本文を Body 14sp に。番組詳細の 1 行目（タイトル）は Title。
- **効果**: 「ボタンの壁」がリストとして読めるようになる。録画予約・検索結果の視認性が最も改善する箇所。
- **リスク**: 低〜中。ボタン内の左寄せは `iconGravity` 未使用なので問題なし。フォーカスリングは Shapeable なので角丸が合う（D4 のインセット対応後）。

### D12. メイン画面の外枠

- **対象**: `MainActivity.onCreate()`、`CatalogPage` のチャンネル種別 `TabLayout`。
- **変更前 → 後**: ミニプレーヤーの margin 12 は維持。`TabLayout` は既定のまま、左右 padding 8dp を追加してカードの外側 margin(12) と開始位置を揃える。`status` テキスト（読み込み中等）は padding 16/12 → 16/16、Body。
- **効果**: タブとカードの左端が揃う。
- **リスク**: 低。

---

## 4. 実装順序の推奨（効果大・リスク小 → 順）

| 順 | 提案 | 効果 | リスク | 理由 |
|---|---|---|---|---|
| 1 | D1 トークン導入 | 土台 | 無 | 以降を値置換だけで進められる |
| 2 | D2 表記統一 | 中 | 低 | 文字列のみ、レイアウト不変 |
| 3 | D3 アイコン置換 | 大 | 低 | 古さの最大要因、tint 経路不変 |
| 4 | D10 設定画面 | 中 | 低 | 独立画面・ScrollView |
| 5 | D11 ダイアログ | 大 | 低〜中 | 録画予約系の可読性が大きく改善 |
| 6 | D4 フォーカスリング | 大（リモコン） | 中 | 全画面に効く。D11 の後なら一度で確認できる |
| 7 | D9 LiveProgramPanel / D12 外枠 | 小〜中 | 低 | 小さく独立 |
| 8 | D5 ChannelCard | 大 | 中 | 主画面。グリッド挙動の確認が要る |
| 9 | D6 録画一覧 | 中 | 低〜中 | D5 と同じ確認手順で済む |
| 10 | D8 再生画面 | 中 | 中 | 横/縦/PiP/Cast/切り抜きの組み合わせ確認が必要 |
| 11 | D7 番組表 | 大 | 高 | 行数計算・D-pad 独自ナビを持つため最後 |

各段階で 1 コミット・1 バージョンに分け、問題時に戻せるようにする。

## 5. 実施しないもの（明示）

- 色・不透明度・トークン参照先の変更、ダーク/Dynamic Color 対応（色味が変わるため）。
- `SwitchMaterial`/`SwitchCompat` → `MaterialSwitch` 置換、Tonal→Text ボタン化（塗り・色が変わるため）。
- `PlaybackOverlay` の描画変更（実況表示仕様）。
- フォーカス時の拡大アニメ（RecyclerView/番組表でクリップ・重なりが起きる。必要なら別途検討）。

## 6. 検証チェックリスト（Phase B/C 向け）

- [ ] スマホ縦・横、タブレット/TV 幅（≥900dp）で各タブを撮影し、変更前後を並べて比較。
- [ ] リモコンのみで: テレビタブ全カード移動→再生→MENU で操作表示→戻る、番組表の上下左右移動・ボタン列への往復、設定の全行、全ダイアログでリングが出ること。
- [ ] 文字サイズ「最大」（fontScale 1.3 以上）で番組表ヘッダ・ChannelCard・再生ツールバーが崩れないこと（番組表ヘッダ高さは fontScale 連動の既存ロジックあり `TimetablePage.kt:282`）。
- [ ] スクリーンショットのピクセル比較で、背景・文字・線の色値が変わっていないこと（スポイトで §1 の値と照合）。
