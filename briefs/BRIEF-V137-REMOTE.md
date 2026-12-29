# BRIEF V137-REMOTE: リモコン専用キー対応＋長押しメニューのリモコン操作

## 目的
KonomiTV Viewer for Android v1.37（BRIEF-V137-BACKEXIT の続き、同一バージョン）への追加実装。ユーザー指示（2026-12-29）。

前提: Active 10 Pro 側のキーレイアウト（Vendor_2717_Product_32b9.kl）で、リモコンの特殊ボタンは以下の Android キーコードで届く。
- CH LIST ボタン → KEYCODE_GUIDE
- INPUT ボタン → KEYCODE_INFO
- TTX ボタン → KEYCODE_TV_INPUT
- SETTINGS ボタン → KEYCODE_SETTINGS
- m ボタン → KEYCODE_MENU

## 要件
1. **KEYCODE_GUIDE → 番組表**: どのタブにいても番組表タブへ切り替える。
2. **KEYCODE_INFO → 現在の番組情報**: テレビ（ライブ）画面では、現在視聴中のチャンネルの番組情報パネルを表示する（もう一度押したら閉じるトグルが望ましい）。録画タブでは、フォーカス中の録画の番組情報を表示する（既存の情報表示の仕組みがあればそれを使う）。
3. **KEYCODE_TV_INPUT → IPTV**: どのタブにいても IPTV タブへ切り替える。
4. **長押しメニューのリモコン操作**: 録画一覧などで長押し（決定キー長押し含む）で出るコンテキストメニュー（例: 「複数選択」「削除」のポップアップ）が、十字キー上下で項目移動、決定で選択、戻るで閉じる、というリモコン操作で完結すること。現状はメニューが出てもリモコンで選べない。実装方式（PopupWindow / Compose Popup / Dialog 等）は現行コードに合わせてよいが、メニュー表示時に最初の項目へフォーカスが移ること。
5. KEYCODE_MENU でも、フォーカス中の項目のコンテキストメニューを開けるようにする（長押しの代替）。

## 制約
- 対象は MainActivity とその配下のタブ画面、および既存のコンテキストメニューの実装箇所。再生経路・通信・設定キー・API には触らない。
- バージョンは 1.37 (38) のまま（BACKEXIT 便で bump 済みなら変更しない）。
- assembleDebug が通ること。

## 成果物
- 変更したソース（muse-1 の ~/konomitv-viewer-android）
- 結果書 V137-REMOTE-RESULT.md（変更ファイル、実装方式、未対応があれば明記）をプロジェクト直下に置く。
