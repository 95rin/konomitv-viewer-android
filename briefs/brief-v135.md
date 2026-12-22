# Brief: v1.35 — bottom navigation order swap (マイページ rightmost)

Project: ~/konomitv-viewer-android (KonomiTV Viewer for Android, jp.qko.konomitvviewer)
Current: versionCode 35 / versionName "1.34". Target: versionCode 36 / versionName "1.35".

## Change (surgical, nothing else)

In `app/src/main/java/jp/qko/konomitvviewer/MainActivity.kt`, the BottomNavigationView menu is built with explicit order values:

```kotlin
menu.add(0, TV, 0, "テレビ")...
menu.add(0, TIMETABLE, 1, "番組表")...
menu.add(0, RECORDINGS, 2, "録画")...
menu.add(0, MY_PAGE, 3, "マイページ")...
menu.add(0, IPTV, 4, "IPTV")...
```

Swap ONLY the order values of MY_PAGE and IPTV so the visible order becomes:
テレビ(0), 番組表(1), 録画(2), IPTV(3), マイページ(4)

- Do NOT change the item ID constants (MY_PAGE = 3, IPTV = 5, etc.), icons, labels, the default tab, or any page behavior.
- Selection and restore are ID-based (`navigation.selectedItemId = restoredTab`, `findViewById(ID)` focus hooks) — confirm no other code assumes positional menu order/index; if you find any, report it in the result instead of silently changing behavior.

In `app/build.gradle.kts`: versionCode 35 → 36, versionName "1.34" → "1.35".

## Build & test

- `./gradlew --offline assembleDebug testDebugUnitTest` — the full unit test suite must pass.
- Confirm `app/build/outputs/apk/debug/output-metadata.json` shows applicationId jp.qko.konomitvviewer, versionCode 36, versionName "1.35".
- Do NOT install on any device, publish, or touch any server. Device verification is done separately.

## Deliverable

Write `V135-RESULT.md` in the project root: what changed (files/lines), the order/index assumption check outcome, test results (counts), output-metadata values, final APK path, size in bytes, and SHA-256.
