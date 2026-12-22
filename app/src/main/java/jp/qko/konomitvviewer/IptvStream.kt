package jp.qko.konomitvviewer

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import java.io.OutputStream

internal class HlsWindow(base: HttpUrl, text: String) {
    val segments = mutableListOf<HttpUrl>()
    var variant: HttpUrl? = null
        private set
    var sequence: Long? = null
        private set
    var ended = false
        private set
    var pollMillis = 2000L
        private set

    init {
        var master = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> master = true
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> sequence = line.substringAfter(':').toLong()
                line.startsWith("#EXT-X-TARGETDURATION:") ->
                    pollMillis = (line.substringAfter(':').toLong() * 500).coerceIn(500, 5000)
                line == "#EXT-X-ENDLIST" -> ended = true
                line.startsWith("#EXT-X-KEY:") -> require("METHOD=NONE" in line)
                line.startsWith("#EXT-X-MAP:") || line.startsWith("#EXT-X-BYTERANGE:") -> error("Unsupported HLS")
                line.isEmpty() || line.startsWith('#') -> continue
                master -> {
                    variant = requireNotNull(base.resolve(line))
                    break
                }
                else -> segments.add(requireNotNull(base.resolve(line)))
            }
        }
    }
}

internal class IptvStream {
    @Volatile private var stopped = false
    @Volatile private var current: Call? = null

    fun stop() {
        stopped = true
        current?.cancel()
    }

    private fun <T> get(url: HttpUrl, read: (Response) -> T): T {
        val request = Request.Builder().url(url).header("User-Agent", IptvPlaylist.USER_AGENT).build()
        val call = IptvPlaylist.client.newCall(request)
        current = call
        check(!stopped)
        return call.execute().use {
            check(it.isSuccessful)
            read(it)
        }
    }

    fun write(stream: String, output: OutputStream) {
        var url = stream.toHttpUrl()
        fun append(segment: HttpUrl) = get(segment) { it.body!!.byteStream().copyTo(output) }
        if (!url.encodedPath.endsWith(".m3u8", true)) {
            append(url)
            return
        }
        var next = Long.MIN_VALUE
        var previous = emptySet<HttpUrl>()
        var depth = 0
        while (!stopped) {
            val window = get(url) { HlsWindow(it.request.url, it.body!!.string()) }
            val variant = window.variant
            if (variant != null) {
                check(++depth <= 4)
                url = variant
                continue
            }
            for ((index, segment) in window.segments.withIndex()) {
                val number = window.sequence?.plus(index)
                if (number != null && number < next || number == null && segment in previous) continue
                append(segment)
                if (number != null) next = number + 1
            }
            previous = window.segments.toSet()
            if (window.ended) return
            Thread.sleep(window.pollMillis)
        }
    }
}
