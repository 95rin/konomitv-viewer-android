# KonomiTV Viewer for Android v1.22 検証結果

## 実装

- versionCode 23、versionName 1.22。applicationId、署名設定、CmClient.kt は変更なし。既存のゴミ箱・復元・完全削除は従来の経路を維持。
- 録画詳細と長押しメニューから個別削除。録画タブの「選択」または長押しの「複数選択」からチェックボックスで選択。「全選択」は検索とフォルダで絞り込んだ全ページが対象。通常の「すべて」はページ単位で取得する。全件取得時は従来の100ページ上限を外し、件数不足やページの重複で取得が進まないときはエラーにする。
- 削除確認で件数・既知サイズの合計・サイズ不明件数と番組名を表示。既存認証を使い、詳細・再生と同じ RecordedProgram.id で DELETE /api/videos/{id} を順に実行。204 のみ成功。失敗は番組名・ID と detail または通信エラーを表示し、残りを続行する。
- FolderClient は設定済みホストと CM ポートで /folders と /recordings を取得。ヘルパーには認証ヘッダーを付けない。番組開始時刻と start の差が前後120秒以内で、既知の正のサイズは一致を必要とする。候補が複数なら正規化したタイトルをファイル名に照合。同名ファイルや特定不能な項目は未分類とし、移動を無効化する。
- 移動は詳細・選択モードから /move を使用。結果をファイル別に照合し、欠落も失敗に含める。操作後に録画・フォルダを再取得し、再表示の遅延を案内する。フォルダ管理で作成・名前変更・削除に対応。ルートと組み込みは管理対象外。録画ファイルをアプリから直接操作する処理はない。

## ビルドと単体テスト

`./gradlew --offline testDebugUnitTest assembleDebug --max-workers=2` 成功。JUnit XML 集計で既存36件（CmTest 3件を含む）と新規8件の計44件が成功。失敗・エラー・スキップはいずれも0件。新規は時刻境界、同時刻候補、重複、サイズ、逐次削除、キャンセル、移動応答の欠落、組み込み判定を検証。初回の並行ビルドで DEX 中間ファイルの競合が発生したため、ビルドを直列に再実行した。

- APK は `app/build/outputs/apk/debug/app-debug.apk`。バージョンは output-metadata.json で確認。
- 証跡は [verification/v122](verification/v122/) 内の final.log、tests.txt、新規テスト XML、mock.py、mock.log、ui.py、画面ごとの PNG とテキスト。

## Black Shark 8b25cbb7 での確認

端末の接続設定がないことを確認し、debug APK を上書きインストール。adb reverse で端末の 18222 と 7020 をホストの 18222 と 17022 に接続し、架空の録画5件と mock トークンで確認した。mock はメモリ上のデータだけを更新する。サムネイルと同期設定は mock 対象外のため 404。途中で別アプリが前面になった際は操作を中断し、対象アプリを再度開いた。

| 操作 | 確認内容 | 証跡名 |
|---|---|---|
| フォルダ選択 | 全5件、未分類1件、Drama 2件、CMカット済み2件。Drama で2件に絞り込み | catalog, folders, filtered |
| 一括移動 | 絞り込み後の全2件を未分類へ移動。成功2件と遅延案内 | selection, dest, moved |
| フォルダ作成 | Keep を作成。管理対象にルートと組み込みは表示されない | created, manage |
| 個別移動 | 詳細から Sample 1 を Keep に移動。成功1件 | detail, singlemove |
| 空でないフォルダの削除 | Keep の削除を確認後、HTTP 400 の mock folder not empty を表示 | folderconfirm, foldererror |
| 詳細からの削除 | Sample 1 の確認は1件・1.00 GiB。DELETE /api/videos/1 は204。別アプリに切り替わったため単独の結果画面は未採取。再表示で残り4件を確認 | singleconfirm, afterSingle, mock.log |
| 長押しから複数選択 | Sample 2 と 5 を選択。合計7.00 GiB を確認し、削除2件・失敗0件 | long, multiple, multiconfirm, multiresult |
| 全選択と失敗後の続行 | 残り2件、3.00 GiB とサイズ不明1件。ID 3 の403後も ID 4 の削除が204。削除1件・失敗1件、Sample 3 (#3) と mock protected を表示し、一覧には Sample 3 だけが残った | allconfirm, allresult, remaining |
| ヘルパー切断時 | 7020 の転送を外して起動。未分類1件、接続エラーを表示。長押しから削除確認を経て KonomiTV 側の403と理由を表示 | offline, offlineconfirm, offlineresult |
| 名前変更・空フォルダ削除 | 空になった Keep を KeepNew に変更し、管理一覧で確認後に削除。ともに HTTP 200 | rename, renamed, renamelist, emptydeleted |

フォルダ絞り込み・一括移動・作成の画面は初回成功ビルドで採取。その後、件数計算の重複を減らし、全件取得時の件数不足チェックを追加した最終ビルドを再インストールして、詳細からの移動、削除、切断、名前変更、空フォルダ削除を確認した。

## 復元と未確認事項

- アプリを停止し、テスト専用 viewer_settings.xml を削除。playback.xml の SHA-256 が開始前と一致。追加した adb reverse 2件を解除し、mock を停止した。端末には v1.22 debug がインストールされた状態。restore.txt に終了時の確認結果を記録。
- 本番サーバー・実録画への操作は行っていない。実サーバーの管理者権限、移動後の再スキャン・ID変更・再生、複数ページの大量録画、実機での移動一部失敗、タイル表示・リモコン・CM再生の回帰確認は未実施。選択中に Activity が破棄された場合の処理再開には対応していない。
