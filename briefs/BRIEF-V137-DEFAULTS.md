# BRIEF V137-DEFAULTS: 字幕・実況のデフォルトをオフに

## 目的
KonomiTV Viewer for Android v1.37（同一バージョン）への小修正。ユーザー指示（2026-12-29）:「字幕と実況はデフォはオフで」。

## 現状（確認済み）
`PlaybackActivity.kt` で字幕・実況の初期値がオンになっている。
- 156-157行: `private var captionsEnabled = true` / `private var commentsEnabled = true`
- 268-269行: `savedInstanceState?.getBoolean("captions", true) ?: true` / `("comments", true) ?: true`
- `PlaybackOverlay.kt` 31行: `var commentsEnabled = true`（Activity から上書きされるが初期値も合わせておく）

## 要件
1. 上記の初期値・デフォルト値をすべて `false` に変更する（字幕オフ・実況オフが初期状態）。
2. 再生画面の「字幕」「実況」スイッチでオンにできる従来の動作はそのまま維持する（セッション中の切り替え・状態復元も従来どおり）。
3. 永続化は追加しない（現状セッション限り。デフォルト変更のみ）。

## 制約
- 変更は上記2ファイルの該当箇所のみ。バージョンは 1.37 (38) のまま。
- assembleDebug が通ること。

## 成果物
- 変更したソース（muse-1 の ~/konomitv-viewer-android）
- 結果書 V137-DEFAULTS-RESULT.md（変更箇所の列挙）をプロジェクト直下に置く。
