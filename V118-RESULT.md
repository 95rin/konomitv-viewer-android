# v1.18 リモコン（D-pad）対応

## APK

| 項目 | 結果 |
|---|---|
| APK | [app-debug.apk](app/build/outputs/apk/debug/app-debug.apk) |
| applicationId | `jp.qko.konomitvviewer` |
| versionCode / versionName | `19` / `1.18` |
| サイズ | 18,051,980 bytes |
| SHA-256 | `a5f3e6d7f6d6c8998ccd4cc6ec381d0631d38f2a6550b68ac97b55535c0a4d70` |
| 署名 | APK Signature Scheme v2、既存の Android Debug 証明書 |
| 証明書 SHA-256 | `4bc78f9814fef9f7c02e675fe9a398cfbbb61a68d039ce74c38b6860ed1608a0` |

`./gradlew assembleDebug testDebugUnitTest` 成功。33 件成功、失敗・スキップ 0 件。追加した JVM テストは EPG の境界と空白時間の着地、再生画面のキー振り分け、録画シーク量を検証する。バージョンは [output-metadata.json](app/build/outputs/apk/debug/output-metadata.json) で、署名は `apksigner verify --verbose --print-certs` で確認した。

## キー割り当て

決定は `DPAD_CENTER` または `ENTER`。音量キーは Android に委ねる。

| 画面・状態 | ↑ / ↓ | ← / → | 決定 | MENU・その他 |
|---|---|---|---|---|
| テレビのカード | 前後行。最上行からタブ、最下行から下部ナビへ | 行内の前後カード。左右端で止まる | 選局 | MENU または決定長押しでピン留めを切替 |
| テレビのタブ／下部ナビ | 画面内のグリッドやコントロールへ | 同じ帯の項目間を移動 | 表示切替 | タブ選択後は表示された先頭カードを優先 |
| 番組表のセル | 同じ局の前後番組。先頭から局ヘッダー、末尾から下部ナビへ | 隣の番組ありの局へ。左右端で止まる | 700dp 以上では放送中番組をプレビュー、同じ局で再決定すると全画面。過去・未来は詳細。700dp 未満の放送中は詳細から「視聴」 | MENU で日付ボタンへ |
| 番組表のツールバー・局ヘッダー | ツールバーから下で現在時刻付近のセルへ。局ヘッダーから上でツールバー、下でその局の現在時刻付近へ | ボタン間・ヘッダー間の標準フォーカス移動 | 日付・種別の選択や検索、更新など。局ヘッダーは幅が足りる場合にプレビュー | リモコンの日付選択は日付一覧、タップではカレンダー |
| 録画一覧・操作欄 | リスト／タイルの行移動。検索欄からも上下で退出。末尾で次ページがあれば読み込み、最終ページの最下行から下部ナビへ | グリッドは行内。操作欄ではソート、表示切替、検索に移動 | 詳細、ソート、リスト／タイル切替など。詳細の「再生」でプレーヤーへ | 検索の文字入力は IME |
| ダイアログ・設定 | 標準の項目／ボタン移動。設定の入力欄から上下で退出 | 横並びのボタン間を移動 | 選択、実行 | BACK でダイアログを閉じる |
| 全画面ライブ・リモコン操作欄の外 | 前局 / 次局 | シーク不可の案内を表示 | 再生／一時停止 | MENU で操作欄に入り、再生ボタンを優先してフォーカス |
| 録画再生・リモコン操作欄の外 | 操作なし | −10 秒 / ＋10 秒。範囲端で止まる | 再生／一時停止 | シーク時は位置を表示。MENU で操作欄に入る |
| 再生画面・リモコン操作欄の中 | コントロール間の移動 | コントロール間の移動。シークバーにフォーカス中はバーを操作 | フォーカス中のボタン・スイッチを操作 | MENU で通常キー操作に戻る。通常の操作欄は入力がなければ約 4 秒で終了。縦画面ライブの常設ボタンは残る |
| 再生画面・共通 | — | — | — | BACK でミニ化。MEDIA_PLAY_PAUSE は切替、MEDIA_PLAY は再生、MEDIA_PAUSE は一時停止 |
| 再生画面・メディアキー | CHANNEL_UP / DOWN でライブの前局 / 次局 | MEDIA_REWIND / FAST_FORWARD で録画を −10 秒 / ＋10 秒。ライブはシーク不可の案内 | — | MEDIA_PREVIOUS / NEXT はライブの前局 / 次局、録画の −30 秒 / ＋30 秒 |
| ミニプレーヤー | 周囲の画面に移動 | 本体から左で再生ボタン、右で × | 本体から全画面へ復帰。× で停止 | — |

## 実装の判断

