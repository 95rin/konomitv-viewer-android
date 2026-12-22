# IPTV 1.32 (33)

Server recording is the default when no target is stored. Existing choices are preserved. Missing server URL or token leaves live viewing direct. Record and reservation actions show サーバー未設定 without starting local recording. Explicit local mode, the recording services, and playback of saved files retain their existing paths.

## Live relay

Configured server mode uses the recorder scheme and host with port 8932. A background GET to `/api/live/master` sends the original channel address as the encoded stream parameter and authenticates with a bearer header. A spinner covers startup. The returned master path stays on that origin. OkHttp adds the encoded token query to the master request while Media3 sees an unsigned master address. Child requests follow the playlist as supplied by the relay. Recording continues to use the original channel source.

The lookup allows 45 seconds for a read and refuses redirects. Authentication, bad channel information, and transcoder startup failures have separate Japanese messages. Other failures use generic messages. No relay failure retries the direct source. Stopping the activity cancels pending playback startup, though a blocking HTTP call may finish in the background. Media3 logging is disabled process-wide during live IPTV playback and restored on player release to protect signed playlist diagnostics.

## Quality and PiP

The relay control cycles 自動 → 1080 → 720 → 480 → 360 and saves the choice in `viewer_settings` under `iptv_quality` (default `auto`). Manual choices set upper bounds on video dimensions and bitrate. Adaptive playback may select lower renditions. On cellular without Wi-Fi, automatic and higher choices use 854 × 480 and 1 Mbps. The 360 choice stays lower. Default network changes reapply the saved choice, so Wi-Fi removes the cellular limit and automatic mode clears both limits. Buffered segments may delay visible changes.

PiP keeps the same player and network observer. The quality and recording buttons hide in PiP. Direct playback and recordings have no relay controls.

## Verification

`./gradlew --offline assembleDebug testDebugUnitTest` succeeded. All 73 tests passed with zero skipped. New tests cover request encoding, IPv6 host and port handling, master path validation, quality cycling and cellular limits. Debug output metadata confirms 1.32 (33). Live relay startup, rendition switching, network handoff and PiP were not tested on a device.
