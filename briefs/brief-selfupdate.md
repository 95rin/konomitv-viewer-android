# 機能追加: アプリ内アップデート確認 (GitHub Releases 連携)

プロジェクト: ~/konomitv-viewer-android (KonomiTV Viewer for Android)
前提: v1.1 (versionCode 2) の現行コードが対象。今回で versionCode 3 / versionName "1.2" に上げる。

## 配布先 (確定)
- リポジトリ: https://github.com/95rin/konomitv-viewer-android (Public)
- 最新リリース取得: GET https://api.github.com/repos/95rin/konomitv-viewer-android/releases/latest
- タグは `v<versionName>` 形式 (例: v1.2)。アセット名は `konomitv-viewer-android.apk` 固定。

## 実装するもの
1. アップデート確認
   - アプリ起動時にバックグラウンドで最新リリースを確認する。失敗しても通常起動を妨げない。
   - マイページに「アップデートを確認」ボタンを置き、手動確認もできるようにする。
   - 判定: リリースの tag_name から数字部分を取り、今の versionName と数値比較 (1.2 > 1.1 のように要素ごとに比較)。
     自分より新しい場合のみ更新ありと扱う。
2. 更新フロー
   - 更新がある場合、ダイアログで「新しいバージョン vX.Y があります」＋リリースノート (body) を表示し、
     [更新する] [あとで] を出す。
   - [更新する] でアセット (konomitv-viewer-android.apk の browser_download_url) をアプリのキャッシュ領域に
     ダウンロードする。進捗が分かる表示にする。
   - ダウンロード完了後、FileProvider 経由でシステムのインストーラを開く (ACTION_VIEW + APK の MIME type、
     FLAG_GRANT_READ_URI_PERMISSION)。
   - AndroidManifest に REQUEST_INSTALL_PACKAGES を追加する。canRequestPackageInstalls() が false の場合は、
     インストール許可の設定画面へ誘導してから再試行できるようにする。
3. 注意点
   - 通信は OkHttp の既存クライアントでよい。GitHub API には User-Agent を付ける。
   - 署名は従来の debug キーのまま (上書き更新できることを維持)。
   - 既存機能 (ログイン/一覧/再生/字幕/実況) を壊さない。

## 完了条件
- `./gradlew assembleDebug` 成功
- versionCode 3 / versionName "1.2"、マイページのバージョン表記も 1.2
- 変更差分の要約と APK のパス・サイズを SELFUPDATE-RESULT.md に書く
