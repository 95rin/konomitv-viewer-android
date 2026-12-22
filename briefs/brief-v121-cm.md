# KonomiTV Viewer v1.21 実装指示書（CM スキップ＋選択式 CM カット）

対象：muse-1 の `~/konomitv-viewer-android`（Kotlin + Media3、現行 v1.20 / versionCode 21）
目的：ユーザーが選んだ録画だけを対象に、①CM 区間の検出 ②再生中の CM スキップ ③CM カット版の作成、を可能にする。本家 TS は無変更。検出とカットはサーバー機（OptiPlex）上のヘルパーサービスが実行し、アプリはその API を叩くクライアントに徹する。

## ヘルパー API 契約（実装済み・ポート 7020）

接続先：`http://<ホスト>:<ポート>`。ホストは既存のサーバー接続設定（SettingsStore の baseURL）のホスト名を流用する。ポートは新規設定（既定 7020、変更可能）。

録画の特定：アプリは RecordedProgram の `start_time`（ISO8601）と `title` を送る。ヘルパー側が録画フォルダ内のファイルへ解決する（同一開始時刻が複数ある場合は再生可能な最大の実体を選ぶ解決規則が入っている）。
※ もし既存の KonomiTV API レスポンスのどこかに録画ファイル名／パスが含まれているなら、そちらを `file` パラメータで送る方式を優先してよい（その場合は start_time/title も併記）。結果書にどちらを採用したか明記すること。

エンドポイント（JSON、UTF-8）：
- `GET /info?start=<ISO>&title=<title>`
  → `{"file": "...", "has_chapters": bool, "cm_count": int, "duration": sec, "has_cmcut": bool, "active_job": {…}|null}`
- `GET /chapters?start=<ISO>&title=<title>`
  → `{"file": "...", "duration": sec, "chapters": [sec,...], "cm": [{"start": sec, "end": sec}, ...]}`
  未検出なら 404 `{"error": "not_detected"}`
- `POST /detect` body `{"start_time": "<ISO>", "title": "..."}`
  → 202 `{"job_id": "...", "kind": "detect", "file": "...", "state": "queued|running", ...}`
  （同一録画のジョブが実行中なら 200 でそのジョブを返す）
- `POST /cut` body 同上 → 202（ジョブ）。未検出なら 409 `{"error": "not_detected: run detect first"}`
- `GET /status?job=<job_id>`
  → `{"job_id", "kind", "file", "state": "queued|running|done|error", "detail": "...", "result": {...}|null, "error": "..."|null}`
  detect の result：`{"cm_count": int, "chapter_count": int, "duration": sec}`
  cut の result：`{"output": "<ファイル名>", "output_duration": sec, "removed_seconds": sec}`

検出は 2 時間番組で数分、短い録画でも数十秒かかる。カットも同様。UI はポーリング（3 秒間隔目安）で進捗を出すこと。タイムアウトや接続失敗時は「CM ヘルパーに接続できません」等の明確なエラーを表示し、アプリ本体の動作に影響させない。

## 実装項目

### A. CM クライアント層（新規）
- ヘルパーへの HTTP クライアント（既存の OkHttp 構成に合わせる）。接続先組み立て、/info・/chapters・/detect・/cut・/status の呼び出し、レスポンスのパースを 1 か所に集約する。
- 再生中の録画については /chapters の結果をメモリキャッシュする（録画 ID をキー、接続先変更・ログアウトで破棄。既存の接続プール破棄ルールに合わせる）。

