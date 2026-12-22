# KonomiTV Viewer for Android — 設計書

元: tatsuya0902/konomitv-viewer (iOS, MIT License, (c) tatsuya0902)。Android へ本格移植する。字幕・実況まで含める (2026-11-24 ユーザー決定)。

## iOS 版の規模 (実測)
- Swift 57 ファイル / 約31,700行。主要: PlayerViewController 3,740行、LivePlayer 2,980行、VideoList 2,574行、APIClient 960行、Models 995行、SettingsStore 979行。
- 画面構成: テレビ (ライブ一覧+再生) / 録画一覧+再生 / 番組表 / 予約 / マイページ (設定・同期・ゴミ箱・履歴)。

## API (サーバー共通、iOS 版 APIClient.swift が仕様)
- GET /api/version, GET /api/channels, GET /api/channels/{id}/logo, GET /api/channels/{id}/jikkyo
- GET /api/videos?order&page, GET /api/videos/{id}, thumbnail / thumbnail/tiled, protection, bookmarks, watched, jikkyo, delete-preview
- GET /api/videos/recording-results, /api/videos/storage-status, /api/recorder/trash (+restore)
- POST /api/recording/reservations, conditions, presets
- GET /api/programs/search, /api/settings/client, /api/settings/server
- POST /api/users/token (ログイン), GET /api/users/me, /api/niconico/auth
- 配信: ライブ = /api/streams/live/{ch}/{quality}/mpegts、録画 = /api/streams/video/{id}/{quality}/playlist (HLS) + keep-alive。psi-archived-data はデータ放送用。
- Cloudflare Access のサービストークンは全リクエストにヘッダ付与。

## 字幕の仕組み (iOS 版の実証済み方式を踏襲)
- HLS セグメント (TS) 内 PID 0x103 の PES が ID3 形式。PRIV フレーム宛先名 "aribb24.js" の後に ARIB 生データ (先頭 0x80=字幕 / 0x81=文字スーパー) と 90kHz の PTS が入る (TSID3Extractor.swift)。
- 描画は libaribcaption (C++) で画像化し映像にオーバーレイ (AribCaption.swift)。
- Android: Media3 の DataSource を tee してセグメント bytes を抽出器へ流し、libaribcaption を NDK ビルドして JNI で描画する。同設計で移植可能。

## 実況
- ライブ: LiveCommentSession がサーバーの実況口から取得 (ニコニコ実況の取り込み含む)。録画: /api/videos/{id}/jikkyo。
- 表示はオーバーレイ (右流れ / 上・下固定、色、大小、ミュート・検索・ハイライト)。

## Android 技術選定
- Kotlin + Gradle/AGP、minSdk 26 / targetSdk 35、applicationId = jp.qko.konomitvviewer
- 再生: Media3 (ExoPlayer)。ヘッダ付与が標準で可能なので iOS 版のアプリ内中継サーバー (StreamRelayServer) は不要。
- 通信: OkHttp + kotlinx.serialization。画像: Coil。
- 字幕: libaribcaption (NDK) は Phase 4。
- 対象端末: iPlay 80 mini Ultra (Android 16)、Nubia Z80 Ultra、Mi MIX 2 (Android 15)。Mi TV 4 (Android 6) は対象外 (HVTR 専属のため実害なし)。

## フェーズ
1. 土台: SDK 整備、プロジェクト、設定 (URL 正規化は iOS と同一仕様)、ログイン、API 層、チャンネル/録画一覧
2. 再生: ライブ (mpegts) と録画 (HLS)、画質選択、keep-alive、シーク
3. 番組表・予約・マイリスト・履歴・設定同期・ゴミ箱
4. ARIB 字幕/スーパー + 実況コメント (表示・投稿・ミュート等)

## ビルド上の注意 (muse-1)
- JDK 21。Gradle/AGP の標準ビルドを使う (手組み d8 の NPE 回避策は不要)。
- ソースは ~/konomitv-viewer-android、iOS 参照ソースは ~/konomitv-viewer-ios。
