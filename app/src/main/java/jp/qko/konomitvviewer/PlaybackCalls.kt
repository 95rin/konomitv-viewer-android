package jp.qko.konomitvviewer

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Scopes requests and their cancellation to a single player. */
internal class PlaybackCalls(
    private val client: OkHttpClient,
    private val origin: HttpUrl,
    private val headers: Map<String, String>,
    private val live: Boolean,
) {
    private val calls = mutableSetOf<Call>()
    private var closed = false

    @Synchronized
    private fun newCall(request: Request): Call {
        val url = request.url
        val sameOrigin = url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port
        val authenticated = request.newBuilder().apply {
            if (sameOrigin) headers.forEach { (name, value) -> header(name, value) }
        }.build()
        val call = client.newCall(authenticated)
        // Keep the read timeout for stalled streams, but allow a healthy live stream to run indefinitely.
        if (live) call.timeout().clearTimeout()
        if (closed) {
            call.cancel()
        } else {
            calls.add(call)
        }
        return call
    }

    @OptIn(UnstableApi::class)
    fun dataSourceFactory(onFirstByte: (() -> Unit)? = null): DataSource.Factory = DataSource.Factory {
        var currentCall: Call? = null
        val source = OkHttpDataSource.Factory { request ->
            newCall(request).also { currentCall = it }
        }.createDataSource()
        object : DataSource by source {
            private var firstByte = true

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val read = source.read(buffer, offset, length)
                if (read > 0 && firstByte) {
                    firstByte = false
                    onFirstByte?.invoke()
                }
                return read
            }

            override fun close() {
                firstByte = true
                try {
                    source.close()
                } finally {
                    currentCall?.let(::forget)
                    currentCall = null
                }
            }
        }
    }

    @Synchronized
    private fun forget(call: Call) {
        calls.remove(call)
    }

    @Synchronized
    fun close() {
        closed = true
        calls.forEach { it.cancel() }
        calls.clear()
    }
}
