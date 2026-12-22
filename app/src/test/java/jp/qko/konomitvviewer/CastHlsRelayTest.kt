package jp.qko.konomitvviewer

import fi.iki.elonen.NanoHTTPD
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class CastHlsRelayTest {
    @Test
    fun rewritesPlaylistAndKeepsCredentialsOnUpstream() {
        val receiver = InetAddress.getByName("127.0.0.1")
        val server = object : NanoHTTPD("127.0.0.1", 0) {
            override fun serve(session: IHTTPSession): Response {
                if (session.uri == "/playlist") {
                    val playlist = "#EXTM3U\n#EXT-X-MAP:URI=\"init?token=fixture\"\nsegment?token=fixture\n"
                    return newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl", playlist)
                }
                val authorized = session.headers["authorization"] == "Bearer fixture" &&
                    session.queryParameterString == "token=fixture" && session.headers["range"] == "bytes=0-2"
                return newFixedLengthResponse(
                    if (authorized) Response.Status.PARTIAL_CONTENT else Response.Status.FORBIDDEN,
                    "video/mp2t",
                    "abc",
                ).apply { addHeader("Content-Range", "bytes 0-2/6") }
            }
        }
        server.start()
        val upstream = "http://127.0.0.1:${server.listeningPort}"
        try {
            CastHlsRelay(
                receiver, "$upstream/playlist".toHttpUrl(),
                mapOf("Authorization" to "Bearer fixture"), live = false, bindAddress = "127.0.0.1",
            ).use { relay ->
                val endpoint = relay.open().toHttpUrl()
                val client = OkHttpClient()
                val playlist = client.newCall(Request.Builder().url(endpoint).build()).execute().use {
                    assertEquals(200, it.code)
                    assertEquals("*", it.header("Access-Control-Allow-Origin"))
                    requireNotNull(it.body).string()
                }
                assertFalse(playlist.contains("fixture"))
                assertTrue(playlist.contains("#EXT-X-MAP:URI=\"/"))
                val segment = requireNotNull(endpoint.resolve(playlist.lineSequence().last { it.startsWith("/") }))
                val request = Request.Builder().url(segment).header("Range", "bytes=0-2").build()
                client.newCall(request).execute().use {
                    assertEquals(206, it.code)
                    assertEquals("bytes 0-2/6", it.header("Content-Range"))
                    assertEquals("abc", requireNotNull(it.body).string())
                }
            }
        } finally {
            server.stop()
        }
    }
}
