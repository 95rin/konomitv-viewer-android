package jp.qko.konomitvviewer

import android.app.Application
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache

class ViewerApplication : Application() {
    internal val settings by lazy { SettingsStore(this) }
    internal val api by lazy { ApiClient(settings) }
    // Accessed on Main. Reject in-flight results after a connection reset.
    private data class Snapshot(val account: SyncIdentity, val at: Long, val rows: List<LiveChannel>)
    private var snapshot: Snapshot? = null
    private var generation = 0L

    internal fun clearChannels() {
        generation++
        snapshot = null
    }

    internal suspend fun fetchCatalog(): List<LiveChannel> {
        val account = sync.identity
        val version = generation
        val rows = api.fetchChannels().channels
        if (version == generation && account == sync.identity) {
            snapshot = Snapshot(account, android.os.SystemClock.elapsedRealtime(), rows)
        }
        return rows
    }

    internal fun recentChannels(id: String): List<LiveChannel>? {
        val data = snapshot ?: return null
        if (data.account != sync.identity || android.os.SystemClock.elapsedRealtime() - data.at >= 30_000) return null
        val current = data.rows.firstOrNull { it.display_channel_id == id }?.program_present ?: return null
        val end = parseInstant(current.end_time) ?: return null
        return data.rows.takeIf { java.time.Instant.now() < end }
    }

    internal fun refreshDelay(): Long =
        snapshot?.let { (30_000L - (android.os.SystemClock.elapsedRealtime() - it.at)).coerceAtLeast(1L) } ?: 30_000L

    private var castScheduled = false

    internal fun warmCast() {
        if (castScheduled) return
        castScheduled = true
        android.os.Looper.myQueue().addIdleHandler {
            runCatching { com.google.android.gms.cast.framework.CastContext.getSharedInstance(this) }
            false
        }
    }

    internal val catalogImages by lazy {
        val directory = noBackupFilesDir.resolve("catalog_images")
        if (!directory.exists()) cacheDir.resolve("catalog_images").renameTo(directory)
        ImageLoader.Builder(this)
            .callFactory(okhttp3.Call.Factory { request -> api.httpClient.newCall(request) })
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(directory)
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
            .respectCacheHeaders(false)
            .build()
    }
    internal val epgCache by lazy { EpgCache(cacheDir.resolve("epg_cache")) }
    internal val sync by lazy { ClientSync(settings, api) }
    internal val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
}
