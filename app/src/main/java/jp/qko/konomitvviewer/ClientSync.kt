package jp.qko.konomitvviewer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl

internal data class SyncIdentity(val url: HttpUrl?, val access: Map<String, String>, val token: String)

internal class ClientSync(private val settings: SettingsStore, private val api: ApiClient) {
    private val lock = Mutex()
    private var adoptionAttempt: SyncIdentity? = null
    val enabled get() = settings.isLoggedIn && settings.syncSettings
    val identity get() = SyncIdentity(settings.baseURL, settings.cfAccessHeaders, settings.accessToken)
    private var cachedSource = ""
    private var cachedSettings = JsonObject(emptyMap())

    val local: JsonObject
        get() {
            val source = settings.clientSettings
            if (source != cachedSource) {
                cachedSettings = runCatching { Json.parseToJsonElement(source).jsonObject }
                    .getOrDefault(JsonObject(emptyMap()))
                cachedSource = source
            }
            return cachedSettings
        }
    val extendedClock get() = local.flag("use_28hour_clock")
    val pinned get() = (local["pinned_channel_ids"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    suspend fun adoptOnLogin() = lock.withLock {
        if (!settings.isLoggedIn || enabled || settings.lastSyncedAt != 0.0) return@withLock
        val account = identity
        if (account == adoptionAttempt) return@withLock
        adoptionAttempt = account
        val remote = api.fetchClientSettings()
        verifyAccount(account)
        if (!settings.syncSettings && remote.number("last_synced_at") > 0) {
            cache(remote)
            settings.syncSettings = true
        }
    }

    suspend fun refresh(): JsonObject = lock.withLock {
        if (!enabled) return@withLock local
        val account = identity
        val remote = api.fetchClientSettings()
        verifyAccount(account)
        if (enabled) cache(remote)
        local
    }

    suspend fun change(key: String, value: JsonElement) {
        if (enabled) {
            mutate { mapOf(key to value) }
        } else {
            lock.withLock { cache(JsonObject(local + (key to value))) }
        }
    }

    suspend fun changeGenreColor(genre: String, color: String) {
        fun update(data: JsonObject): JsonObject {
            val colors = data["timetable_genre_colors"] as? JsonObject ?: JsonObject(emptyMap())
            return JsonObject(colors + (genre to JsonPrimitive(color)))
        }
        if (enabled) {
            mutate { mapOf("timetable_genre_colors" to update(it)) }
        } else {
            lock.withLock { cache(JsonObject(local + ("timetable_genre_colors" to update(local)))) }
        }
    }

    fun mylistIds(data: JsonObject): List<Int> =
        data.entriesFor("mylist").filter { it.string("type") == "RecordedProgram" }
            .sortedByDescending { it.number("created_at") }.mapNotNull { it.id("id") }.distinct()

    suspend fun setFavorite(id: Int, present: Boolean) = mutate { remote ->
        val entries = remote.array("mylist").filterNot {
            val item = it as? JsonObject
            item?.string("type") == "RecordedProgram" && item.id("id") == id
        }
        val next = if (present) entries + buildJsonObject {
            put("type", "RecordedProgram")
            put("id", id)
            put("created_at", System.currentTimeMillis() / 1000)
        } else entries
        mapOf("mylist" to JsonArray(next))
    }

    fun historyIds(data: JsonObject): List<Int> =
        data.entriesFor("watched_history").sortedByDescending { it.number("updated_at") }
            .mapNotNull { it.id("video_id") }.distinct()

    suspend fun lastPosition(id: Int): Double? =
        if (enabled) refresh().entriesFor("watched_history").find { it.id("video_id") == id }
            ?.number("last_playback_position")?.takeIf { it.isFinite() && it >= 0 } else null

    suspend fun removeHistory(id: Int) = mutate { remote ->
        val entries = remote.array("watched_history")
        val next = entries.filterNot { (it as? JsonObject)?.id("video_id") == id }
        if (entries == next) emptyMap() else mapOf("watched_history" to JsonArray(next))
    }

    suspend fun savePosition(id: Int, seconds: Double, register: Boolean) = mutate { remote ->
        val history = remote.array("watched_history").toMutableList()
        val index = history.indexOfFirst { (it as? JsonObject)?.id("video_id") == id }
        if (index < 0 && !register) return@mutate emptyMap()
        val now = System.currentTimeMillis() / 1000.0
        val entry = if (index >= 0) (history[index] as JsonObject).toMutableMap() else mutableMapOf<String, JsonElement>(
            "video_id" to JsonPrimitive(id),
            "created_at" to JsonPrimitive(now),
        )
        entry["updated_at"] = JsonPrimitive(now)
        entry["last_playback_position"] = JsonPrimitive(seconds)
        if (index >= 0) {
            history[index] = JsonObject(entry)
        } else {
            val max = remote.id("video_watched_history_max_count")?.coerceAtLeast(1) ?: 50
            while (history.size >= max) {
                val oldest = history.indices.minBy { (history[it] as? JsonObject)?.number("created_at") ?: 0.0 }
                history.removeAt(oldest)
            }
            history.add(JsonObject(entry))
        }
        mapOf("watched_history" to JsonArray(history))
    }

    private suspend fun mutate(transform: (JsonObject) -> Map<String, JsonElement>) {
        val account = identity
        lock.withLock {
            repeat(2) { attempt ->
                verifyAccount(account)
                if (!enabled) throw ApiError.Message("設定の同期を有効にしてください。")
                val remote = api.fetchClientSettings()
                verifyAccount(account)
                if (!enabled) return
                val changes = transform(remote)
                if (changes.isEmpty()) return
                val updated = JsonObject(remote + changes + (
                    "last_synced_at" to JsonPrimitive(System.currentTimeMillis() / 1000.0)
                ))
                try {
                    api.updateClientSettings(updated)
                } catch (error: ApiError.BadStatus) {
                    if (error.code == 422 && attempt == 0) return@repeat
                    throw error
                }
                verifyAccount(account)
                cache(updated)
                return
            }
        }
    }

    private fun verifyAccount(account: SyncIdentity) {
        if (identity != account) throw CancellationException("接続先またはログイン状態が変更されました。")
    }

    private fun cache(data: JsonObject) {
        settings.clientSettings = JsonObject(local + data).toString()
        val timestamp = data.number("last_synced_at")
        if (timestamp > 0) settings.lastSyncedAt = timestamp
    }
}

internal fun JsonObject.array(key: String) = (get(key) as? JsonArray).orEmpty()
internal fun JsonObject.entriesFor(key: String) = array(key).mapNotNull { it as? JsonObject }
internal fun JsonObject.flag(key: String) = (get(key) as? JsonPrimitive)?.booleanOrNull ?: false
internal fun JsonObject.id(key: String) = (get(key) as? JsonPrimitive)?.intOrNull
internal fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.doubleOrNull ?: 0.0
internal fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

internal suspend fun <T> optionalRequest(action: suspend () -> T): T? = try {
    action()
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    null
}
