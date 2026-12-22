# v1.14 実装・検証結果

## 開始時点

`git status --short --branch` はリポジトリの Git メタデータがなく終了コード 128。Gradle の開始時点はすでに `versionCode 15` / `versionName 1.14` で、Media3 Cast 1.5.1 と MediaRouter 1.7.0 が追加済みだった。既存の設定と作業ツリーから実装を継続した。

## Google Cast

- プレーヤーの Cast ボタンで標準の機器選択と切断を行う。キャスト中は端末の ExoPlayer とローカル再生用の通信を解放し、画面を CastPlayer のリモコンに切り替える。録画は再生・一時停止・シークに対応し、切断するとテレビ側で最後に取得した再生位置と再生状態を引き継ぐ。「停止」でテレビの再生とセッションを終了する。
- 録画は KonomiTV の HLS と録画用 keep-alive を利用する。キャスト用の録画セッションを新規に作り、選択画質の AVC 版を要求する。 [KonomiTV の録画ストリーム API](https://github.com/tsukumijima/KonomiTV/blob/master/server/app/routers/VideoStreamsRouter.py)
- ライブは機器選択後に、視聴中のチャンネルに対応する KTV-M3U の HLS URL（`/live/<ユーザー>/<パスワード>/<番号>.m3u8` 形式）を入力する。手元のポート 7001 ゲートウェイのバックアップでこの HLS マスターとバリアント・セグメントの配信経路を確認した。通常の KonomiTV ライブは連続 MPEG-TS なので、この機能では HLS 配信元を使う。チャンネルと入力 URL の対応は利用者が選ぶ。 [KonomiTV のライブ配信実装](https://github.com/tsukumijima/KonomiTV/blob/master/server/app/routers/LiveStreamsRouter.py) · [Google Cast の HLS 対応](https://developers.google.com/cast/docs/media)
- 受信機は URL を自分で取得する。ゲートウェイのバックアップでは HLS 応答に CORS ヘッダーがなく、直接取得できる条件を確認できなかった。そこでスマホを同一 LAN 上の HLS 中継にし、CORS を付けて再生リスト中の参照を一時パスに書き換える。テレビに渡す URL には配信元 URL、KonomiTV の認証ヘッダー、ゲートウェイの認証情報を含めない。ライブ入力はマスクし、アプリのログや永続ストレージへの書き込みを行わない。Tailscale や公開ドメインの配信元もスマホが取得できれば中継する。中継へのアクセスは接続先受信機のアドレスとセッション固有のパスで制限する。 [Google Cast の CORS 要件](https://developers.google.com/cast/docs/media#delivery_methods_and_adaptive_streaming_protocols)
- PiP・ミニプレーヤー・バックグラウンド再生と自動画質・キャプチャ・切り抜きは、既存の端末再生の経路を使う。テレビに送っている間は、端末の映像を前提とする操作を画面から外す。

## AirPlay 調査

v1.14 のテレビ送信は Google Cast のみ。Apple が公開する送信向け AirPlay API は AVKit／AVFoundation を使う Apple プラットフォーム向けで、Android で使える公式送信 API を確認できなかった。HLS URL を受信機が取得できても、テレビへの送信には発見・セッション確立・操作が別途必要で、Apple TV の設定によってはパスコードや初回機器認証も必要になる。Apple は AirPlay の配信・ミラーリングで AES を使用すると説明している。Android からこれらに対応し、Apple TV と他社テレビで安定動作する経路を確認できなかったため、AirPlay は見送った。 [Apple の AirPlay 開発ガイド](https://developer.apple.com/design/human-interface-guidelines/airplay/) · [Apple の AirPlay セキュリティ資料](https://support.apple.com/en-gb/guide/deployment/dep9151c4ace/1/web/1.0) · [Apple TV のアクセス設定](https://support.apple.com/en-asia/guide/tv/atvb0342111f/tvos)

## 検証

| 項目 | 結果 |
| --- | --- |
| ビルド | `./gradlew assembleDebug testDebugUnitTest` 成功。 |
| 成果物 | `app/build/outputs/apk/debug/app-debug.apk`。同階層の `output-metadata.json` で `jp.qko.konomitvviewer` / `15` / `1.14` を確認。 |
| JVM テスト | 20 件成功。HLS の通常行と URI 属性の書き換え、認証情報の除去、CORS、配信元への認証ヘッダーと Range の転送、206 応答をローカル HTTP フィクスチャで確認。 |
| Android 実機 | Black Shark に検証用 applicationId の APK を入れ、テスト録画の端末再生と標準の「キャスト先」ダイアログを確認。検証中のビルドで LAN 上のテレビを選び、受信アプリの起動と送信確認画面の表示まで到達。送信確認後のテレビ上での映像再生は確認できなかった。 |
| 最終コードでの接続再試行 | 同一サブネットの IPv6 にも中継を対応させた後、機器選択ダイアログの表示を再確認。テレビが検出されなくなり、最終コードでの再接続、録画の位置引き継ぎ・リモコン操作、ライブの受信再生は未確認。実稼働のポート 7001 ゲートウェイへの接続試験と、既存機能一式の実機回帰試験も未実施。 |
