package jp.qko.konomitvviewer

import jp.qko.konomitvviewer.IptvRoutePolicy.Playback
import org.junit.Assert.*
import org.junit.Test

class IptvRoutePolicyTest {
    @Test fun defaultsRequireBothSettings() = with(IptvRoutePolicy) {
        assertFalse(configured(" ", "x"))
        assertFalse(configured("x", " "))
        assertTrue(configured("x", "x"))
        assertEquals(IptvRoute.DIRECT, resolve(null, false))
        assertEquals(IptvRoute.RELAY, resolve(null, true))
    }

    @Test fun storedRoutesOverrideDefaults() = with(IptvRoutePolicy) {
        for (configured in listOf(true, false)) {
            assertEquals(IptvRoute.DIRECT, resolve("direct", configured))
            assertEquals(IptvRoute.RELAY, resolve("relay", configured))
        }
    }

    @Test fun playbackMatrix() = with(IptvRoutePolicy) {
        assertEquals(Playback.DIRECT, playback(IptvRoute.DIRECT, false))
        assertEquals(Playback.DIRECT, playback(IptvRoute.DIRECT, true))
        assertEquals(Playback.RELAY, playback(IptvRoute.RELAY, true))
        assertEquals(Playback.UNCONFIGURED, playback(IptvRoute.RELAY, false))
    }
}
