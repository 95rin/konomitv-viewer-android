# KonomiTV Viewer v1.3 実装結果

## APK

- `./gradlew assembleDebug` 成功。`./gradlew testDebugUnitTest` の既存の字幕抽出テスト 2 件が通過。
- `versionCode = 4`、`versionName = "1.3"`。APK のアプリ名は `KonomiTV Viewer`、applicationId は `jp.qko.konomitvviewer`。
- APK は [app/build/outputs/apk/debug/app-debug.apk](app/build/outputs/apk/debug/app-debug.apk)。サイズは **14,446,019 バイト**（約 13.78 MiB）。APK の署名とアラインメントを検証済み。

## 変更内容

- ライブ視聴の縦画面では 16:9 の映像を画面上部に固定し、操作列の下にスクロールできる番組情報を配置した。情報はチャンネルロゴと番号・局名、放送中の番組名と字幕マーク、日時範囲と分数、番組説明、ジャンル、NEXT、実況の勢いと視聴数の順。字幕マークは番組タイトルに含まれる放送マークを使用し、ジャンル・実況の勢い・視聴数はデータがあるときに表示する。
- チャンネル情報は既存のチャンネル API から取得し、視聴画面が前面にある間は 30 秒間隔で更新する。映像と字幕・実況のオーバーレイを保持したまま、横画面では没入フルスクリーンと操作の自動非表示を使う。
- Adaptive Icon は背景を `#2F222D` とし、支給の透明前景をマスク内に収まるように中央配置・縮小した。角丸マスターから mdpi、hdpi、xhdpi、xxhdpi、xxxhdpi の PNG を生成し、マニフェストにランチャーアイコンを設定した。

## 録画開始

EDCB 対応サーバーのライブ視聴画面に「録画開始」を実装した。本家と同じく `POST /api/recording/reservations` で放送中の番組の録画予約を投入する。ボタンは対象番組の ID と放送時間が取れている場合に表示する。確認後に番組を再取得し、同じ番組が放送中の場合のみ、サーバーの既定プリセットを優先して予約を送信する。受付後は「録画予約済み」を表示し、番組表の予約キャッシュを更新する。表示が示すのはサーバーの予約受付まで。 [本家の番組パネル](https://github.com/tsukumijima/KonomiTV/blob/v0.14.1/client/src/components/Watch/Panel/Program.vue) · [録画予約 API の実装](https://github.com/tsukumijima/KonomiTV/blob/v0.14.1/server/app/routers/ReservationsRouter.py)

## 実機確認

Android 15 の Black Shark で、別 applicationId の検証用 APK とローカルのモックサーバーを使用した。チャンネル一覧からのライブ再生、字幕と実況の表示、番組情報をスクロールしても映像が固定されること、横向き全画面への切り替えと縦画面への復帰を確認した。録画開始の確認をキャンセルした場合はリクエストが送られず、確定時には正しい番組 ID と既定プリセットを含むリクエストが 1 回だけ送られ、「録画予約済み」が表示された。実サーバーでの録画開始と録画ファイル生成は未検証。

モックへのログイン、録画一覧からの HLS 再生と字幕・実況の表示、マイページの「アップデートを確認」から確認処理を起動できることも確認した。更新 APK のダウンロードとインストールは未検証。
