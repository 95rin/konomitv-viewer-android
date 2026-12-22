package jp.qko.konomitvviewer

import org.junit.Assert.*
import org.junit.Test

class IptvRelayTest {
    @Test fun lookupAndMasterUseRecorderOriginWithRelayPort() {
        val relay = IptvRelay("https://[::1]:8931/base?discard=1#fragment", "a+b&=")
        val source = "channel?name=日本&value=+%20#end"
        val request = relay.lookup(source)
        assertEquals("original", relay.lookup(source, original = true).url.queryParameter("mode"))
        assertEquals("GET", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("::1", request.url.host)
        assertEquals(8932, request.url.port)
        assertEquals("/api/live/master", request.url.encodedPath)
        assertEquals(setOf("stream"), request.url.queryParameterNames)
        assertTrue(request.url.queryParameter("stream") == source)
        assertTrue(request.header("Authorization") == "Bearer a+b&=")
        val path = "/hls/example/master.m3u8"
        val master = relay.playable(path)
        assertEquals(request.url.host, master.host)
        assertEquals(8932, master.port)
        assertEquals(path, master.encodedPath)
        assertTrue(master.queryParameter("token") == "a+b&=")
        assertThrows(IllegalArgumentException::class.java) { relay.playable("//other.invalid/master.m3u8") }
    }

    @Test fun cellularLimitsDoNotChangeTheSelectedQuality() {
        val cycle = generateSequence(IptvQuality.AUTO) { it.next() }.take(7).toList()
        assertEquals(listOf("auto", "original", "1080", "720", "480", "360", "auto"), cycle.map { it.key })
        assertEquals(listOf(480, Int.MAX_VALUE, 480, 480, 480, 360, 480), cycle.map { it.effective(true).height })
        assertEquals(cycle, cycle.map { it.effective(false) })
        assertEquals(854, IptvQuality.AUTO.effective(true).width)
        assertEquals(1_000_000, IptvQuality.HD.effective(true).bitrate)
        assertEquals(Int.MAX_VALUE, IptvQuality.AUTO.effective(false).bitrate)
    }
}
