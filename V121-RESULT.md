# KonomiTV Viewer v1.21 検証結果

## 実装と採用仕様

- A　CmClient が既存 ApiClient のキャンセル可能な OkHttp 通信を使う。接続先は baseURL の host と設定ポートから作る HTTP URL。認証情報は付けない。録画特定には RecordedProgram の start_time と title を採用し、GET では start と title、POST では start_time と title を送る。ファイル解決はヘルパーに委ねる。/chapters の成功結果は録画 ID ごとにメモリ保持し、接続プール更新、ログアウト、ポート変更で破棄する。404 は未検出として扱い、失敗をキャッシュしない。各ヘルパー要求の上限は 6 秒。
- B　録画のみ PlaybackActivity で 300 ms ごとに監視。開始を含み終了を含まない区間を使い、重複・隣接区間を結合。終了時刻をミリ秒単位で切り上げ、再生時間を上限に既存の録画シークを呼ぶ。末尾なら終端へ進める。前進できない場合はシークせず、同じ行き先への自動再試行を区間退出まで抑制する。自動は再生中のみ。手動ボタンはコントロール内に表示。シークバーの色分けは省略。
- 自動スキップは同じ Activity とローカルプレーヤーを保持するミニプレーヤー、PiP、背面再生でも監視を継続する設計。Cast、切り抜き操作中、シークバー操作中は対象外。ライブの経路には追加しない。
- C　録画詳細の「CM 検出・カット」で /info を確認。未検出時は先に検出を案内し、カットは別途ユーザーが選択する。実行前にも状態を確認し、処理中は両ボタンを無効化。既存ジョブも /status を約 3 秒ごとに確認する。閉じると監視を終了し、再度開くと active_job があれば再開。完了時は区間数または出力名と一覧追加の案内を表示する。元 TS と録画一覧はアプリ側で変更しない。
- D　マイページの CM 設定を SettingsStore に端末単位で保存。自動スキップは既定 OFF、ポートは既定 7020、入力範囲は 1〜65535。

## ビルドとテスト

- `./gradlew --offline testDebugUnitTest assembleDebug` 成功。JUnit XML 集計は既存 33 件と CmTest 3 件の全 36 件成功、失敗・エラー・スキップ各 0。開始・終了境界、小数秒、末尾、長さ不明、隣接・重複、空・逆転区間を検証。
- `app/build/outputs/apk/debug/app-debug.apk` を通常の debug 署名で作成。同ディレクトリの `output-metadata.json` で versionCode 22 / versionName 1.21 を確認。Black Shark に上書きインストール成功。

## Black Shark 8b25cbb7 ＋ mock

開始時に viewer_settings.xml がなく接続先未設定。実ヘルパーには接続していない。既存 verification/v118/mock.py の 120 秒 HLS と verification/v121/mock.py をローカルで起動し、adb reverse で端末の 18221 と 7020 をホストの 18221 と 17020 に接続。証跡は verification/v121/ に保存。

| 操作 | 実測 | PNG |
|---|---|---|
| 未検出でカット | 先に CM 検出を案内 | prompt |
| 検出 | 処理中から検出済み 2 区間へ | detect, detected |
| カット | 処理中から sample_cmcut の一覧追加案内へ | cut, done |
| 自動 OFF | 0〜40 秒の CM 内でボタン表示。タップで 00:40 に進みボタン消失 | manual, before, after |
| 自動 ON | 設定画面で変更し保存値 true を確認。アプリ再起動後、冒頭から 00:40 へ、50 秒から 90 秒へ自動移動し 01:31 まで進行 | prefs, enabled, automatic, second |

検出・カットは各 1 回の POST と約 3 秒間隔の status を mock 側でも確認。手動試験中に別アプリへの前面切替があり、タップが別画面に届いた可能性がある。この試行は採用せず、以降は前面アプリを確認して再試験した。

## 復元と未確認事項

- アプリを停止し、一時的な接続設定・自動スキップ設定を削除。playback.xml は退避内容と一致確認。追加した adb reverse 2 件を解除し、両 mock を停止。開始時の回転値は 1 / 0、終了時は指示を優先し accelerometer_rotation=0、user_rotation=0 を再読確認。画面タイムアウト 600000 ms、輝度 1、輝度モード 0、stay_on_while_plugged_in 15 は変更なし。
- 実 TS の検出精度・カット生成・サーバーへの一覧反映、ミニプレーヤー・PiP・背面での自動スキップ、ポート変更、通信障害、既存機能全般の端末回帰試験は未確認。サーバー変更、出荷作業は実施していない。