- フォーカスは 3dp の紫枠と半透明の紫背景で表示する。角丸カードはカードの曲率に合わせる。フォーカス変更時は元の前景を戻し、タッチモードでは枠を消す。テレビと録画はその時点のグリッド列数で移動先を計算し、画面外の行は表示してからフォーカスを移す。
- 番組表の入口では現在時刻に最も近いセルを選ぶ。左右移動は時刻を維持し、移動先の局でその時刻を含む番組に着地する。空白では境界までの距離が最短の番組、同距離では開始が早い番組を選ぶ。上下移動後は番組の中央時刻を次の左右移動の基準にする。縦横スクロールはセルに追随し、赤い現在時刻線と紫の選択局表示も維持する。
- ライブ選局はテレビの選択タブ／ピン留め順と EPG の列順を引き継ぐ。順序のない経路は同じ放送種別の表示対象・視聴可能局を API の順で使う。端の局では止まる。再生中の同じ局を一覧で再選択して全画面に戻る場合は、そのセッションの選局順を保つ。短時間の連打は 240ms にまとめ、旧プレーヤーと HTTP リクエストを解放してから最終局を開く。局名・番組名をバナー表示し、局データと番組情報、字幕処理、実況セッション、通知メタデータを切替先に更新する。
- リモコン選局では、現在の画質（自動画質が下げた場合はその画質）とクールダウン、字幕・実況スイッチを引き継ぐ。通常の別番組選択は従来の画質設定を使う。Cast 接続中のリモコン選局は対象外。録画の方向キーには加速を入れず、メディアの前後キーに 30 秒シークを割り当てた。

## 実機検証

Black Shark に `adb -s 8b25cbb7 install -r` で上書き導入し、モックを使って 1024×640dp 相当の横画面と約 393dp 幅の縦画面を確認した。スクリーンショットは実装中の修正確認と最終 APK での再確認を含む。

- テレビの先頭付近、左右・上下、末尾行から下部ナビ、上部タブ切替、MENU ピン留め、決定で選局を確認した。
- ライブの再生／一時停止、次局／前局、連打での最終局切替、操作欄の実況スイッチと自動非表示、ミニプレーヤーの復帰と停止を確認した。
- EPG の現在時刻セル、左右・上下移動と縦横スクロール、局を変更してプレビューを切替、再決定で全画面、未来番組の詳細からプリセットを経て予約確定を確認した。日付を 2026-12-11 から 2026-12-12 へ変更し、放送種別も D-pad で選択した。
- 録画のリスト／タイル、番組名順へのソート切替、検索欄への出入り、3 ページ目までの先読み、詳細から再生を確認した。一時停止中に `00:03 → 00:13 → 00:03`、MEDIA_NEXT で `00:33`。MEDIA_PLAY / PAUSE で再開・停止位置保持を確認した。
- マイページを上下でスクロールし「アップデートを確認」へ到達した。スマホ幅ではテレビ、EPG の放送中セルから詳細・視聴、縦画面のライブ操作を確認した。
- タッチでテレビ選局、EPG の放送中プレビューと未来番組詳細、録画詳細、再生操作欄と一時停止を確認した。タップ後は紫のフォーカス枠が消えた。
- モック側で、ライブの開始・終了各 22 回を記録し、同時接続は最大 1 本だった。CS・BS・地デジの各経路を確認し、BS で下・下・下・上・下・下を連続注入した際は BS 放送1 から BS 放送5 だけに切り替わった。終了時の接続は 0 本。アプリのクラッシュは検出されなかった。[モックイベント記録](verification/v118/mock-events.txt)

## 未確認と対象外

- 実 Fire TV リモコンのペアリング、ホーム／音声／ショートカット、決定長押しの実機感、Bluetooth 遅延、Active 10 Pro 実機は未確認。ピン留めは ADB の MENU で検証した。
- Cast の実接続、PiP 遷移、切り抜き／画像の書き出し、字幕・実況の実データ、新局のシステム通知表示、自動画質低下の強制再現、予約済み番組の編集、アップデート実行は今回の実機検証範囲外。字幕・実況の実データはモックで配信していない。実サーバーへのログイン試験は行っていない。
- 縦画面ライブでは操作列が常設される。MENU はその列のリモコン操作モードを切り替える。録画シークは固定幅で、リモコンでの Cast 接続中の選局は対象外。

## Black Shark の復元

検証アプリを停止し、端末内に退避していた設定・ファイル・データベース・キャッシュを戻した。モック用の設定・キャッシュと追加した ADB リバースを除去し、既存のリバースと通知権限の元の状態を確認した。画面は **1080×2160、440dpi、文字 100%、回転ロック `accelerometer_rotation=0` / `user_rotation=0`** へ復元し、ADB で実測値を再確認した。端末のインストール済みアプリは v1.18。Active 10 Pro は操作せず、GitHub リリースやドライブへの公開は行っていない。

