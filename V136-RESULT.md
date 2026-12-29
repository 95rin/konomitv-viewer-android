# v1.36 IPTV 再生画面の没入表示

## 変更ファイルと内容

- `app/src/main/java/jp/qko/konomitvviewer/IptvPlaybackActivity.kt` — 起動時と構成変更時に呼ばれる `updateLayout()` で、WindowCompat のコントローラーを使い、横画面ではシステムバーを隠し、縦画面では表示する。横画面ではスワイプによる一時表示を許可する。
- `app/build.gradle.kts` — 依頼書の app/build.gradle に相当する Kotlin DSL ファイル。versionCode を 37、versionName を 1.36 に変更した。
- `V136-RESULT.md` — 依頼に基づき本結果書を追加した。

既存の縦画面判定、UI レイアウト、文言、再生経路、画質、中継／直の導出、設定キー、通信 API 呼び出しは変更していない。

## PiP との両立

既存のレイアウト処理後に inPip を確認し、PiP 中はシステムバーを操作しない。通常画面に復帰すると既存の PiP コールバックから updateLayout() が呼ばれ、復帰時の向きに合わせて再適用する。PiP を閉じた際の終了処理は維持した。

## 検証結果

- `./gradlew assembleDebug` 成功（2分16秒）。SDK XML のバージョンと変更対象外の非推奨 API に関する警告あり。
- `app/build/outputs/apk/debug/app-debug.apk` を生成。出力メタデータで 1.36（37）を確認した。
- `git diff --check -- app` 成功。

## 実機確認項目（未実施）

- [ ] Blackview Active 10 Pro で IPTV を横画面で起動したときと、縦から横に回転したときに、タスクバーとステータスバーが消える。
- [ ] 横画面で下端から上にスワイプするとバーが一時表示され、時間が経つと再び消える。
- [ ] 縦画面で起動したときと横から縦に戻したときにバーが表示される。
- [ ] PiP に入り、横画面と縦画面のそれぞれに復帰して、再生と操作が正常で、バーの表示が復帰時の向きに合う。PiP 中に端末を回転した場合も確認する。
