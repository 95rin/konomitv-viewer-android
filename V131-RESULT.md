# IPTV Picture-in-Picture · 1.31 (32)

IptvPlaybackActivity now declares PiP support and handles the same configuration changes as PlaybackActivity. Rotation updates the portrait layout without restarting playback. IPTV keeps its own player and does not use PlaybackSessions.

- On API 31 and later, Android handles automatic PiP entry when the user goes Home. Media3 events refresh the auto-entry flag and the system play/pause action.
- On API 26–30, onUserLeaveHint requests PiP directly under the same playback conditions.
- As in the main player, buffering with playWhenReady enabled counts as playing. Paused, idle and ended playback do not trigger entry. Android must support and allow PiP.
- The window uses the video size adjusted for pixel aspect ratio, defaults to 16:9 and clamps to the range from 1/2.39 to 2.39.
- PiP hides the programme panel, Media3 controls and recording button. Only the video stage remains, with play/pause available through Android. Expanding restores controls and shows programme information in portrait when available.
- Closing PiP while the activity is stopped releases the player and finishes the activity. Cleanup is safe if onStop has already released it. Local recording services and server jobs continue independently.

## Verification

Device checks remain for Home entry, play/pause, expansion in both orientations, and dismissal during recording.

`./gradlew --offline assembleDebug testDebugUnitTest` succeeded. All 71 unit tests passed.
