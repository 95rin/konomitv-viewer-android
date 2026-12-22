package jp.qko.konomitvviewer

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

sealed class ApiError(message: String) : Exception(message) {
    data object NotConfigured : ApiError("接続先 URL が設定されていません。")
    class BadStatus(val code: Int, val detail: String? = null) : ApiError("HTTP $code")
    data object InvalidResponse : ApiError("サーバーの応答形式が正しくありません。")
    data object ProtectionUnavailable : ApiError("この録画では保護を切り替えられません。")
    class Message(text: String) : ApiError(text)
}

class ApiClient(private val settings: SettingsStore) {
    // A redirect must never forward credentials or a login form to a different server.
    @Volatile
    internal var httpClient = newHttpClient()
        private set
    internal val cm = CmClient(settings, this)
    private val liveUrls = LinkedHashMap<Pair<HttpUrl, String>, Pair<HttpUrl, Long>>(16, 0.75f, true)

    private fun newHttpClient() = OkHttpClient.Builder()
        .connectionPool(okhttp3.ConnectionPool(5, 5, TimeUnit.MINUTES))
        .followRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    @Synchronized
    internal fun resetConnections() {
        cm.clear()
        val old = httpClient
        httpClient = newHttpClient()
        liveUrls.clear()
        old.dispatcher.cancelAll()
        old.connectionPool.evictAll()
    }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }

    suspend fun login(username: String, password: String) {
        val base = settings.baseURL
        val headers = settings.cfAccessHeaders
        val form = FormBody.Builder().add("username", username).add("password", password).build()
        val response = decode<TokenResponse>(request("users", "token", authorized = false).post(form).build())
        if (response.access_token.isBlank()) throw ApiError.InvalidResponse
        if (settings.baseURL != base || settings.cfAccessHeaders != headers) {
            throw ApiError.Message("接続設定が変更されました。もう一度ログインしてください。")
        }
        settings.saveLogin(username, password, response.access_token)
    }

    suspend fun fetchCurrentUser(): UserInfo =
        decode(request("users", "me", authorized = true).build())

    suspend fun fetchChannels(): LiveChannelsResponse {
        val request = request("channels").build()
        startup("channels_request")
        return decode<LiveChannelsResponse>(request).also { startup("channels_response") }
    }

    internal suspend fun liveJikkyo(channelId: String): JikkyoResponse =
        decode(request("channels", channelId, "jikkyo", authorized = true).build())

    internal suspend fun recordedJikkyo(videoId: Int): JikkyoResponse =
        decode(request("videos", videoId.toString(), "jikkyo").build())

    internal suspend fun niconicoAuth(): NiconicoAuth =
        decode(request("niconico", "auth", authorized = true).build())

    internal fun jikkyoWebSocket(url: String, listener: okhttp3.WebSocketListener): okhttp3.WebSocket {
        val base = settings.baseURL
        val request = Request.Builder().url(url).apply {
            val destination = build().url
            if (base != null && base.scheme == destination.scheme &&
                base.host == destination.host && base.port == destination.port) {
                settings.cfAccessHeaders.forEach { (name, value) -> header(name, value) }
            }
        }.build()
        return httpClient.newWebSocket(request, listener)
    }

    suspend fun fetchChannelLogo(channelID: String): ByteArray =
        fetchBytes(request("channels", channelID, "logo").build())

    suspend fun fetchVideos(page: Int, order: String = "desc", ids: List<Int> = emptyList()): RecordedProgramsResponse {
        val url = endpoint("videos").addQueryParameter("order", order)
            .addQueryParameter("page", page.toString())
            .apply { ids.forEach { addQueryParameter("ids", it.toString()) } }.build()
        return decode(request(url).build())
    }

    internal suspend fun deleteRecording(id: Int) {
        fetchBytes(request("videos", id.toString()).delete().build()) {
            if (it.code != 204) throw ApiError.BadStatus(it.code)
        }
    }

    suspend fun fetchVideo(videoID: Int): RecordedProgram =
        decode(request("videos", videoID.toString()).build())

    internal suspend fun fetchTimetable(day: ZonedDateTime, type: String?, pinned: List<String>): EpgResponse {
        val url = endpoint("programs", "timetable")
            .addQueryParameter("start_time", day.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
            .addQueryParameter("end_time", day.plusHours(24).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
            .apply {
                type?.let { addQueryParameter("channel_type", it) }
                if (pinned.isNotEmpty()) addQueryParameter("pinned_channel_ids", pinned.joinToString(","))
            }.build()
        return decode(request(url).build())
    }

    internal suspend fun fetchBackend(): String =
        decode<ServerSettings>(request("settings", "server").build()).general.backend

    internal suspend fun fetchPresets(): List<Preset> =
        decode<PresetsResponse>(request("recording", "presets").build()).presets

    internal suspend fun fetchReservations(): List<Reservation> =
        decode<ReservationsResponse>(request("recording", "reservations").build()).reservations

    internal suspend fun fetchReservation(id: Int): Reservation =
        decode(request("recording", "reservations", id.toString()).build())

    internal suspend fun addReservation(id: String, settings: RecordSettings, program: ReservationAddProgram? = null) {
        val reservation = ReservationAdd(id, settings, program)
        fetchBytes(request("recording", "reservations").post(body(reservation)).build())
    }

    internal suspend fun updateReservation(id: Int, settings: RecordSettings): Reservation =
        decode(request("recording", "reservations", id.toString()).put(body(ReservationUpdate(settings))).build())

    internal suspend fun deleteReservation(id: Int) {
        fetchBytes(request("recording", "reservations", id.toString()).delete().build())
    }

    internal suspend fun searchPrograms(condition: ProgramSearch): List<EpgProgram> =
        decode<SearchResponse>(request("programs", "search").post(body(condition)).build()).programs

    internal suspend fun fetchConditions(): List<ReservationCondition> =
        decode<ConditionsResponse>(request("recording", "conditions").build()).reservation_conditions

    internal suspend fun addCondition(condition: ProgramSearch, settings: RecordSettings) {
        fetchBytes(request("recording", "conditions").post(body(ConditionAdd(condition, settings))).build())
    }

    internal suspend fun deleteCondition(id: Int) {
        fetchBytes(request("recording", "conditions", id.toString()).delete().build())
    }

    internal suspend fun fetchClientSettings(): JsonObject =
        decode(request("settings", "client", authorized = true).build())

    internal suspend fun updateClientSettings(settings: JsonObject) {
        fetchBytes(request("settings", "client", authorized = true).put(body(settings)).build())
    }

    internal suspend fun fetchTrash(): TrashResponse =
        decode(request("recorder", "trash", authorized = true).build())

    internal suspend fun moveToTrash(id: Int) {
        fetchBytes(request("recorder", "trash", id.toString(), authorized = true)
            .post(ByteArray(0).toRequestBody()).build())
    }

    internal suspend fun restoreTrash(id: Int) {
        fetchBytes(request("recorder", "trash", id.toString(), "restore", authorized = true)
            .post(ByteArray(0).toRequestBody()).build())
    }

    internal suspend fun deletePreview(id: Int): DeletePreview =
        decode(request("videos", id.toString(), "delete-preview", authorized = true).build())

    internal suspend fun deleteVideo(id: Int, token: String): Boolean {
        val request = request("videos", id.toString(), authorized = true)
            .header("X-Recording-Confirmation", token).delete().build()
        return fetchBytes(request) { it.header("X-Recording-Sync") == "JellyfinPending" }
    }

    internal suspend fun reportWatched(id: Int, position: Double) {
        val payload = buildJsonObject { put("position", position) }
        fetchBytes(request("videos", id.toString(), "watched").post(body(payload)).build())
    }

    internal suspend fun protection(id: Int): Protection =
        decode(request("videos", id.toString(), "protection", authorized = true).build())

    internal suspend fun setProtection(id: Int, current: Protection, protect: Boolean) {
        if (current.enabled == false) throw ApiError.ProtectionUnavailable
        val payload = buildJsonObject {
            put("epgstation_id", current.epgstation_id?.let(::JsonPrimitive) ?: JsonNull)
            put("is_protected", protect)
        }
        fetchBytes(request("videos", id.toString(), "protection", authorized = true).put(body(payload)).build())
    }

    private inline fun <reified T> body(value: T) =
        json.encodeToString(value).toRequestBody("application/json".toMediaType())

    @Synchronized
    internal fun liveStream(channelId: String, quality: String): HttpUrl {
        val base = settings.baseURL ?: throw ApiError.NotConfigured
        val key = base to "$channelId/$quality"
        val now = android.os.SystemClock.elapsedRealtime()
        liveUrls[key]?.takeIf { now < it.second }?.let { return it.first }
        val url = endpoint("streams", "live", channelId, quality, "mpegts").build()
        liveUrls[key] = url to (now + 45_000)
        if (liveUrls.size > 64) liveUrls.remove(liveUrls.keys.first())
        return url
    }

    internal fun prepareAdjacentLive(order: List<String>, index: Int) {
        if (index !in order.indices || settings.baseURL == null) return
        // Live KonomiTV exposes MPEG-TS, with no separate manifest. Opening it would allocate a tuner.
        val qualities = buildSet {
            for (cellular in listOf(false, true)) {
                val configured = settings.playbackQuality(video = false, cellular = cellular)
                add(configured.apiValue)
                if (settings.stagedStartupEnabled) add(configured.startupQuality().apiValue)
            }
        }
        for (offset in -2..2) {
            val channel = order.getOrNull(index + offset) ?: continue
            qualities.forEach { liveStream(channel, it) }
        }
    }

    internal fun recordingPlaylist(programId: Int, quality: String, sessionId: String): HttpUrl =
        recordingStream(programId, quality, "playlist", sessionId)

    internal suspend fun keepRecordingAlive(programId: Int, quality: String, sessionId: String) {
        val url = recordingStream(programId, quality, "keep-alive", sessionId)
        fetchBytes(request(url).put(ByteArray(0).toRequestBody()).build())
    }

    private fun recordingStream(programId: Int, quality: String, operation: String, sessionId: String): HttpUrl =
        endpoint("streams", "video", programId.toString(), quality, operation)
            .addQueryParameter("session_id", sessionId).build()

    internal fun playbackCalls(origin: HttpUrl, live: Boolean): PlaybackCalls {
        return PlaybackCalls(httpClient, origin, playbackHeaders(), live)
    }

    internal fun playbackHeaders(): Map<String, String> {
        val headers = settings.cfAccessHeaders.toMutableMap()
        val accessToken = settings.accessToken
        if (accessToken.isNotEmpty()) {
            headers["Authorization"] = "Bearer $accessToken"
        }
        return headers
    }

    internal fun catalogImageHeaders(url: HttpUrl): Headers {
        val base = settings.baseURL ?: return Headers.Builder().build()
        if (url.scheme != base.scheme || url.host != base.host || url.port != base.port) {
            return Headers.Builder().build()
        }
        return request(url).build().headers
    }

    internal fun channelLogoUrl(channelID: String): HttpUrl =
        endpoint("channels", channelID, "logo").build()

    internal fun thumbnailUrl(videoID: Int): HttpUrl =
        endpoint("videos", videoID.toString(), "thumbnail").build()

    private fun endpoint(vararg segments: String): HttpUrl.Builder {
        val base = settings.baseURL ?: throw ApiError.NotConfigured
        return base.newBuilder().query(null).fragment(null).apply {
            addPathSegment("api")
            segments.forEach { addPathSegment(it) }
        }
    }

    private fun request(vararg segments: String, authorized: Boolean = true): Request.Builder =
        request(endpoint(*segments).build(), authorized)

    private fun request(url: HttpUrl, authorized: Boolean = true): Request.Builder =
        Request.Builder().url(url).apply {
            settings.cfAccessHeaders.forEach { (name, value) -> header(name, value) }
            if (authorized && settings.isLoggedIn) {
                header("Authorization", "Bearer ${settings.accessToken}")
            }
        }

    private suspend inline fun <reified T> decode(request: Request): T =
        withContext(Dispatchers.IO) {
            val bytes = fetchBytes(request)
            try {
                json.decodeFromString<T>(bytes.decodeToString())
            } catch (_: SerializationException) {
                throw ApiError.InvalidResponse
            }
        }

    internal suspend fun fetchBytes(request: Request): ByteArray =
        fetchBytes(request) { it.body?.bytes() ?: throw ApiError.InvalidResponse }

    private suspend fun <T> fetchBytes(request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) {
                                val detail = runCatching {
                                    val error = json.parseToJsonElement(it.peekBody(4096).string()) as JsonObject
                                    (error["detail"] as? JsonPrimitive)?.content
                                }.getOrNull()
                                throw ApiError.BadStatus(it.code, detail)
                            }
                            read(it)
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
}
