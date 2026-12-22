# KonomiTV Viewer 1.30 (31)

The IPTV settings now offer 端末 (default) and サーバー. Save the recording target, recorder base URL and token with the existing IPTV save button. Both the playlist and token fields are masked.

Server mode sends recording requests to the companion service. Programme details use the EPG start and end times. Live playback starts at the current time and uses the programme end if still in the future, otherwise the recording runs until stopped. The playback button remembers the job ID and verifies it against the server on opening and after actions.

IPTV録画 lists active, scheduled and completed jobs. Select a row to stop, cancel, play or delete as appropriate. 録画予約 shows scheduled jobs only. Server failures display a Japanese error without exposing request details. Switching targets does not migrate or cancel existing jobs. Local recording, playlist parsing, filtering and EPG ingestion are unchanged.

## Verification

- `./gradlew --offline assembleDebug` succeeded. The final `./gradlew --offline assembleDebug testDebugUnitTest` run also succeeded with 71 tests, 0 failures, 0 errors and 0 skipped. APK metadata confirms version 1.30 (31).
- Debug APK at `app/build/outputs/apk/debug/app-debug.apk`.
- Added JVM tests for reservation matching, file URL encoding and missing configuration.

## Caveats

- No live companion server or device playback test was performed. Confirm scheduling, background completion, playback after activity recreation and TS seeking with the deployed service.
- Programme matching uses channel name, title and start time. Renamed channels or revised guide data can prevent a match. The recordings list still acts on job IDs. Programme details cache job state for up to three seconds.
- The token is stored in app-private viewer_settings preferences. File requests use query authentication as required by the service. Use a trusted connection and keep query strings out of server access logs.
