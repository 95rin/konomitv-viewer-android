# 緊急修正: 本番サーバーで全 API が 401 になる認証ヘッダ欠落

プロジェクト: ~/konomitv-viewer-android (KonomiTV Viewer for Android, jp.qko.konomitvviewer)

## 症状 (本番実機で確認済み)
- ログイン (POST users/token) と設定同期は成功する
- しかしテレビタブのチャンネル一覧が HTTP 401 で読めない

## 原因 (特定済み)
本番サーバーは /api/version を含め全 API に Bearer 認証を要求する。モックは認証を強制していなかったためフェーズ検証を素通りした。

1. `ApiClient.kt` の `request()` はデフォルト `authorized = false` で、多くの呼び出しが
   `authorized = true` を付けていない:
   fetchChannels (L68), fetchChannelLogo (L92), videos 一覧/詳細/サムネイル (L98, L102, L105),
   programs/search (L142), recording/presets (L122), recording/reservations 系 (L125, L128, L131, L135, L138),
   recording/conditions 系 (L145, L148, L152), settings/server (L119), videos/{id}/jikkyo (L74),
   videos/{id}/watched (L186), version (L51), keepRecordingAlive (L212)
2. `PlaybackCalls.kt` は同一オリジンリクエストに cfAccessHeaders しか付けず、
   Authorization を一切送らない。よって一覧が直っても再生 (live mpegts / HLS) が 401 になる。

## 修正方針
- `ApiClient.request()` の両オーバーロードでデフォルトを `authorized = true` に変更する。
  ビルダ側は既に `authorized && settings.isLoggedIn` でガードしているので、未ログイン時は付けない現行挙動を維持できる。
- ログイン呼び出し (users/token, L57) のみ `authorized = false` を明示する。
- PlaybackCalls にアクセストークンも渡し、同一オリジンリクエストへ
  `Authorization: Bearer <token>` を付ける (トークンが空なら付けない)。
  実装は ApiClient.playbackCalls() 側でヘッダマップに合成する形でも、
  PlaybackCalls の引数を増やす形でもよい。既存の設計に馴染む方を選ぶこと。
- 上記以外の挙動は変えない。

## 完了条件
- `./gradlew assembleDebug` が成功する
- 変更差分が上記の範囲に収まっている
- 成果物 APK のパスとサイズを報告する
- 結果を ~/workspace/konomitv-viewer-android/FIX-AUTH-RESULT.md (muse-1 上では ~/konomitv-viewer-android/FIX-AUTH-RESULT.md) に書く
