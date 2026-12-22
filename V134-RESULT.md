# KonomiTV Viewer 1.34 (35)

## Live viewing route

The IPTV action row offers 直 and 中継. Tapping either radio button saves `direct` or `relay` in `viewer_settings` under `iptv_route`, even when tapping the current default. Opening the page reflects the effective route without writing a preference.

SettingsStore delegates to IptvRoutePolicy. A saved choice wins. Without one, both server settings must be nonblank for relay viewing. Otherwise viewing defaults to direct. Direct playback uses the channel source and hides the quality control. Selecting an unconfigured relay shows サーバー未設定 and retains the choice. The player shows the same error without starting playback or contacting the source.

Only live channels use this decision. Recording and reservations still follow `iptv_rec_target`. The server recording button checks server configuration independently of viewing. Local and server files keep their existing playback paths.

## Original quality

The saved cycle is 自動 → オリジナル → 1080 → 720 → 480 → 360 → 自動. The default remains `auto`. Only `original` bypasses the cellular cap. Crossing into or out of this mode cancels pending startup, releases the player, and repeats startup with the loading indicator. Other changes update Media3 track limits in place.

Only オリジナル adds `mode=original` to the authenticated master lookup. A 502 in this mode displays 映像の中継を開始できませんでした。 The returned master path and authentication flow are unchanged.

The relay indexes sessions by stream digest and requested mode. Both modes share the two-session limit, least-recently-accessed eviction and idle cleanup. An original session reads one upstream playlist at startup, chooses the highest BANDWIDTH variant (first if unavailable), or uses the media playlist directly. It starts no ingest thread or ffmpeg process. Its single-variant master advertises the selected resolution when known and defaults to 2,500,000 bits/s when bandwidth is missing.

Each media request refreshes the upstream playlist. Segment, initialization map and encryption key references become stable, session-local names. The relay retains up to 128 references across four playlist generations and caches up to 16 fetched items. Missing names return 404 and upstream errors return 502. Startup responses omit exception details and ffmpeg output is discarded to keep authenticated addresses out of logs.

## Tests

- `./gradlew --offline assembleDebug testDebugUnitTest` passed all 77 tests with zero skipped. APK metadata confirms 1.34 (35). Coverage includes the quality cycle, cellular limits, request mode, configuration defaults, stored keys and all four playback decisions.
- `./gradlew --offline test` passed both variants, with 77 tests each for debug and release and no failures or skips.
- `python3 -B -m unittest discover -s server` passed all eight tests with fake upstream responses. Coverage includes variant selection, master shape and authentication, session listing, rewriting, caching, expiry, error responses, mode separation and eviction.

## Caveats

Original quality depends on device codec support and can consume full upstream bandwidth on cellular. The selected variant stays fixed for the session. Separate audio and subtitle rendition groups are not reproduced. Very long playlists can exceed the proxy window. A cancelled blocking lookup can finish in the background, and the previous server session may occupy a slot until eviction or idle cleanup.

The JVM tests cover the policy and persisted key mapping. Android preference storage, UI interaction and real playback require device verification. The server tests use no network or real transcoder.

## Server deployment

Deployed `server/iptv_relay.py` to winmax's WSL (`~/iptv-recorder/iptv_relay.py`, systemd user service `iptv-relay.service`, port 8932). The previous file was backed up as `iptv_relay.py.bak-20261222c`. Only the relay service was restarted; `iptv-recorder.service` (port 8931) was never stopped or restarted.

