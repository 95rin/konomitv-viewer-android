# KonomiTV Viewer v1.34 — IPTV passthrough （オリジナル） + route selector

Project: ~/konomitv-viewer-android (Kotlin + Views, Media3/ExoPlayer). Current: 1.33 (34).
Server source (copy of the deployed winmax relay): server/iptv_relay.py in this repo.
Read V132-RESULT.md and V133-RESULT.md first for the existing relay/quality design.

TWO features in ONE version bump (1.34 / versionCode 35). Do not commit or push.
Never log or print the playlist URL, stream URLs, or the server token anywhere.

## Feature A — オリジナル (passthrough) quality

### App (IptvRelay.kt, IptvPlaybackActivity.kt, SettingsStore.kt)
1. IptvQuality: insert ORIGINAL between AUTO and FULL_HD so the cycle is
   自動 → オリジナル → 1080 → 720 → 480 → 360. key = "original",
   width/height/bitrate = Int.MAX_VALUE. Persisted values stay compatible
   (existing keys unchanged; default stays "auto").
2. IptvQuality.effective(cellular): ORIGINAL always returns itself — the
   cellular 480p cap must NOT apply to an explicit オリジナル choice.
   AUTO and the fixed tiers keep the v1.32 cap behaviour.
3. Quality button label for ORIGINAL must read 「画質 オリジナル」 (not the raw
   key), and the （上限480） annotation must never appear for it.
4. IptvRelay: lookup/master gain an `original: Boolean` parameter. When true,
   the /api/live/master request adds query parameter mode=original; when
   false the request is byte-identical to v1.33. playable() path validation
   is unchanged (server returns /hls/<key>/master.m3u8 as today).
   Error mapping unchanged except: on 502 in original mode the message is
   「映像の中継を開始できませんでした。」.
5. IptvPlaybackActivity playback start (relay route): pass
   original = (settings.iptvQuality == ORIGINAL) to the master lookup.
6. Quality button click during relay playback: if the click crosses the
   original boundary (old == ORIGINAL xor new == ORIGINAL), restart the
   relay flow — cancel the pending startup job, release the current player,
   re-run the master lookup with the new mode, start the player again (show
   the loading indicator as at startup). If it does not cross the boundary,
   keep today's behaviour (applyQuality() only).

### Server (server/iptv_relay.py)
Keep every existing endpoint and the transcoding ladder behaviour-compatible.
1. GET /api/live/master accepts an optional `mode` query parameter.
   mode=original → passthrough session. Absent or any other value → today's
   transcoding session.
2. Sessions are keyed by (stream hash, mode): the same stream may hold one
   transcoding and one passthrough session. MAX_SESSIONS (2) still applies
   across all sessions; eviction stays least-recently-accessed.