## スクリーンショット一覧

- **テレビ**　[bottom-nav](verification/v118/tablet-tv-bottom-nav.png)、[entry](verification/v118/tablet-tv-entry.png)、[focus](verification/v118/tablet-tv-focus.png)、[last-row](verification/v118/tablet-tv-last-row.png)、[pin](verification/v118/tablet-tv-pin.png)、[tab](verification/v118/tablet-tv-tab.png)
- **ライブ**　[autohide](verification/v118/tablet-live-autohide.png)、[burst](verification/v118/tablet-live-burst.png)、[comment](verification/v118/tablet-live-comment.png)、[menu-focus](verification/v118/tablet-live-menu-focus.png)、[menu](verification/v118/tablet-live-menu.png)、[next](verification/v118/tablet-live-next.png)、[paused](verification/v118/tablet-live-paused.png)、[previous](verification/v118/tablet-live-previous.png)、[resumed](verification/v118/tablet-live-resumed.png)、[seek-unavailable](verification/v118/tablet-live-seek-unavailable.png)
- **ミニプレーヤー**　[close](verification/v118/tablet-mini-close.png)、[expanded](verification/v118/tablet-mini-expanded.png)、[focus](verification/v118/tablet-mini-focus.png)、[stopped](verification/v118/tablet-mini-stopped.png)
- **番組表**　[date-changed](verification/v118/tablet-epg-date-changed.png)、[date-confirm](verification/v118/tablet-epg-date-confirm.png)、[date-dialog](verification/v118/tablet-epg-date-dialog.png)、[final-full](verification/v118/tablet-epg-final-full.png)、[final-preview](verification/v118/tablet-epg-final-preview.png)、[full](verification/v118/tablet-epg-full.png)、[future-detail](verification/v118/tablet-epg-future-detail.png)、[future-focus](verification/v118/tablet-epg-future-focus.png)、[horizontal](verification/v118/tablet-epg-horizontal.png)、[now](verification/v118/tablet-epg-now.png)、[preview-switch](verification/v118/tablet-epg-preview-switch.png)、[preview](verification/v118/tablet-epg-preview.png)、[reservation-confirm](verification/v118/tablet-epg-reservation-confirm.png)、[reservation](verification/v118/tablet-epg-reservation.png)、[reserved](verification/v118/tablet-epg-reserved.png)、[start](verification/v118/tablet-epg-start.png)、[toolbar](verification/v118/tablet-epg-toolbar.png)、[type-dialog](verification/v118/tablet-epg-type-dialog.png)、[vertical](verification/v118/tablet-epg-vertical.png)
- **録画**　[before-seek](verification/v118/tablet-recording-before-seek.png)、[detail](verification/v118/tablet-recording-detail.png)、[list-focus](verification/v118/tablet-recording-list-focus.png)、[media-next](verification/v118/tablet-recording-media-next.png)、[media-pause](verification/v118/tablet-recording-media-pause.png)、[minus10](verification/v118/tablet-recording-minus10.png)、[pagination](verification/v118/tablet-recording-pagination.png)、[plus10](verification/v118/tablet-recording-plus10.png)、[search-exit](verification/v118/tablet-recording-search-exit.png)、[search-focus](verification/v118/tablet-recording-search-focus.png)、[sort-selected](verification/v118/tablet-recording-sort-selected.png)、[sort](verification/v118/tablet-recording-sort.png)、[tiles-focus](verification/v118/tablet-recording-tiles-focus.png)
- **マイページ**　[focus](verification/v118/tablet-settings-focus.png)
- **スマホ幅**　[epg-detail](verification/v118/phone-epg-detail.png)、[epg-focus](verification/v118/phone-epg-focus.png)、[epg-watch](verification/v118/phone-epg-watch.png)、[live-controls](verification/v118/phone-live-controls.png)、[live-paused](verification/v118/phone-live-paused.png)、[live-seek-unavailable](verification/v118/phone-live-seek-unavailable.png)、[live-zap](verification/v118/phone-live-zap.png)、[mini-stopped](verification/v118/phone-mini-stopped.png)、[tv-focus](verification/v118/phone-tv-focus.png)
- **タッチ操作**　[before](verification/v118/tablet-touch-before.png)、[epg-detail](verification/v118/tablet-touch-epg-detail.png)、[epg-preview](verification/v118/tablet-touch-epg-preview.png)、[no-ring](verification/v118/tablet-touch-no-ring.png)、[play-controls](verification/v118/tablet-touch-play-controls.png)、[play-paused](verification/v118/tablet-touch-play-paused.png)、[recording](verification/v118/tablet-touch-recording.png)
