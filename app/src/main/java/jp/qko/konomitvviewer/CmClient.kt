package jp.qko.konomitvviewer

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.math.ceil

@Serializable
internal data class CmRange(val start: Double, val end: Double) {
    val from get() = ceil(start * 1000).toLong()
    val until get() = ceil(end * 1000).toLong()
}

// Treat touching/overlapping commercials as one break.
internal fun breaks(ranges: List<CmRange>): List<CmRange> {
    val result = mutableListOf<CmRange>()
    for (range in ranges.sortedBy { it.start }) {
        if (range.start < 0 || range.end <= range.start) continue
        val last = result.lastOrNull()
        if (last != null && last.until >= range.from)
            result[result.lastIndex] = last.copy(end = maxOf(last.end, range.end))
        else result.add(range)
    }
    return result
}

internal fun skipDestination(ranges: List<CmRange>, position: Long, duration: Long): Long? {
    val range = ranges.firstOrNull { position >= it.from && position < it.until } ?: return null
    return minOf(range.until, duration).takeIf { it > position }
}

@Serializable internal data class CmInfo(val has_chapters: Boolean, val cm_count: Int,
    val has_cmcut: Boolean, val active_job: CmJob? = null)
@Serializable internal data class CmJob(val job_id: String, val kind: String, val state: String,
    val detail: String? = null, val error: String? = null, val result: CmResult? = null)
@Serializable internal data class CmResult(val cm_count: Int? = null, val output: String? = null)
@Serializable private data class Chapters(val cm: List<CmRange>)

internal class CmClient(private val settings: SettingsStore, private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }
    // Accessed on Main. A reset also invalidates requests still in flight.
    private val cache = mutableMapOf<Int, List<CmRange>>()
    var generation = 0L
        private set

    fun clear() {
        generation++
        cache.clear()
    }

    fun cached(id: Int) = cache[id]

    private suspend inline fun <reified T> request(path: String, item: RecordedProgram? = null,
                                                  job: String? = null, post: Boolean = false): T {
        val version = generation
        val host = settings.baseURL?.host ?: throw ApiError.NotConfigured
        val url = HttpUrl.Builder().scheme("http").host(host).port(settings.cmPort).addPathSegment(path)
        val builder = Request.Builder()
        if (job != null) url.addQueryParameter("job", job)
        if (item != null) {
            if (post) {
                val body = buildJsonObject {
                    put("start_time", item.start_time)
                    put("title", item.title)
                }
                builder.post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            } else url.addQueryParameter("start", item.start_time).addQueryParameter("title", item.title)
        }
        val bytes = withTimeoutOrNull(6000) { api.fetchBytes(builder.url(url.build()).build()) }
            ?: throw IOException("timeout")
        if (version != generation) throw IOException("connection changed")
        return json.decodeFromString<T>(bytes.decodeToString())
    }

    suspend fun info(item: RecordedProgram) = request<CmInfo>("info", item)
    suspend fun submit(item: RecordedProgram, cut: Boolean) =
        request<CmJob>(if (cut) "cut" else "detect", item, post = true)
    suspend fun status(id: String) = request<CmJob>("status", job = id)

    suspend fun chapters(item: RecordedProgram): List<CmRange> {
        cached(item.id)?.let { return it }
        val data = try {
            request<Chapters>("chapters", item)
        } catch (e: ApiError.BadStatus) {
            if (e.code == 404) return emptyList()
            throw e
        }
        return breaks(data.cm).also { cache[item.id] = it }
    }
}
