# KonomiTV Viewer v1.24 実装・検証結果

## 実装

- テレビの RecyclerView にだけタッチ監視を追加。横幅 56 dp 以上、縦移動の 2 倍超で、縦スクロール開始前かつ長押し時間未満の動きを検出する。複数指・キャンセルを除外し、既存 TabLayout の表示順で隣のタブを select する。端でも横操作を消費してカードのクリックを抑える。タブの選択処理とキー処理は既存のまま。
- 録画ツールバーの「選択」から「プレイリストに追加」で新規作成・既存への追記ができる。SharedPreferences の playlists / lists に UUID、名前、録画 ID とタイトルの配列を JSON で保存。選択順で追加し、同じ ID は先にある項目を残す。通常時の「プレイリスト」から件数と内容を確認できる。詳細の項目タップで上下移動・除外、「管理」で改名・リスト削除が可能。リストの編集は録画ファイルに影響しない。
- 再生開始時のリストと位置を PlaybackSessions の PlaylistQueue に保持する。再生中のリスト編集は次回開始時に反映する。プレーヤー上部に再生位置・件数・次のタイトルを表示。各話は先頭から再生し、切替時は視聴履歴を保存して CM 監視と実況を更新する。ExoPlayer と MediaSession を再利用し、Activity の構成変更時はプロセス内のキューを引き継ぐ。プロセス終了後の再生位置復元は対象外。
- ローカル再生の STATE_ENDED 通知後、メインスレッドで所有者・プレーヤー・状態を再確認して次へ進む。録画詳細の取得失敗（8秒のタイムアウトを含む）やストリーム再生失敗も次へ進める。残りがなくなると return_after_playback が ON なら v1.23 と同じく前面では録画一覧に戻り、ミニ・PiP・背面では前面を奪わず終了する。OFF は画面を維持する。単独再生には既存の終了判定を使用する。

## ビルドと単体テスト

- `./gradlew --offline testDebugUnitTest assembleDebug --max-workers=2` 成功。JUnit XML の集計は既存48件と PlaylistTest 7件の計55件成功、失敗・エラー・スキップ各0件。追加分は左右端、隣接移動、短距離・斜め、重複と順序、次話、欠落・全滅、最終話 ON/OFF。修正中の中間ビルドでは追加テストが新しい関数を参照できなかったため、全変更を反映後に再実行した。
- [debug APK](app/build/outputs/apk/debug/app-debug.apk) を生成。[output-metadata.json](app/build/outputs/apk/debug/output-metadata.json) で versionCode 25 / versionName 1.24 を確認。apksigner で Android Debug 署名を検証し、Black Shark に上書きインストール成功。証跡は [verification/v124](verification/v124/) の final-build.log、tests.txt、apk.txt、check.log を参照。

## Black Shark 8b25cbb7 での mock 検証

端末に接続設定がなかったため一時的な viewer_settings.xml と adb reverse（18222 → 18222、7020 → 17022）を使用した。ローカル mock に地デジ・BS・CS・SKY 各30局、録画5件、v1.23 検証時の10秒 HLS を用意。終了後の一覧復帰は既定 ON。

- 録画一覧で Sample 1、2、3 を順に選択。「プレイリストに追加」から Series を新規作成し、3件のタイトルと順序を詳細画面で確認した（selected.png、normalDetail.png）。MediaSession で Sample 1 → 2 → 3 と再生が移り、最後に MainActivity の録画一覧へ戻ることを確認した（normal.log、normalEnd.png）。
- 初回ビルドで Sample 1 再生中に戻る操作を行い、ミニ再生に移行。Sample 2 の詳細 API が 404 を返した後、Sample 2 の HLS を要求せず Sample 3 が PLAYING になった。終了後は録画一覧のままサービスが終了した（mock.log、mini.log、miniPlaying.png、miniEnd.png）。
- 初回は SKY でさらに左へスワイプするとカードが開いた。端でもタッチを消費する修正後、最終 APK で地デジ → BS → 地デジ → ピン留めを左右スワイプで確認。ピン留めで右へ動かしても維持され、SKY をタップ後に左へ動かしても SKY のまま。縦スクロールで先頭表示が SKY 1 局目から 8 局目に変化した（final-swipe.log）。
- 最終 APK の上書き・アプリ再起動後も Series の3件と順序を保持。再度 1 → 2 → 3 の PLAYING と、最後に録画一覧へ戻ってサービスが終了したことを確認（finalDetail.png、final-play.log、finalEnd.png）。

## 復元・未確認事項

- アプリ停止後、開始時に存在しなかった viewer_settings.xml と playlists.xml を削除。playback.xml は退避から復元し SHA-256 一致。追加した reverse 2件を解除して一覧が空であることを確認し、mock を停止した。画面設定は変更せず、開始前後とも accelerometer_rotation=0、user_rotation=0、タイムアウト 600000 ms、輝度 1、輝度モード 0（restore.txt）。端末には v1.24 debug を残した。
- 実機では PiP・ホーム背面・Activity 再生成、全件欠落、設定 OFF、Cast、既存リストへの追記・管理操作、カード長押し、D-pad、単独再生や CM・フォルダ・削除機能の回帰は未確認。欠落とミニ再生の組み合わせは初回ビルドのみ。mock 非対応のロゴ・サムネイル・実況等は 404、視聴記録 POST は 501。実サーバーには接続していない。
- サーバーの変更、出荷用コピー差し替え、Drive 更新、GitHub リリースは行っていない。
