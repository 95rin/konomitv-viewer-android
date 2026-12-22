# IPTV 1.33 (34) XMLTV relay

## Gate and deployed endpoint

Black Shark had 1.32 installed before testing. The configured winmax recorder already served authenticated XMLTV when checked. Three real transfers from the phone on home Wi-Fi returned HTTP 200 and 2,078,811 bytes each in 0.488308, 0.363526 and 0.669331 seconds. Median 0.488308 seconds selects A, the full gzip. The 12,229,200 expanded bytes matched the ETag SHA-256 and a fresh direct XMLTV download. Missing credentials returned 401. A matching validator returned 304 with the same tag and no body.

The existing winmax endpoint predates this work. SSH access to WSL was unavailable. I did not replace or restart that daemon. Its internal refresh, SSRF and resource controls are unverified. The recorder API showed one scheduled job at 22:00 JST. No recording writes were issued.

## Recorder source

`recorder/epg.py` implements the worker and handler. `recorder/daemon.patch` integrates them with the available recorder source and passed a dry run against that copy. Verify the patch against the live WSL version before applying. The worker expects playlist.url next to the module and atomically publishes a private snapshot containing metadata followed by gzip. Only the gzip portion is served. HTTP requests never trigger upstream work.

`python3 -B -m unittest discover -s recorder` passed four tests for redirect revalidation, address and size limits, bad input, repeated count drops, cache retention, bearer authentication, unavailable response, gzip, conditional GET and staleness. An isolated worker run using the real playlist validated 103 channels and 33,508 programmes. No service was exposed by this check.

## Android

Both server settings enable bearer-authenticated EPG independent of recording target. The relay client refuses redirects, uses 10 s connect, 30 s read and 10 min call limits, and verifies expanded SHA-256 before replacing the guide. The existing JSON and URL-derived filename are preserved. A separate sidecar binds the validator to a digest of the saved JSON and tracks successful checks separately from upstream update time. The UI retains old programmes on failure. Only a user action can request direct XMLTV with a configured server.

## Black Shark verification

Installed the debug APK over 1.32 after checking the live endpoint. Before each run the guide and any validator were moved out of the cache lookup path. No guide was seeded. Starting from the IPTV tap, Android UI Automator first observed now/next rows at 7.470, 7.186 and 7.186 seconds. The median upper bound including polling was 7.186 seconds. The UI showed the server update time of 14:26 JST. The final 7,178,809-byte JSON and validator were written by the app. The previous 1.32 cache remains separately backed up in the app cache directory.

Compared the final phone JSON to a separate direct XMLTV download at the same instant. Current and next titles, starts and ends matched for all eight Kansai IDs (gx02, kbs, gx03, gx01, gx06, gx07, gx05, gx04). The recorder API still listed the same scheduled time after testing. No recording was in progress during the tests, so concurrent recording performance remains unmeasured.

## Build and failure tests

`./gradlew --offline assembleDebug testDebugUnitTest` passed all 74 tests. The local HTTP fixture exercised 401, 404, 503, redirects, truncated gzip and an unreachable server with and without a cache. Previously saved programmes remained readable. The test also verified retry suppression, a clean 304, withholding the validator after JSON corruption, explicit direct recovery and the unconfigured direct route. Failures were simulated off-device to avoid disrupting winmax. The Japanese error screens were not individually exercised on Black Shark.
