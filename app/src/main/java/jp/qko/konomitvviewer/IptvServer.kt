package jp.qko.konomitvviewer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

internal class IptvServer(private val base: String, private val token: String) {
    constructor(settings: SettingsStore) : this(settings.iptvServerUrl, settings.iptvServerToken)
    fun configuredFor(settings: SettingsStore) = base == settings.iptvServerUrl && token == settings.iptvServerToken

    data class Job(
        val id: String, val channel: String, val title: String, val start: Long, val end: Long,
        val state: String, val size: Long, val file: String?, val error: String?
    ) {
        fun matches(name: String, programme: String, time: Long) =
            channel == name && title == programme && start == time && state == "scheduled"
    }

    private fun parse(json: JSONObject) = with(json) {
        Job(getString("id"), getString("channel"), getString("title"), getLong("start"),
            getLong("end"), getString("state"), optLong("size"),
            if (isNull("file")) null else getString("file"),
            if (isNull("error")) null else getString("error"))
    }

    private fun endpoint(path: String) = run {
        check(base.isNotBlank() && token.isNotBlank()) { "サーバー未設定" }
        base.toHttpUrl().newBuilder().query(null).fragment(null).addPathSegments("api/$path")
    }

    suspend fun fileUrl(id: String) = endpoint("files").addPathSegment(id)
        .addQueryParameter("token", token).build().toString()

    private suspend fun <T> request(
        id: String? = null, stop: Boolean = false, body: JSONObject? = null, decode: (String) -> T
    ): T = withContext(Dispatchers.IO) {
        val url = endpoint("recordings")
        if (id != null) url.addPathSegment(id)
        if (stop) url.addPathSegment("stop")
        val builder = Request.Builder().url(url.build()).header("Authorization", "Bearer $token")
        when {
            body != null -> builder.post(body.toString().toRequestBody("application/json".toMediaType()))
            stop -> builder.post("".toRequestBody())
            id != null -> builder.delete()
        }
        IptvPlaylist.client.newCall(builder.build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            decode(requireNotNull(it.body).string())
        }
    }

    suspend fun create(stream: String, channel: String, title: String, start: Long, end: Long): Job {
        val body = JSONObject().put("stream", stream).put("channel", channel).put("title", title)
            .put("start", start).put("end", end)
        return request(body = body) { parse(JSONObject(it)) }
    }

    suspend fun list(): List<Job> = request { raw ->
        val array = JSONArray(raw)
        List(array.length()) { parse(array.getJSONObject(it)) }
    }

    suspend fun stop(id: String) = request(id, stop = true) { check(JSONObject(it).getBoolean("ok")) }
    suspend fun delete(id: String) = request(id) { check(JSONObject(it).getBoolean("ok")) }
}

internal fun Exception.recorderMessage() =
    if (this is IllegalStateException && message == "サーバー未設定") "サーバー未設定"
    else "サーバーに接続できません"
