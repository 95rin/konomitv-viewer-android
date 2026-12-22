# v1.14 指示書：テレビへのキャスト（Google Cast 本命＋AirPlay 調査）

対象: KonomiTV Viewer for Android（jp.qko.konomitvviewer、Kotlin＋Media3）
前提: v1.13（versionCode 14）完了後のソースに対して実施する。
この版の versionCode は 15、versionName は "1.14"。

## 目的（ユーザー指定）

視聴中の映像をテレビに飛ばしたい（Cast / AirPlay 系）。Wirecast への取り込み用途ではない。

## 要件1：Google Cast（本命・必須）

- Media3 の Cast 拡張（media3-cast）と CastPlayer を使い、プレーヤーにキャストボタンを置く。
  - 受信機の検出、接続、切断は Cast SDK の標準 UI（MediaRouteButton / CastButton）に沿う。
  - キャスト中はスマホ側がリモコンになる：再生／一時停止、録画再生のシーク、停止、切断して端末側再生への復帰。
  - ライブ視聴のキャストにも対応する。
- **ストリーム URL の受け渡しが要点**：Cast 受信機は URL を自分で取得しに行くため、アプリが Authorization ヘッダを付け足す方式は使えない。
  - KonomiTV サーバー／KTV-M3U ゲートウェイ（ポート 7001）が外部プレーヤー（OpenTV 等）に渡している形式の URL が受信機から取得可能かを確認し、可能ならその形式を使う。
  - 受信機が到達できるのは同一 LAN 内が前提（自宅利用）。接続先が外部経路（Tailscale／公開ドメイン）の場合は到達できない旨を UI で分かるようにする、または LAN 経路の URL に読み替える。
  - 認証情報（トークン等）を URL に含める必要がある場合は、その URL をログに出さない・保存しない。
- キャスト開始時に端末側の再生位置（録画の場合）を引き継ぎ、切断時は受信機側の位置を端末側に戻す。

## 要件2：AirPlay（調査タスク）

- Android から AirPlay 受信機（Apple TV／AirPlay 対応テレビ）へ映像を送る送信側実装が現実的かを調査する。
  - 前提の壁：AirPlay は Apple のプロトコルで Android 公式の送信 API はない。受信機が URL を取得する方式（HLS 渡し）なら可能性があるが、暗号化や認証の要求で弾かれる場合がある。
  - 調査結果が「実装可能で安定」の場合のみ、キャスト先の選択肢に AirPlay を加える。
  - 不可能・不安定な場合は無理に実装せず、理由と根拠を V114-RESULT.md に明記して Google Cast のみで出す（この判断は結果報告でユーザーに伝わる）。

## 対象外

- Miracast は OS 標準機能に任せ、アプリ側では扱わない。
- Wirecast 等への RTMP 送出はしない（ユーザー確認済みで対象外）。

## 既存機能との両立

- PiP／ミニプレーヤー／バックグラウンド再生（v1.13）、自動画質（v1.10）、キャプチャ（v1.9）、切り抜き（v1.12）等を壊さない。キャスト中は端末側の映像デコードを止める（リモコン表示にする）。

## 検証

- `./gradlew assembleDebug` が成功すること。
- `output-metadata.json` で applicationId=jp.qko.konomitvviewer / versionCode 15 / versionName 1.14 を確認する。
- 実機の Cast 受信機が手元に無い環境では、検出 UI の表示と接続試行までの確認でよい。実証できていない範囲は RESULT に正直に書く。
- 結果を V114-RESULT.md に書く（実装内容、AirPlay 調査結果、検証範囲）。
