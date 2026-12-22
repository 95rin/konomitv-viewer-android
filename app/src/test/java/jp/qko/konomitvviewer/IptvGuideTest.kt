package jp.qko.konomitvviewer

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.time.Instant

class IptvGuideTest {
    @Test fun parsesOffsetsTextAndChronologicalOrder() {
        val xml = """
            <tv>
              <channel id="a"><display-name>A &amp; B</display-name></channel>
              <programme channel="a" start="20261222130000 +0900" stop="20261222140000 +0900">
                <title>Later</title>
              </programme>
              <programme channel="a" start="20261222120000 +0900" stop="20261221230000 -0500">
                <title>News</title><desc><![CDATA[<details>]]></desc>
              </programme>
              <programme channel="a" start="bad"><title>Ignore</title></programme>
              <programme channel="b" start="20261222030000 +0000" stop="20261222040000 +0000">
                <title>Other</title>
              </programme>
            </tv>
        """.trimIndent()
        val guide = IptvGuide.parse(KXmlParser().apply { setInput(xml.reader()) })
        assertEquals("A & B", guide.names["a"])
        val rows = guide.programmes.getValue("a")
        assertEquals(listOf("News", "Later"), rows.map { it.title })
        assertEquals(Instant.parse("2026-12-22T03:00:00Z").toEpochMilli(), rows.first().start)
        assertEquals(Instant.parse("2026-12-22T04:00:00Z").toEpochMilli(), rows.first().end)
        assertEquals("<details>", rows.first().description)
        assertEquals("", rows.last().description)
        assertEquals("Other", guide.programmes.getValue("b").single().title)
    }

    private val base = "https://example.org/live/index.m3u8".toHttpUrl()

    @Test fun firstVariantOnly() {
        val window = HlsWindow(base, """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1000
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000
            high/index.m3u8
        """)
        assertEquals(base.resolve("low/index.m3u8"), window.variant)
        assertTrue(window.segments.isEmpty())
    }

    @Test fun orderedSegmentsAndSequence() {
        val window = HlsWindow(base, """
            #EXTM3U
            #EXT-X-MEDIA-SEQUENCE:4294967296
            #EXT-X-TARGETDURATION:6
            #EXTINF:6,
            ../a.ts?q=1
            #EXT-X-DISCONTINUITY
            #EXTINF:6,
            /b.ts
            #EXTINF:5,
            https://cdn.example.org/c.ts
            #EXT-X-ENDLIST
        """)
        assertEquals(4294967296L, window.sequence)
        assertEquals(3000L, window.pollMillis)
        assertTrue(window.ended)
        assertEquals(listOf("https://example.org/a.ts?q=1", "https://example.org/b.ts",
            "https://cdn.example.org/c.ts"), window.segments.map { it.toString() })
    }
}
