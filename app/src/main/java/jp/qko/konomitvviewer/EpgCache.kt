package jp.qko.konomitvviewer

import java.io.File
import java.security.MessageDigest
import java.time.Duration
import java.time.ZonedDateTime
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.json.Json

/** Identifies one timetable page: a broadcast day, a channel type and (for pins) the pinned channel list. */
internal data class EpgKey(val day: ZonedDateTime, val type: String, val pinned: List<String>) {
    val id: String get() = "${day.toInstant().epochSecond}|$type|${pinned.joinToString(",")}"
    /** End of the 24 hours this page covers. */
    val coverageEndMillis: Long get() = day.plusHours(24).toInstant().toEpochMilli()
}

internal class EpgCacheEntry(val response: EpgResponse, val fetchedAtMillis: Long, val fresh: Boolean)

@Serializable
private data class EpgCacheFile(
    val server: String,
    val key: String,
    val fetched_at: Long,
    val coverage_end: Long,
    val response: EpgResponse,
)

@Serializable
private class ChannelsCacheFile(val server: String, val fetched_at: Long, val channels: List<LiveChannel>)

/**
 * Persistent stale-while-revalidate cache for timetable responses.
 *
 * Entries belong to one server. They are never returned for another server, after their 24-hour
 * coverage has ended, or after [MAX_AGE]. Entries younger than [FRESH_FOR] need no refetch.
 * At most [MAX_ENTRIES] timetable files are kept on disk.
 */
@OptIn(ExperimentalSerializationApi::class)
internal class EpgCache(
    private val directory: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }
    private val memory = LinkedHashMap<String, EpgCacheFile>(8, 0.75f, true)
    private var memoryChannels: ChannelsCacheFile? = null

    @Synchronized
    fun read(server: String, key: EpgKey): EpgCacheEntry? {
        val name = fileName(server, key)
        val stored = memory[name] ?: decode<EpgCacheFile>(file(name))
        if (stored == null || stored.server != server || stored.key != key.id) {
            if (stored != null) remove(name)
            return null
        }
        val now = clock()
        val fetchedAt = maxOf(stored.fetched_at, file(name).lastModified())
        val age = now - fetchedAt
        if (now >= stored.coverage_end || age >= MAX_AGE.toMillis() || age < -FRESH_FOR.toMillis()) {
            remove(name)
            return null
        }
        remember(name, stored)
        return EpgCacheEntry(stored.response, fetchedAt, age in 0 until FRESH_FOR.toMillis())
    }

    @Synchronized
    fun write(server: String, key: EpgKey, response: EpgResponse) {
        val name = fileName(server, key)
        val stored = EpgCacheFile(server, key.id, clock(), key.coverageEndMillis, response)
        val target = file(name)
        val previous = memory[name]
        val refreshed = previous?.server == server && previous.response == response &&
            target.isFile && target.setLastModified(stored.fetched_at)
        remember(name, stored)
        if (!refreshed) store(target, stored)
        prune()
    }

    @Synchronized
    fun readChannels(server: String): List<LiveChannel>? {
        val stored = memoryChannels
            ?: decode<ChannelsCacheFile>(channelsFile())
            ?: return null
        val age = clock() - stored.fetched_at
        if (stored.server != server || age !in 0 until MAX_AGE.toMillis()) {
            memoryChannels = null
            channelsFile().delete()
            return null
        }
        memoryChannels = stored
        return stored.channels
    }

    @Synchronized
    fun writeChannels(server: String, channels: List<LiveChannel>) {
        val stored = ChannelsCacheFile(server, clock(), channels)
        memoryChannels = stored
        store(channelsFile(), stored)
    }

    /** Drops every timetable entry but keeps the channel list (e.g. after reservations change). */
    @Synchronized
    fun clearTimetables() {
        memory.clear()
        timetableFiles().forEach { it.delete() }
    }

    @Synchronized
    fun clear() {
        clearTimetables()
        memoryChannels = null
        channelsFile().delete()
    }

    private fun remember(name: String, stored: EpgCacheFile) {
        memory[name] = stored
        while (memory.size > MEMORY_ENTRIES) memory.remove(memory.keys.first())
    }

    private fun remove(name: String) {
        memory.remove(name)
        file(name).delete()
    }

    private fun prune() {
        val now = clock()
        val files = timetableFiles().sortedByDescending { it.lastModified() }
        files.forEachIndexed { index, file ->
            if (index >= MAX_ENTRIES || now - file.lastModified() >= MAX_AGE.toMillis()) {
                memory.remove(file.name)
                file.delete()
            }
        }
    }

    private inline fun <reified T> decode(file: File): T? = try {
        if (file.isFile) file.inputStream().buffered().use { json.decodeFromStream<T>(it) } else null
    } catch (error: Exception) {
        // A corrupt or outdated cache file is simply discarded.
        file.delete()
        null
    }

    private inline fun <reified T> store(target: File, value: T) {
        try {
            directory.mkdirs()
            val temporary = File(directory, "${target.name}.tmp")
            temporary.outputStream().buffered().use { json.encodeToStream(value, it) }
            temporary.setLastModified(clock())
            if (!temporary.renameTo(target)) {
                target.delete()
                temporary.renameTo(target)
            }
        } catch (_: Exception) {
            // Caching is best effort; the timetable is still shown from the network response.
        }
    }

    private fun timetableFiles(): List<File> =
        directory.listFiles { file -> file.name.startsWith(PREFIX) && file.name.endsWith(".json") }
            ?.toList().orEmpty()

    private fun file(name: String) = File(directory, name)
    private fun channelsFile() = File(directory, "channels.json")

    private fun fileName(server: String, key: EpgKey): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$server\n${key.id}".toByteArray())
        return PREFIX + digest.take(16).joinToString("") { "%02x".format(it) } + ".json"
    }

    companion object {
        /** Data younger than this is shown without refetching. */
        val FRESH_FOR: Duration = Duration.ofMinutes(30)
        /** Older data is never shown, even while the network is unavailable. */
        val MAX_AGE: Duration = Duration.ofHours(24)
        const val MAX_ENTRIES = 16
        private const val MEMORY_ENTRIES = 6
        private const val PREFIX = "epg_"
    }
}

/**
 * Shows a usable cached response immediately, then fetches unless it is still fresh (or always when
 * [force] is set). [show] is called again only when the network response differs from what is shown.
 * Returns true when the shown data came from the network or from a fresh cache entry.
 */
internal suspend fun loadWithCache(
    cache: EpgCache,
    server: String,
    key: EpgKey,
    force: Boolean,
    fetch: suspend () -> EpgResponse,
    show: suspend (response: EpgResponse, fromCache: Boolean) -> Unit,
    readCache: suspend (() -> EpgCacheEntry?) -> EpgCacheEntry? = { it() },
    writeCache: suspend (() -> Unit) -> Unit = { it() },
) {
    val cached = if (force) null else readCache { cache.read(server, key) }
    if (cached != null) show(cached.response, true)
    if (cached?.fresh == true) return
    val response = fetch()
    writeCache { cache.write(server, key, response) }
    if (cached == null || cached.response != response) show(response, false)
}
