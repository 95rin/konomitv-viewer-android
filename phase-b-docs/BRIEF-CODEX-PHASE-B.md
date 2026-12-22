# BRIEF — KonomiTV Viewer Phase B（Codex 実装）

作成: 2026-12-16（Muse、Phase A 完了を受けて）。対象: muse-1 `~/konomitv-viewer-android`（v1.19 / versionCode 20、配布 APK 18,080,151 バイト）。
バックアップ済み: muse-1 `~/konomitv-viewer-android.bak-20261216`。
入力仕様: `DESIGN-SMART.md`（色トークン変更禁止リスト＋D1〜D12）、`CLEANUP-PLAN.md`（L1〜L9、デッドコード、推奨順序）。どちらもこのフォルダにある。実装前に両方読むこと。

## 絶対条件（ユーザーの指示）
- 色味は変えない。DESIGN-SMART §1 のトークン値・要素→トークンの対応・alpha・塗りの有無を一切変えない。新色を足さない。
- 振る舞いを変えない（⚠振る舞いと明記された項目は本ブリーフの範囲外）。
- 署名を変えない。debug ビルドのまま、同じ `debug.keystore` で署名する。release 化・別鍵・CI 移行は禁止。
- バージョンは v1.20 / versionCode 21 に上げる。

## 着手前の必須手順（CLEANUP-PLAN §0・§1-3）
1. 配布 APK の署名証明書 SHA-256 指紋を `apksigner verify --print-certs` で記録し、ビルド環境の `debug.keystore` と一致するか確認。一致しなければ止めて報告。鍵ファイルの中身・パスワードはチャットにもリポジトリにも書かない。
2. 現行 APK の実内訳を実測（`apkanalyzer apk file-size` / `files list`、dex packages）。推定値のまま進めない。
3. 以降「1 施策 = 1 ビルド」で APK サイズ前後を記録する。

## 実装範囲（安全策ステージ）
- 整理: CLEANUP-PLAN §3 の確実なデッドコード、§4 の Json / Triple / isOnAir / selectableBackground 共通化、§5 のファイル移動・改名（PlaybackActivity 分割と CatalogPage 分割は後段、今回は対象外）。`./gradlew test`（既存9本）を通すこと。
- 軽量化（低リスクのみ）: L1 ローケル絞り込み（ja/en）→ L2 ネイティブ最適化（-Os 等、字幕表示確認必須）→ L6 レガシー mipmap PNG 削除 → L7 packaging excludes → L8 未使用依存宣言の削除（推移依存を確認してから）。
- デザイン: DESIGN-SMART §4 の順序で D1 トークン導入 → D2 表記統一 → D3 アイコン置換 → D10 設定 → D11 ダイアログ → D4 フォーカスリング → D9/D12 → D5 ChannelCard → D6 録画一覧 → D8 再生画面 → D7 番組表（最後）。各段階でビルド確認。§6 の検証チェックリストを通すこと。

## 範囲外（ユーザー判断待ち。勝手にやらない）
- L3 armeabi-v7a 削除（1.5〜3MB）: 全利用端末の `ro.product.cpu.abilist` 確認が済むまで実施禁止。32bit 専用端末では更新不能になる。
- L4 R8 有効化（推定 4〜7MB、18MB→7〜10MB の本丸）: §2-1 のキープ追加（JNI 3クラス、kotlinx.serialization、Cast OptionsProvider）と実機シナリオ全通し（起動→接続→ログイン→ライブ再生・字幕・実況→番組表→録画再生・切り抜き→Cast→PiP→通知→予約→アプリ内アップデート）が前提。ユーザーが「R8まで」と言った場合のみ、mapping.txt を版ごとに保管して実施。
- L5 release ビルドタイプ化、L9 ABI 分割（非推奨）。

## 完了条件
- v1.20 APK がビルドでき、署名指紋が配布 APK と一致すること。
- APK サイズの前後比較（施策別内訳つき）を報告すること。推定ではなく実測値で。
- テスト通過と DESIGN-SMART §6 チェックリストの結果を報告すること。
- その後 Claude Code が差分レビュー、Muse が最終確認してユーザーへ報告する。