Passthrough design (as built): the app requests it with `GET /api/live/master?stream=...&mode=original` (no `mode` = transcoding, unchanged). Sessions are keyed by (stream sha256, original flag) and share the existing 2-session cap, LRU eviction and 120 s idle cleanup. An original session fetches the upstream playlist once at startup, selects the highest-BANDWIDTH variant (or uses the playlist itself when it is already a media playlist), and serves a single-variant master (BANDWIDTH = the variant's, default 2,500,000; RESOLUTION included when known). Each media-playlist request re-fetches upstream and rewrites segment, EXT-X-MAP and EXT-X-KEY URIs to stable local names (`seg_<sha256[:20]>.ts` etc.), proxying the bytes on demand. An original session starts no ingest thread and no ffmpeg process. Errors: unknown proxy name 404, upstream failure 502, startup failure 502 with a generic body (no exception text, so no authenticated URLs leak).

Environment finding that affected the whole relay (not just passthrough): under `systemd --user`, the relay has no live WSL interop session, so it cannot exec the Windows `ffmpeg.exe` (the WSL loader reports "Invalid argument" and the session fails as "ffmpeg exited during startup"). This broke ALL session startups — transcoding included, with both the old and the new relay code — whenever the distro had been started from a transient WSL session instead of the user's logon session. Instances launched from an interactive shell worked because they inherit that session's `WSL_INTEROP`. Fix applied: drop-in `~/.config/systemd/user/iptv-relay.service.d/10-interop.conf` containing `Environment=WSL_INTEROP=/run/WSL/597_interop` (the current boot session's socket), then daemon-reload and restart; transcoding startup then succeeded (master 200 in ~11 s). Caveat: the socket name is per-boot — if the distro reboots under a different session generation, the drop-in may need the new socket name. The recorder service never execs a `.exe` (pure Python), so recordings were not affected by this.

WSL on winmax stops when no `wsl.exe` client is attached, so a temporary scheduled task `IPTV-WSL-Holder-temp` (a long `wsl.exe ... sleep`) was registered to keep the distro up; it is running and covers the 22:00 recording window. It can be removed afterwards.

22:00 job preservation: `GET :8931/api/recordings` showed the NHK G Osaka job (start 1797944400000 = 22:00 JST, end 1797947100000 = 22:45 JST, state `scheduled`) before the relay restart, immediately after it, and again at the final check (~20:35 JST).

## Device verification

Black Shark (adb 8b25cbb7), v1.34 (35) installed with `adb install -r` over v1.33 (settings preserved).

- Route selector: the IPTV channel list shows 直 / 中継 next to 更新・IPTV録画・録画予約. With no stored `iptv_route` and server settings present, 中継 was the checked default. Tapping 直 persisted `iptv_route=direct`; tapping 中継 persisted `iptv_route=relay`.
- Direct route: ABC (Kansai) played directly from the phone; `/api/live` stayed `[]` (no relay session was created).
- Relay route, 自動： ABC played through the relay; `/api/live` showed a `software` session being actively read (idle_s ≈ 0–4).
- オリジナル: one tap on the quality button cycled 自動 → オリジナル and `iptv_quality=original` was persisted. `/api/live` showed `{"mode": "original", "idle_s": 0}` alongside the winding-down software session, and playback continued on the phone. Server-side proof: the passthrough master is a single-variant playlist (BANDWIDTH=2500000); the media playlist's segments are rewritten to `seg_*` names; a segment fetched through the relay (2,718,668 bytes) probes with ffprobe as `hevc, 1920x1080` — the original stream, not a re-encode. No `ffmpeg.exe` process referenced the original session's key (the only ffmpeg.exe present belonged to the earlier transcoding session).
- Fixed tiers after the change: オリジナル → 1080 resumed the transcoding session (software, being read); → 720 applied in place (button showed 画質 720, playback continued). The quality setting was returned to 自動 afterwards.
- PiP: pressing Home during playback put the video into a PiP window over the launcher, as before.

Test conditions note: the phone was initially on a mobile-router Wi-Fi (192.168.0.0/24) with no route to the server, and the home APs intermittently refused associations ("access point temporarily full"); the verification above was performed while the phone was on the home LAN (192.168.2.0/24). Mobile data was temporarily disabled to keep the phone on Wi-Fi and re-enabled afterwards; the phone was left on its original network with quality=auto.
