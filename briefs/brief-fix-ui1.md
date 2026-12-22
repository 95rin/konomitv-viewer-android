# 改善: ロゴ表示 / 一覧への番組情報 / プレーヤー全画面化

プロジェクト: ~/konomitv-viewer-android (KonomiTV Viewer for Android)
前提: 認証修正 (FIX-AUTH-RESULT.md) 済みの現行コードが対象。本番実機でライブ再生まで動作確認済み。

## 1. チャンネルロゴが出ない
- 症状: テレビタブの各行でロゴがプレースホルダのまま。
- 原因 (特定済み): MainActivity.kt:43 が `api.channelLogoUrl(...)` の素の URL を CatalogRow に渡し、
  画像ローダが Authorization 無しで取得して 401 になっている。
  認証付きの `ApiClient.fetchChannelLogo()` (バイト取得) は存在するが一覧では未使用。
- 修正: 一覧のロゴを認証付きで取得・表示する。fetchChannelLogo のバイト経路を使うか、
  画像ローダへ同一オリジン向けヘッダ (Authorization + CF Access) を渡す形にする。
  録画サムネイル等、他の画像表示箇所も同じ問題があれば同様に直す。

## 2. テレビタブの一覧に番組情報がない
- データは既にある: LiveChannel.program_present / program_following (title, start_time, end_time)。
- 修正: 各チャンネル行に「現在放送中の番組名と開始–終了時刻」を表示する。
  可能なら次の番組も小さく添える。行レイアウトは既存の雰囲気を保ちつつ見やすく。

## 3. プレーヤーが全画面にならない
- 症状: 横向きでも映像が画面中央に小さく表示され、周囲にボタン類が残る。
- 対象: PlaybackActivity (PlayerView, useController=false で自前 UI)。
- 修正:
  - 横向きでは映像を画面いっぱいに表示し、システムバー (ステータス/ナビ) を隠す没入モードにする。
  - 操作 UI (戻る/画質/字幕/実況/一時停止) はオーバーレイ表示にし、数秒で自動的に消える。タップで再表示。
  - 縦向きでも全画面化できるトグルボタンをオーバーレイに置く (押すと横向き全画面へ)。
  - 映像のアスペクト比は維持 (引き伸ばさない)。字幕・実況オーバーレイは全画面でも追従すること。

## 4. バージョン識別
- versionCode を 2、versionName を "1.1" に上げる。
- マイページのどこかにバージョン表記 (例: バージョン 1.1) を出す。

## 完了条件
- `./gradlew assembleDebug` 成功
- 変更差分の要約と APK のパス・サイズを FIX-UI1-RESULT.md に書く
- 既存の動作 (ログイン/一覧/再生/字幕/実況) を壊さない
