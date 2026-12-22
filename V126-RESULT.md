# KonomiTV Viewer v1.26 実装結果

## 変更点

- `app/build.gradle.kts` の versionCode を 27、versionName を 1.26 に更新。minSdk は 26 のまま。
- `MainActivity.kt` と新規の `res/drawable/ic_nav_iptv.xml` で、既存4タブの末尾に「IPTV」を追加。
- `SettingsPage.kt` と `SettingsStore.kt` に M3U プレイリスト URL の入力欄と専用の保存ボタンを追加。`viewer_settings` の `iptv_url` に保存。初期値は空で、取得失敗時にも URL や例外の内容は表示・ログ出力しない。
- 新規の `IptvPlaylist.kt` で OkHttp を使い、#EXTINF の tvg-id、tvg-logo、group-title、最後のカンマ以降の局名と後続の配信 URL を読み取る。NSFW を含むグループは大文字・小文字を問わず除外。group-title 全体で分類し、`Kansai | EU 01` を先頭に移動、残りは初出順を維持する。
- 新規の `IptvPage.kt` で「 | 」より前の文字列をタブに表示し、読み込み時に先頭を選択。「更新」で再取得できる。未設定・取得失敗・表示対象なしは画面内に案内を表示。局名と Coil で読み込むロゴをカードに配置し、既存のフォーカス枠と標準の OK / Enter 操作に対応。

## 再生

`AndroidManifest.xml` に非公開の `IptvPlaybackActivity.kt` を新規登録。KonomiTV のセッション管理や keep-alive を経由せず、Media3 の ExoPlayer に配信 URL を渡す。HLS と MPEG-TS に対応し、拡張子なしの配信でコンテナを判別できない場合は HLS として一度再試行する。プレイリストと動画の User-Agent はともに `Mozilla/5.0`。画面停止時にプレーヤーを解放する。

## 単体テスト

`app/src/test/java/jp/qko/konomitvviewer/IptvPlaylistTest.kt` に3件追加。合成データでグループ順、同じ表示名のグループの分離、NSFW 除外、属性と局名の抽出、不正な配信先と欠損行の処理を検証。

## ビルドと実機

- JDK 21 で `./gradlew --offline testDebugUnitTest assembleDebug --max-workers=2` は BUILD SUCCESSFUL（2分14秒）。ログは `v126-build.log`。
- `app/build/test-results/testDebugUnitTest/TEST-*.xml` 集計で既存61件と追加3件の計64件すべて成功。失敗・エラー・スキップはいずれも0件。
- `app/build/outputs/apk/debug/app-debug.apk` の生成を確認。`aapt dump badging` と `output-metadata.json` の両方で versionCode 27 / versionName 1.26 を確認。
- 実機へのインストール、設定の保存・再読み込み、リモコン操作、実際の JPTV プレイリスト取得・ロゴ表示・HLS / MPEG-TS 再生は未検証。
