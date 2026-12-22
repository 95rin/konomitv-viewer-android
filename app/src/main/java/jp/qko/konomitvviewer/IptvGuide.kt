package jp.qko.konomitvviewer

import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import android.util.Xml
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.security.MessageDigest
import java.security.DigestInputStream
import java.security.DigestOutputStream
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

@Serializable
internal data class IptvProgramme(val start: Long, val end: Long, val title: String, val description: String)

@Serializable
internal class IptvGuide(
    val names: Map<String, String>,
    val programmes: Map<String, List<IptvProgramme>>,
    val fetched: Long,
) {
    companion object {
        const val TTL = 6 * 60 * 60 * 1000L
        private val timestamp = DateTimeFormatter.ofPattern("uuuuMMddHHmmssxx", java.util.Locale.ROOT)

        private fun time(value: String?): Long? = runCatching {
            val raw = value!!.trim().replace(" ", "")
            OffsetDateTime.parse(if (raw.length == 14) raw + "+0000" else raw, timestamp)
                .toInstant().toEpochMilli()
        }.getOrNull()

        fun parse(xml: XmlPullParser): IptvGuide {
            val names = mutableMapOf<String, String>()
            val programmes = mutableMapOf<String, MutableList<IptvProgramme>>()
            fun attr(key: String) = xml.getAttributeValue(null, key)
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG || xml.depth != 2) continue
                val channel = xml.name == "channel"
                if (!channel && xml.name != "programme") continue
                val id = attr(if (channel) "id" else "channel") ?: continue
                val start = if (channel) null else time(attr("start"))
                val end = if (channel) null else time(attr("stop"))
                var title = ""
                var description = ""
                while (xml.next() != XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType == XmlPullParser.END_TAG && xml.depth == 2) break
                    if (xml.eventType != XmlPullParser.START_TAG || xml.depth != 3) continue
                    when (xml.name) {
                        "display-name" -> if (channel && id !in names) names[id] = xml.nextText().trim()
                        "title" -> if (title.isEmpty()) title = xml.nextText().trim()
                        "desc" -> if (description.isEmpty()) description = xml.nextText().trim()
                    }
                }
                if (start != null && end != null && start < end && title.isNotEmpty()) {
                    programmes.getOrPut(id) { mutableListOf() }.add(IptvProgramme(start, end, title, description))
                }
            }
            programmes.values.forEach { it.sortBy(IptvProgramme::start) }
            return IptvGuide(names, programmes, System.currentTimeMillis())
        }
    }
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
internal class GuideCache(
    directory: File,
    private val url: String,
    private val parser: () -> XmlPullParser = { Xml.newPullParser() },
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val file = File(directory, "iptv-${java.util.UUID.nameUUIDFromBytes(url.toByteArray())}.json")

    private val metadata = File(file.path + ".etag")
    private val key = file.name
    private var tag: String? = null
    var checked = 0L
        private set
    var updated = 0L
        private set
    var stale = false
        private set

    companion object {
        private val lock = Any()
        private val failures = mutableMapOf<String, Pair<Long, String>>()
        private val relay = IptvPlaylist.client.newBuilder()
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.MINUTES).build()
    }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }

    fun read(): IptvGuide? = synchronized(lock) {
        tag = null
        checked = 0
        updated = 0
        stale = false
        val digest = MessageDigest.getInstance("SHA-256")
        val guide = runCatching {
            // Recover interrupted writes from the legacy Android AtomicFile.
            val backup = File(file.path + ".bak")
            if (backup.exists()) Files.move(backup.toPath(), file.toPath(), ATOMIC_MOVE)
            DigestInputStream(file.inputStream().buffered(), digest).use { Json.decodeFromStream<IptvGuide>(it) }
                .also { check(it.programmes.isNotEmpty()) }
        }.getOrNull() ?: return@synchronized null
        updated = guide.fetched
        runCatching {
            val lines = metadata.readLines()
            if (lines.size == 5 && lines[0] == digest.hex() && validTag(lines[1])) {
                checked = lines[2].toLong()
                updated = lines[3].toLong()
                stale = lines[4].toBoolean()
                tag = lines[1]
            }
        }
        guide
    }

    fun refresh(base: String, token: String, manual: Boolean): IptvGuide = synchronized(lock) {
        val server = !manual && base.isNotBlank() && token.isNotBlank()
        val old = read()
        val now = nowMillis()
        if (!manual && old != null && now - maxOf(checked, old.fetched) in 0 until IptvGuide.TTL)
            return@synchronized old
        failures[key]?.let { (until, reason) ->
            if (!manual && System.nanoTime() / 1_000_000 < until) error(reason)
        }
        try {
            val request = Request.Builder().header("User-Agent", IptvPlaylist.USER_AGENT)
            if (server) {
                request.url(base.toHttpUrl().newBuilder().query(null).fragment(null)
                    .addPathSegments("epg/xmltv").build())
                    .header("Authorization", "Bearer $token").header("Accept-Encoding", "identity")
                tag?.let { request.header("If-None-Match", it) }
            } else request.url(url)
            val client = if (server) relay else IptvPlaylist.client
            val result = client.newCall(request.build()).execute().use { response ->
                if (server && response.code == 304) {
                    check(tag != null && old != null && response.header("ETag") == tag)
                    val lines = metadata.readLines()
                    saveMetadata(lines[0], lines[1], response, updated)
                    old
                } else {
                    if (server && response.code != 200) error(guideError(response.code))
                    check(response.isSuccessful)
                    val stream = response.body!!.byteStream()
                    val fresh = if (server) {
                        val hash = MessageDigest.getInstance("SHA-256")
                        val expected = requireNotNull(response.header("ETag")).also { check(validTag(it)) }
                        DigestInputStream(GZIPInputStream(stream, 65536), hash).use { input ->
                            val parsed = IptvGuide.parse(parser().apply { setInput(input, null) })
                            check(input.read() == -1 && expected == "\"${hash.hex()}\"")
                            parsed
                        }
                    } else IptvGuide.parse(parser().apply { setInput(stream, null) })
                    check(fresh.programmes.isNotEmpty())
                    val digest = MessageDigest.getInstance("SHA-256")
                    val temp = File(file.path + ".tmp")
                    try {
                        temp.outputStream().use { out ->
                            val sink = DigestOutputStream(out, digest).buffered()
                            Json.encodeToStream(fresh, sink)
                            sink.flush()
                            out.fd.sync()
                        }
                        Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE)
                    } finally {
                        temp.delete()
                    }
                    updated = fresh.fetched
                    checked = 0
                    stale = false
                    if (server) saveMetadata(digest.hex(), response.header("ETag")!!, response, updated)
                    else metadata.delete()
                    fresh
                }
            }
            failures.remove(key)
            result
        } catch (e: Exception) {
            val reason = (e as? IllegalStateException)?.message?.takeIf {
                it in listOf(guideError(401), guideError(404), guideError(503))
            } ?: guideError(0)
            failures[key] = System.nanoTime() / 1_000_000 + 300_000 to reason
            error(reason)
        }
    }

    private fun saveMetadata(hash: String, etag: String, response: okhttp3.Response, fallback: Long) {
        checked = nowMillis()
        updated = response.header("X-EPG-Fetched-At")?.let { value ->
            value.toLongOrNull()?.times(1000) ?: runCatching {
                OffsetDateTime.parse(value).toInstant().toEpochMilli()
            }.getOrNull()
        } ?: fallback
        stale = response.header("X-EPG-Stale").toBoolean()
        runCatching {
            val temp = File(metadata.path + ".tmp")
            temp.writeText(listOf(hash, etag, checked, updated, stale).joinToString("\n"))
            check(temp.renameTo(metadata))
        }
    }
}

internal fun validTag(value: String) = Regex("\"[0-9a-f]{64}\"").matches(value)

internal fun guideError(status: Int) = when (status) {
    401 -> "番組表の認証に失敗しました。設定を確認してください。"
    404 -> "サーバーが番組表の配信に対応していません。"
    503 -> "サーバーで番組表を準備中です。"
    else -> "番組表を取得できません。接続を確認してください。"
}
