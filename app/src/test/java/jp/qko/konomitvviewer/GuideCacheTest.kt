package jp.qko.konomitvviewer

import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.kxml2.io.KXmlParser

class GuideCacheTest {
    @Test fun relayMatrix() {
        val xml = """<tv><channel id="a"><display-name>A</display-name></channel>
            <programme channel="a" start="20261222130000 +0900" stop="20261222140000 +0900">
            <title>News</title></programme></tv>""".toByteArray()
        val tag = MessageDigest.getInstance("SHA-256").digest(xml)
            .joinToString("", "\"", "\"") { "%02x".format(it) }
        val zipped = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(xml) } }.toByteArray()
        var status = 200
        var body = zipped
        var direct = 0
        var calls = 0
        var validator: String? = null
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                if (session.uri == "/direct") {
                    direct++
                    return newFixedLengthResponse(Response.Status.OK, "text/xml", xml.inputStream(), xml.size.toLong())
                }
                calls++
                validator = session.headers["if-none-match"]
                if (session.headers["authorization"] != "Bearer test") status = 401
                val payload = if (status == 200) body else byteArrayOf()
                return newFixedLengthResponse(Response.Status.lookup(status), "application/gzip",
                    payload.inputStream(), payload.size.toLong()).apply {
                    addHeader("ETag", tag)
                    addHeader("Location", "/direct")
                }
            }
        }
        server.start()
        val base = "http://127.0.0.1:${server.listeningPort}"
        val dir = Files.createTempDirectory("guide").toFile()
        var now = System.currentTimeMillis()
        fun cache(id: Int) = GuideCache(dir, "$base/direct?$id", { KXmlParser() }, { now })
        try {
            val first = cache(0).refresh(base, "test", false)
            assertNull(validator)
            now += IptvGuide.TTL + 10000
            status = 304
            assertEquals(first.programmes, cache(0).refresh(base, "test", false).programmes)
            assertEquals(tag, validator)
            assertEquals(now, cache(0).run { read(); checked })
            dir.listFiles()!!.single { it.extension == "json" }.writeText("{")
            status = 200
            cache(0).refresh(base, "test", false)
            assertNull(validator)
            for (code in listOf(401, 404, 503, 302, 200)) {
                val c = cache(code)
                status = 200
                body = zipped
                c.refresh(base, "test", false)
                now += IptvGuide.TTL + 10000
                status = code
                body = zipped.copyOf(zipped.size - 5)
                repeat(2) {
                    assertEquals(guideError(code), assertThrows(IllegalStateException::class.java) {
                        c.refresh(base, "test", false)
                    }.message)
                    assertEquals(first.programmes, c.read()!!.programmes)
                }
            }
            assertEquals(13, calls)
            assertEquals(0, direct)
            for (code in listOf(401, 404, 503, 302, 200)) {
                status = code
                val missing = cache(-code)
                assertEquals(guideError(code), assertThrows(IllegalStateException::class.java) {
                    missing.refresh(base, "test", false)
                }.message)
                assertNull(missing.read())
                assertNull(validator)
                assertEquals(0, direct)
            }
            val empty = cache(-503)
            assertEquals(first.programmes, empty.refresh(base, "test", true).programmes)
            assertEquals(first.programmes, cache(100).refresh("", "", false).programmes)
            assertEquals(2, direct)
            server.stop()
            now += IptvGuide.TTL + 10000
            for (id in listOf(0, 101)) {
                val c = cache(id)
                assertEquals(guideError(0), assertThrows(IllegalStateException::class.java) {
                    c.refresh(base, "test", false)
                }.message)
                assertEquals(if (id == 0) first.programmes else null, c.read()?.programmes)
            }
        } finally {
            server.stop()
            dir.deleteRecursively()
        }
    }
}
