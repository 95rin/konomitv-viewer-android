package jp.qko.konomitvviewer

import fi.iki.elonen.NanoHTTPD
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger

class IptvStreamTest {
    @Test(timeout = 10000)
    fun playlistHeadersAndIndependentDownloads() {
        val polls = AtomicInteger()
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                if (session.headers["user-agent"] != "Mozilla/5.0") {
                    return newFixedLengthResponse(Response.Status.FORBIDDEN, "text/plain", "")
                }
                return newFixedLengthResponse(when (session.uri) {
                    "/url-tvg", "/x-tvg-url" -> "#EXTM3U ${session.uri.drop(1)}=\"/guide.xml\""
                    "/master.m3u8" -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=10\nfeed/live.m3u8"
                    "/feed/live.m3u8" -> if (polls.incrementAndGet() == 1)
                        "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:1\na.ts\nb.ts"
                    else "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:2\nb.ts\nc.ts\n#EXT-X-ENDLIST"
                    "/feed/a.ts" -> "A"
                    "/feed/b.ts" -> "B"
                    "/feed/c.ts" -> "C"
                    "/direct" -> "TS"
                    else -> "unexpected"
                })
            }
        }
        server.start()
        try {
            val root = "http://127.0.0.1:${server.listeningPort}"
            for (header in listOf("url-tvg", "x-tvg-url")) {
                assertEquals("$root/guide.xml", IptvPlaylist.fetch("$root/$header").guide)
            }
            fun recorded(path: String) = ByteArrayOutputStream().also {
                IptvStream().write("$root/$path", it)
            }.toString("UTF-8")
            assertEquals("ABC", recorded("master.m3u8?test=yes"))
            assertEquals(2, polls.get())
            assertEquals("TS", recorded("direct"))
        } finally {
            server.stop()
        }
    }
}
