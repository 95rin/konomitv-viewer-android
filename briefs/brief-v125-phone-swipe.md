# KonomiTV Viewer v1.25 指示書：スマホ縦画面でのカテゴリスワイプ修正

## 症状と原因（Black Shark 実機＋mock で再現・特定済み）

v1.24 の ChannelSwipe（`CatalogPage.kt`）は、完全水平・220ms の `adb input swipe` では動作したが、実使用に近いジェスチャではカテゴリが切り替わらない。v1.24 実機で確認した切り分け結果：

- リスト**先頭**で、下方向の縦ブレがタッチスロップ（この端末で ≒22px）を超える横スワイプは切り替わらない（dy=+45/+100/+60px で失敗、dy=+20px では成功。境界は slop 付近）
- リスト**途中**では同じ dy=+45px でも成功する。上方向ブレ（dy=-70px）・完全水平（dy=0、800ms の低速含む）でも成功する
- 遅い（3000ms）dy=+45px スワイプの途中スクリーンショットで、**SwipeRefreshLayout の更新インジケータ（白い円）が引き出されている**ことを確認した。リスト内容はスクロールしていない

つまり主因は：チャンネル一覧の RecyclerView の親である **SwipeRefreshLayout が「リスト先頭＋下方向＋slop 超過」の条件でジェスチャをインターセプトして奪い**、RecyclerView 側の ChannelSwipe には ACTION_CANCEL 以降イベントが届かなくなること。スマホ縦画面ではリスト先頭でカテゴリを変える操作が多く、親指スワイプは下方向にブレやすいため、実使用ではほぼ常にこの条件に当たる。

補助的な弱点（ついでに直す）：ChannelSwipe は MOVE 中に `rv.scrollState != IDLE` だと追跡を打ち切るため、RecyclerView の縦スクロールが先に始まったジェスチャは横優位でも拾えない。

## 修正方針（`CatalogPage.kt` の `ChannelSwipe`）

1. **方向ロックの早期判定**：ACTION_DOWN からの累積 dx/dy がタッチスロップを超えた時点で方向を判定する。
   - 縦優位（`|dy| > slop` かつ `|dy| >= |dx|`）→ 追跡を打ち切り、縦スクロール／引っ張り更新に譲る（現行挙動の維持）。
   - 横優位（`|dx| > slop` かつ `|dx| > 2*|dy|`）→ 横方向に**ロック**し、`rv.parent?.requestDisallowInterceptTouchEvent(true)` を呼んで SwipeRefreshLayout 等の祖先によるインターセプトを禁止する（このフラグは次の ACTION_DOWN で自動解除される）。
   - ロック後に縦優位へ転じた場合（`|dy| >= |dx|`）はロックを解除し、`requestDisallowInterceptTouchEvent(false)` でフラグも戻して、追跡を打ち切る。
2. **MOVE 中の `rv.scrollState != IDLE` による追跡打ち切りを撤廃**する（ACTION_DOWN 時点で IDLE でない場合は追跡を開始しない、は維持）。56dp 到達時に `onInterceptTouchEvent` が true を返せば RecyclerView のスクロールはキャンセルされ、以降のイベントはリスナーの `onTouchEvent` に流れる前提で実装する。
3. **長押しタイムアウト**（`ViewConfiguration.getLongPressTimeout()`）を超えたら、56dp 到達前であれば追跡を打ち切る（カード長押し＝ピン留めと競合させない。現行チェックの維持）。
4. v1.24 の確定挙動は維持する：56dp 閾値、2:1 の方向比率、端カテゴリでもタッチを消費してカードのクリックを抑止すること、ACTION_UP でのタブ選択、複数指・ACTION_CANCEL での破棄。
5. 方向判定は可能な範囲で**純粋なステートマシン／関数に切り出して単体テスト可能にする**（入力：累積 dx/dy、slop、経過時間など。出力：状態遷移／ロック／打ち切り／インターセプト禁止要求など）。既存の `isCategorySwipe` / `swipeCategory` は維持してよい。

## 単体テスト（新規追加分）

少なくとも次の観点をカバーすること：

- 横優位でロックされる（縦ブレが slop 未満／横が 2 倍超）
- 下方向ブレが slop を超えても横優位ならロックされ、祖先インターセプト禁止が要求される
- 縦優位で追跡が打ち切られる
- ロック後に縦優位へ転じると解除される
- 長押しタイムアウト経過で打ち切られる
- 56dp 到達で宛先タブが決まる／端では宛先なし

既存テスト（55件）も含め全件成功させること。

## バージョン・ビルド・記録

- versionCode **26** / versionName **1.25** に上げる。
- `./gradlew --offline testDebugUnitTest assembleDebug --max-workers=2` を成功させ、`app/build/outputs/apk/debug/output-metadata.json` で版数を確認する。
- Black Shark `8b25cbb7` に `adb install -r` し、`dumpsys package` で versionCode 26 / versionName 1.25 を確認する。端末の回転設定（accelerometer_rotation / user_rotation）は変更しないこと。mock 環境（設定ファイル・adb reverse 等）は調整役が検証に使うため、作った場合はそのまま残し、結果ファイルに状態を書くこと。
- 結果を `V125-RESULT.md` に書く：変更ファイルと判定ロジックの説明、追加テストの内容と全テスト結果、ビルド成果物のパスと版数、端末に残した mock 環境の状態。
- 本番 KonomiTV／実サーバーには接続しない。GitHub リリース、Google ドライブ更新、出荷用コピー（release 差し替え・保全コピー）は行わない（調整役の担当）。
