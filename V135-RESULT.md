# KonomiTV Viewer Android v1.35

## Changes

- `app/src/main/java/jp/qko/konomitvviewer/MainActivity.kt` lines 108–109 changed only the menu order values for MY_PAGE (3 → 4) and IPTV (4 → 3).
- `app/build.gradle.kts` lines 23–24 bumped versionCode from 35 to 36 and versionName from 1.34 to 1.35.

The resulting order is テレビ (0), 番組表 (1), 録画 (2), IPTV (3), マイページ (4). Labels, icons, IDs, the TV default and page behavior are unchanged.

## Order and index review

No positional bottom navigation assumptions found in app sources. MainActivity selects by itemId (line 111), focuses by findViewById (115–117), restores by selectedItemId (149–152), saves currentTab (201) and routes by ID (207–218). MY_PAGE remains ID 3 and IPTV remains ID 5 (273–275).

## Verification

`./gradlew --offline assembleDebug testDebugUnitTest` succeeded. The XML reports show 77 tests across 21 suites, 77 passed, 0 failed, 0 errors and 0 skipped.

Verified `app/build/outputs/apk/debug/output-metadata.json` against the requested values.

- applicationId `jp.qko.konomitvviewer`
- versionCode `36`
- versionName `1.35`
- APK `/home/muse/konomitv-viewer-android/app/build/outputs/apk/debug/app-debug.apk`
- Size 15157207 bytes
- SHA-256 `73673c9831091fefe21260407718a004d233185e4658ff2f1d770a9abfebd956`

No device installation, publishing or server work was performed.

## Source publication

Accumulated v1.34 + v1.35 source changes committed as 485f388 and pushed to origin main (95rin/konomitv-viewer-android); ls-remote verifies refs/heads/main = 485f388f785100d4bbefbc9cff23edebbc3fe2aa. The v1.35 tag can now point at the real source.