3. Passthrough session: NO ffmpeg process and NO ingest download loop.
   start() fetches the upstream playlist once (existing http_get):
   - If it is a master playlist (#EXT-X-STREAM-INF), select the variant with
     the highest BANDWIDTH (fallback: first variant) and remember its
     absolute URL plus BANDWIDTH/RESOLUTION when present.
   - If it is already a media playlist, use the stream URL itself.
   On fetch/parse failure raise (→ 502 as today). Set mode = 'original'.
4. master_playlist() for a passthrough session returns a single-variant
   master: the variant line points to `media.m3u8`; BANDWIDTH/RESOLUTION
   come from the upstream variant when known (fallback BANDWIDTH=2500000).
5. Serving a passthrough session under /hls/<key>/:
   - `media.m3u8`: fetch the CURRENT upstream media playlist on every
     request and rewrite it:
     * Every segment URI line → `seg_<h>.ts`, where <h> is a short stable
       hash of the absolute segment URL. Record name → absolute URL in a
       per-session proxy map. Prune map entries that have not appeared in
       the last few playlist generations (keep at most ~128 entries).
     * URI="..." attributes in #EXT-X-MAP and #EXT-X-KEY lines are rewritten
       through the same proxy map (name keeps a distinguishing prefix,
       e.g. `map_<h>` / `key_<h>`, with the original extension when simple).
     * All other lines pass through unchanged.
     * Upstream fetch failure here → 502.
   - Any fname present in the proxy map: fetch the bytes from the upstream
     URL on demand and serve them (content type: video/mp2t for segments,
     application/octet-stream for map/key). Keep a small in-memory cache
     (last ~16 fetched items) for repeat requests. Unknown name → 404.
     Upstream fetch failure → 502.
   - Passthrough playlist/segment requests update session.last_access
     (the existing /hls handler already does this — keep it working for the
     new routes).
6. Lifecycle: Session.alive() must return True for a healthy passthrough
   session (no procs, no error) so get_session's dead-check and the janitor
   treat it correctly; janitor reaps it on idle timeout as usual. stop()
   must work when there are no processes. The /api/live session listing
   already reports s.mode — passthrough sessions must report "original".
7. Python unit tests in server/test_relay_passthrough.py (stdlib unittest,
   fake http_get; no network): variant selection = highest bandwidth,
   media-playlist rewriting (segment names resolve through the proxy map,
   EXT-X-MAP/EXT-X-KEY URI rewriting, non-URI lines untouched),
   passthrough master playlist shape, and (stream, mode) session keying
   (same stream in both modes = two sessions). Run them and make them pass.

## Feature B — 直 / 中継 route selector (live viewing only)

1. SettingsStore: new persisted key `iptv_route` with values "relay" |
   "direct". Resolution rule (put it in a pure, JVM-testable policy object,
   e.g. IptvRoutePolicy, and have SettingsStore delegate to it):
   - stored value wins;
   - no stored value → "relay" when the server is configured
     (iptv_server_url and iptv_server_token both non-blank), else "direct".
   Playback decision (also in the policy object):
   - route relay + server configured → RELAY
   - route relay + server NOT configured → UNCONFIGURED (error behaviour)
   - route direct → DIRECT (regardless of server configuration)
2. IptvPage.kt (IPTV channel list): add a 直 / 中継 selector near the
   existing top controls （更新 / IPTV録画 / 録画予約）. Tapping persists the
   choice immediately. If the user selects 中継 while the server is not
   configured, show the app's existing サーバー未設定 behaviour (same
   message mechanism used elsewhere on that screen / ServerFeatureDialogs);
   never silently switch the persisted choice to direct.
3. IptvPlaybackActivity live playback honours the route:
   - DIRECT: play the channel's original stream URL directly (existing
     non-relay startPlayer path). No relay request at all. The quality
     button is not shown in this mode.
   - RELAY + configured: today's server-mode flow, including the quality
     cycle and Feature A's オリジナル.
   - RELAY + not configured: show the サーバー未設定 error on the player
     (custom error message, no playback) — never fall back to direct.
   - Recording / reservation behaviour is untouched: it keeps following the
     separate iptv_rec_target setting exactly as in v1.33. Local-file and
     server-file playback are untouched.
   Note: today `relayEnabled` also depends on iptvRecTarget == "server";
   decouple live viewing from the recording-target setting — live viewing
   follows iptv_route only.
4. Unit tests for the route policy: default resolution both ways, stored
   value wins, playback decision matrix (route × configured), persistence
   mapping in SettingsStore if feasible on the JVM (otherwise cover the
   policy object thoroughly).

## Wrap-up
- Bump versionName to 1.34 and versionCode to 35.
- Run ./gradlew --offline assembleDebug testDebugUnitTest — ALL tests must
  pass (74 existing + new). Run the python tests too.
- Write V134-RESULT.md in the repo root: design of both features (how
  passthrough is requested and served, how the route decision flows),
  test results, and caveats. Leave two clearly-marked sections empty for
  the deploy/device verification to be appended later:
  "## Server deployment" and "## Device verification".
- Do NOT touch: DESIGN.md, recorder/ (EPG worker), iptv_recorder_winmax.py,
  any production KonomiTV/EDCB state. Do not commit or push.
