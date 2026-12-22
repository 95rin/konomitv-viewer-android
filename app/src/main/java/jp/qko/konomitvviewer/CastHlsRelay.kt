package jp.qko.konomitvviewer

import fi.iki.elonen.NanoHTTPD
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.FilterInputStream
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Gives this receiver a temporary HLS endpoint, with credentials kept on the phone. */
internal class CastHlsRelay(
    private val receiver: InetAddress,
    private val upstream: HttpUrl,
    private val upstreamHeaders: Map<String, String>,
    private val live: Boolean,
    private val bindAddress: String = localAddress(receiver),
) : NanoHTTPD(bindAddress, 0), Closeable {
    private val prefix = "/${UUID.randomUUID()}/"
    private val resources = mutableMapOf<String, HttpUrl>()
    private val paths = LinkedHashMap<HttpUrl, String>(16, 0.75f, true)
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    fun open(): String {
        start(30_000, true)
        val host = if (':' in bindAddress) "[$bindAddress]" else bindAddress
        return "http://$host:$listeningPort${pathFor(upstream)}"
    }

    @Synchronized
    private fun pathFor(url: HttpUrl): String {
        paths[url]?.let { return it }
        if (live && paths.size >= 4096) {
            val oldest = paths.entries.first()
            resources.remove(oldest.value)
            paths.remove(oldest.key)
        }
        val path = prefix + UUID.randomUUID() + if (url.isPlaylist()) ".m3u8" else ""
        paths[url] = path
        resources[path] = url
        return path
    }

    override fun serve(session: IHTTPSession): Response {
        if (session.remoteIpAddress.substringBefore('%') != receiver.hostAddress?.substringBefore('%') ||
            !session.uri.startsWith(prefix)) {
            return reply(Response.Status.FORBIDDEN)
        }
        val url = synchronized(this) { resources[session.uri] } ?: return reply(Response.Status.NOT_FOUND)
        if (session.method == Method.OPTIONS) return reply(Response.Status.NO_CONTENT)
        if (session.method != Method.GET && session.method != Method.HEAD) {
            return reply(Response.Status.METHOD_NOT_ALLOWED)
        }
        return try {
            fetch(url, session).apply { cors() }
        } catch (_: Exception) {
            reply(Response.Status.SERVICE_UNAVAILABLE)
        }
    }

    private fun fetch(url: HttpUrl, session: IHTTPSession): Response {
        val request = Request.Builder().url(url).apply {
            if (url.scheme == upstream.scheme && url.host == upstream.host && url.port == upstream.port) {
                upstreamHeaders.forEach { (name, value) -> header(name, value) }
            }
            session.headers["range"]?.let { header("Range", it) }
        }.build()
        val response = client.newCall(request).execute()
        try {
            val body = response.body
            if (!response.isSuccessful || body == null) {
                response.close()
                return reply(Response.Status.SERVICE_UNAVAILABLE)
            }
            val type = response.header("Content-Type") ?: "application/octet-stream"
            if (url.isPlaylist() || type.contains("mpegurl", ignoreCase = true)) {
                val source = body.source()
                require(!source.request(MAX_PLAYLIST_BYTES))
                val playlist = source.readUtf8()
                require(playlist.startsWith("#EXTM3U"))
                val rewritten = playlist.lineSequence().joinToString("\n") { line ->
                    when {
                        line.isBlank() -> line
                        line.startsWith("#") -> HLS_URI.replace(line) { match ->
                            "URI=\"${resolve(url, match.groupValues[1])}\""
                        }
                        else -> resolve(url, line.trim())
                    }
                }
                response.close()
                return newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl", rewritten)
            }
            val stream = object : FilterInputStream(body.byteStream()) {
                override fun close() = response.close()
            }
            val status = if (response.code == 206) Response.Status.PARTIAL_CONTENT else Response.Status.OK
            val length = body.contentLength()
            return if (length >= 0) newFixedLengthResponse(status, type, stream, length)
                .apply { response.header("Content-Range")?.let { addHeader("Content-Range", it) } }
            else newChunkedResponse(status, type, stream)
        } catch (error: Exception) {
            response.close()
            throw error
        }
    }

    private fun resolve(base: HttpUrl, reference: String): String {
        val url = requireNotNull(base.resolve(reference))
        require(url.username.isEmpty() && url.password.isEmpty())
        return pathFor(url)
    }

    private fun HttpUrl.isPlaylist() =
        encodedPath.endsWith(".m3u8", ignoreCase = true) || this == upstream

    private fun reply(status: Response.Status) =
        newFixedLengthResponse(status, "text/plain", "").apply { cors() }

    private fun Response.cors() {
        addHeader("Access-Control-Allow-Origin", "*")
        addHeader("Access-Control-Allow-Private-Network", "true")
        addHeader("Access-Control-Allow-Headers", "Range, Content-Type")
        addHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS")
        addHeader("Access-Control-Expose-Headers", "Content-Range, Content-Length")
        addHeader("Cache-Control", "no-store")
    }

    override fun close() {
        client.dispatcher.cancelAll()
        stop()
        client.connectionPool.evictAll()
    }

    companion object {
        private val HLS_URI = Regex("""URI="([^"]+)"""")
        private const val MAX_PLAYLIST_BYTES = 8L * 1024 * 1024

        private fun localAddress(receiver: InetAddress): String {
            require(!receiver.isLoopbackAddress && !receiver.isLinkLocalAddress && !receiver.isMulticastAddress)
            return DatagramSocket().use { socket ->
                socket.connect(receiver, 9)
                val address = socket.localAddress
                require(!address.isAnyLocalAddress && !address.isLinkLocalAddress)
                val network = NetworkInterface.getByInetAddress(address)
                require(network?.interfaceAddresses.orEmpty().any {
                    it.address == address && sameSubnet(address, receiver, it.networkPrefixLength.toInt())
                })
                requireNotNull(address.hostAddress).substringBefore('%')
            }
        }

        private fun sameSubnet(local: InetAddress, receiver: InetAddress, bits: Int): Boolean {
            val localBytes = local.address
            val receiverBytes = receiver.address
            if (localBytes.size != receiverBytes.size || bits !in 1..localBytes.size * 8) return false
            return (0 until bits).all { bit ->
                val mask = 0x80 shr (bit % 8)
                (localBytes[bit / 8].toInt() and mask) == (receiverBytes[bit / 8].toInt() and mask)
            }
        }
    }
}
