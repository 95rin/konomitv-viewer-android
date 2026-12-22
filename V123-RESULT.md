# KonomiTV Viewer v1.23 再生終了後の一覧復帰

## 実装と判断

- SettingsPage の「再生」に「再生終了後に一覧へ戻る（録画）」を追加。SettingsStore の viewer_settings に return_after_playback を保存し、キーがない場合は ON。既存利用者も設定変更なしで有効になる。
- PlaybackActivity のローカル Player.Listener で録画の STATE_ENDED を受けると、純粋関数 shouldReturnAfterPlayback で設定と状態を判定する。終了の原因を区別しないため、シークや CM スキップ後も同じ扱い。OFF なら画面を維持し、ライブの終了は既存の「ライブ配信が終了しました。」処理を維持する。
- プレーヤーは singleTask で一覧とは別タスク。通常の戻る操作はミニ再生を続けるため、自動終了には使わない。前面再生では showMainScreen で MainActivity を前面に戻し、SHOW_RECORDINGS を onCreate または onNewIntent で受けて録画タブを選ぶ。既に録画タブなら再選択しない。
- Media3 の通知処理を抜けてからメインスレッドで終了する。Activity の終了・破棄・再作成・番組切替、セッション所有者、プレーヤーとリスナーの同一性、現在の ENDED 状態を再確認。手動で戻っている途中は前面化を重ねない。既存の stopFromOutside で履歴保存、再生解放、PlaybackSessions.closed、finish() を実行する。closed は所有者を解除し、MediaSession とサービスを終了してミニ表示を更新する。
- ミニ・PiP・背面では閲覧中の画面を奪わず、セッションの片付けを優先するという仕様を採用。Cast のリモート再生中と Cast 進捗監視中は対象外。リモート側の終了処理は変更していない。

## ビルド・単体テスト

- `./gradlew --offline testDebugUnitTest assembleDebug --max-workers=2` 成功。JUnit XML 集計は既存44件（CmTest 3件、RecordingFilesTest 8件を含む）と PlaybackEndTest 4件の計48件成功。失敗・エラー・スキップは各0件。追加テストは録画 ON の終了、ライブ終了、録画 OFF の終了、録画 ON の未終了3状態。
- `app/build/outputs/apk/debug/app-debug.apk` を生成。同じディレクトリの output-metadata.json で versionCode 24、versionName 1.23、debug を確認した。署名設定は変更せず、apksigner verify で Android Debug 署名を検証。Black Shark の v1.22 への上書きインストールに成功した。

## Black Shark 8b25cbb7 での mock 検証

接続設定がなかったため、テスト専用 viewer_settings.xml と adb reverse（18222 → 18222、7020 → 17022）を使用。ローカル mock に架空の録画5件と、FFmpeg で生成した10秒の HLS（映像・音声、2秒×5、ENDLIST）を用意した。証跡は [verification/v123](verification/v123/) に保存。

- 既定 ON（設定キーなし）で Sample 1 を再生。playing.png で 00:02 / 00:10 と映像を確認。操作を加えず終了後に録画一覧5件を表示し、PlaybackService が消えた（returned.png、on.log）。
- Sample 2 の再生中に端末の戻る操作を実行。録画一覧上でミニ再生が続き、終了後はミニ表示とサービスが消え、一覧を維持した（mini.png、miniEnded.png、mini.log）。
- OFF（テスト設定ファイルに false を指定）で Sample 3 を再生。終了後も PlaybackActivity に留まり、操作バーを表示すると 00:10 / 00:10 と「再生」を確認できた（offControls.png、off.log）。
- 既定 ON で Sample 4 の再生中に HOME を押し、dumpsys で mode=pinned と PlaybackService を確認。終了後はホーム画面を維持し、PiP タスク・PlaybackActivity・サービスが消えた。ランチャー相当の Intent で開いた際はテレビタブだった（pip.log、afterPip.png）。指示書 A の「セッションが片付いている状態」を満たすため、背面からの強制遷移は追加していない。
- Sample 5 の再生中に戻る操作から HOME に移り、PiP なしで背面再生を確認。ホーム表示中に PlaybackActivity とサービスが消え、既存タスクを前面に戻すとミニ表示のない録画一覧だった（bg.log、afterBackground.png）。
- マイページのスイッチが初期状態で checked=true であること、タップすると return_after_playback=false が保存されることを確認した（toggle.png、toggle.log）。

## 復元・未確認事項

- アプリを停止し、テスト用 viewer_settings.xml を削除。playback.xml は退避内容を戻し SHA-256 が開始前と一致。追加した adb reverse 2件を解除し、転送一覧が空であることと mock プロセスの終了を確認。回転・画面設定は変更せず、開始前後とも accelerometer_rotation=0、user_rotation=0、画面タイムアウト600000 ms、輝度1、輝度モード0（before.txt、restore.txt）。端末には v1.23 debug を残した。
- mock 非対応の同期設定・サムネイル・実況・CM 章取得は404、視聴記録 POST は501。実サーバーでの再生・履歴同期、実機ライブ終了、Cast、CM 自動スキップや手動シークによる末尾到達、終了と手動停止の同時操作、フォルダ移動・削除の実機再検証は未実施。既存の CM・フォルダ・削除処理は変更していない。
- 本番サーバーの変更、出荷用コピーの差し替え、Drive 更新、GitHub リリースは行っていない。