### B. 再生中 CM スキップ（PlaybackActivity／共有プレーヤー経路）
- 対象は録画再生のみ（ライブでは一切動作しない）。
- 再生開始時にその録画の CM 区間を取得（未検出なら何もしない）。
- 再生位置が CM 区間内に入ったら、コントロールオーバーレイに「CM スキップ」ボタンを表示する。タップで区間の end へシークする（end が duration 末尾の場合は末尾直前／次へ、の自然な扱いにする）。
- 設定「CM 自動スキップ」（既定 OFF）が ON の場合、区間に入った時点で自動で end へシークする。シーク直後の再入判定でループしないよう、シーク先が区間外になることを保証する（end きっかり、または +0.1 秒等の扱いを実装側で決め、結果書に明記）。
- 位置監視は 250〜500ms 間隔のポーリングでよい。ミニプレーヤー／PiP／バックグラウンド再生時も同じプレーヤーセッションで効くのが望ましいが、最低限 PlaybackActivity の全画面再生で確実に動作させること。適用範囲は結果書に明記する。
- 任意（工数が膨らむなら省略可）：シークバー上に CM 区間を色分け表示する。

### C. 録画一覧／詳細の CM アクション
- 録画のコンテキストメニューまたは詳細画面（既存の UI パターンに合わせる）に次のアクションを追加する：
  - 「CM 検出」：未検出の録画に対して /detect を開始し、進捗（ポーリング）を表示。完了したら cm_count を知らせる。
  - 「CM カット版を作成」：検出済みなら /cut を開始し進捗表示。未検出なら先に検出が必要な旨を案内（または検出→カットの連続実行でも可。採用した方式を結果書に明記）。完了時は「カット版が KonomiTV の録画一覧に『…_cmcut』として追加されます」と案内する（アプリ側で一覧への特別処理はしない）。
  - 状態表示：/info の結果に応じて「CM 検出済み（n 区間）」「カット版あり」等をメニューまたは詳細に表示できると望ましい。
- 処理中の録画には多重投入しない（ヘルパーも active job を返すので、それと整合させる）。

### D. 設定追加
- 設定画面に CM 関連を追加： 「CM 自動スキップ」ON/OFF（既定 OFF）、「CM ヘルパーのポート」数値（既定 7020）。
- SettingsStore に保存する。接続先変更時の破棄ルール対象に CM キャッシュを含める。

## 制約
- 既存機能の回帰なし：選局高速化（v1.19/v1.20）、リモコン対応、PiP／ミニプレーヤー／背面再生、Cast、切り抜き、録画・予約、SKY 実名、自動画質、EPG キャッシュ、M1 のリセット修正（v1.20）。
- 単体テストは既存全件成功に加え、CM ロジック（現在位置が属する区間の判定、自動スキップの境界条件）のテストを追加する。
- 署名は従来の debug キーのまま。versionCode 22 / versionName 1.21 に上げる。
- サーバー側（KonomiTV／EDCB／ヘルパー）には一切変更を加えない。ヘルパーへのリクエストは通常の HTTP のみで、ストリーム同時接続数の設計（最大 1 本）を乱さない。
- 検証は Black Shark 8b25cbb7 ＋ mock を基本とする。ヘルパー API の mock（簡易スタブで /info・/chapters・/status の固定応答を返す形でよい）で、スキップボタンの表示・シーク・自動スキップ・検出/カットの進捗表示を通すこと。実ヘルパー（192.168.2.192:7020）への接続は、端末の接続設定が入っている場合に限り短時間確認してよい（入っていなければ mock 検証までで可、その旨を結果書に明記）。
- 検証後は Black Shark の回転ロック（accelerometer_rotation=0、user_rotation=0）・画面設定を必ず復元する。

## 成果物
- 結果書：muse-1 プロジェクト直下 `V121-RESULT.md`（A〜D の実装内容、採用した録画特定方式、自動スキップの境界仕様、適用範囲（ミニプレーヤー等）、検証結果、未確認事項を含む）
- 最終 APK：通常のビルド出力（app/build/outputs/apk/debug/app-debug.apk、output-metadata.json で versionCode 22 / versionName 1.21 を確認できる状態）
- 出荷作業（ドライブ更新・GitHub リリース・release コピー差し替え）は本指示書の範囲外（指揮側が実施する）。ただし Black Shark への検証インストールは上記の検証範囲で行ってよい。
