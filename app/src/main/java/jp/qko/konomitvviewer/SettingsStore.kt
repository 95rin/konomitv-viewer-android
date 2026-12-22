package jp.qko.konomitvviewer

import android.content.Context
import androidx.core.content.edit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class SettingsStore(context: Context) {
    private val preferences = context.getSharedPreferences("viewer_settings", Context.MODE_PRIVATE)

    var iptvRecTarget: String
        get() = preferences.getString("iptv_rec_target", "server") ?: "server"
        set(value) = preferences.edit { putString("iptv_rec_target", value) }
    internal val iptvServerConfigured get() = IptvRoutePolicy.configured(iptvServerUrl, iptvServerToken)
    internal var iptvRoute: IptvRoute
        get() = IptvRoutePolicy.resolve(preferences.getString("iptv_route", null), iptvServerConfigured)
        set(value) = preferences.edit { putString("iptv_route", value.key) }
    internal val iptvPlayback get() = IptvRoutePolicy.playback(iptvRoute, iptvServerConfigured)

    var iptvQuality: IptvQuality
        get() = IptvQuality.entries.firstOrNull { it.key == read("iptv_quality") } ?: IptvQuality.AUTO
        set(value) = preferences.edit { putString("iptv_quality", value.key) }

    var iptvServerUrl: String
        get() = read("iptv_server_url")
        set(value) = preferences.edit { putString("iptv_server_url", value.trim()) }
    var iptvServerToken: String
        get() = read("iptv_server_token")
        set(value) = preferences.edit { putString("iptv_server_token", value.trim()) }

    var iptvUrl: String
        get() = read("iptv_url")
        set(value) = preferences.edit { putString("iptv_url", value.trim()) }

    var returnAfterPlayback: Boolean
        get() = preferences.getBoolean("return_after_playback", true)
        set(value) = preferences.edit { putBoolean("return_after_playback", value) }

    var cmAutoSkip: Boolean
        get() = preferences.getBoolean("cm_auto", false)
        set(value) = preferences.edit { putBoolean("cm_auto", value) }
    var cmPort: Int
        get() = preferences.getInt("cm_port", 7020)
        set(value) {
            require(value in 1..65535)
            preferences.edit { putInt("cm_port", value) }
        }

    val rawURLString: String get() = read("url")
    val baseURL: HttpUrl? get() = normalizeURLString(rawURLString).toHttpUrlOrNull()
    val cfClientID: String get() = read("cf_client_id")
    val cfClientSecret: String get() = read("cf_client_secret")
    val username: String get() = read("username")
    val password: String get() = read("password")
    val accessToken: String get() = read("access_token")
    val isLoggedIn: Boolean get() = accessToken.isNotEmpty()

    val cfAccessHeaders: Map<String, String>
        get() {
            val id = cfClientID.trim()
            val secret = cfClientSecret.trim()
            if (id.isEmpty() || secret.isEmpty()) return emptyMap()
            return mapOf("Cf-Access-Client-Id" to id, "Cf-Access-Client-Secret" to secret)
        }

    fun saveConnection(rawURL: String, clientID: String, clientSecret: String) {
        val destinationChanged = baseURL != normalizeURLString(rawURL).toHttpUrlOrNull()
        preferences.edit {
            putString("url", rawURL)
            putString("cf_client_id", clientID)
            putString("cf_client_secret", clientSecret)
            if (destinationChanged) {
                remove("recording_preset_id")
                remove("password")
                remove("access_token")
                remove("sync_settings")
                remove("last_synced_at")
                remove("client_settings")
            }
        }
    }

    fun saveLogin(username: String, password: String, token: String) {
        preferences.edit {
            putString("username", username)
            putString("password", password)
            putString("access_token", token)
        }
    }

    fun clearLogin() {
        preferences.edit {
            remove("password")
            remove("access_token")
        }
    }

    internal var recordingSort: RecordingSort
        get() = RecordingSort.entries.firstOrNull { it.name == read("recording_sort") } ?: RecordingSort.NEWEST
        set(value) = preferences.edit { putString("recording_sort", value.name) }

    internal var recordingTiles: Boolean
        get() = preferences.getBoolean("recording_tiles", false)
        set(value) = preferences.edit { putBoolean("recording_tiles", value) }

    internal var pinnedChannelIds: Set<String>
        get() = preferences.getStringSet("pinned_channel_ids", emptySet()).orEmpty()
        set(value) = preferences.edit { putStringSet("pinned_channel_ids", value) }

    internal var recordingPresetId: Int
        get() = preferences.getInt("recording_preset_id", 0)
        set(value) = preferences.edit { putInt("recording_preset_id", value) }

    internal var syncSettings: Boolean
        get() = preferences.getBoolean("sync_settings", false)
        set(value) = preferences.edit { putBoolean("sync_settings", value) }

    internal var lastSyncedAt: Double
        get() = read("last_synced_at").toDoubleOrNull() ?: 0.0
        set(value) = preferences.edit { putString("last_synced_at", value.toString()) }

    internal var clientSettings: String
        get() = read("client_settings")
        set(value) = preferences.edit { putString("client_settings", value) }

    internal var extensionsUnlocked: Boolean
        get() = preferences.getBoolean("extensions_unlocked", false)
        set(value) = preferences.edit {
            putBoolean("extensions_unlocked", value)
            if (!value) {
                remove("trash_enabled")
                remove("protection_enabled")
            }
        }

    internal var trashEnabled: Boolean
        get() = extensionsUnlocked && preferences.getBoolean("trash_enabled", false)
        set(value) = preferences.edit { putBoolean("trash_enabled", value) }

    internal var protectionEnabled: Boolean
        get() = extensionsUnlocked && preferences.getBoolean("protection_enabled", false)
        set(value) = preferences.edit { putBoolean("protection_enabled", value) }

    internal var stagedStartupEnabled: Boolean
        get() = preferences.getBoolean("staged_startup_enabled", true)
        set(value) = preferences.edit { putBoolean("staged_startup_enabled", value) }

    internal var adaptiveQualityEnabled: Boolean
        get() = preferences.getBoolean("adaptive_quality_enabled", true)
        set(value) = preferences.edit { putBoolean("adaptive_quality_enabled", value) }

    internal fun playbackQuality(video: Boolean, cellular: Boolean): PlaybackQuality {
        val key = playbackKey(video, cellular)
        return PlaybackQuality(
            base = read(key).takeIf { it in playbackQualities } ?: if (cellular) "480p" else "720p",
            hevc = preferences.getBoolean("${key}_hevc", false),
            fps24 = preferences.getBoolean("${key}_24fps", false),
        )
    }

    internal fun savePlaybackQuality(video: Boolean, cellular: Boolean, quality: PlaybackQuality) {
        val key = playbackKey(video, cellular)
        preferences.edit {
            putString(key, quality.base)
            putBoolean("${key}_hevc", quality.hevc)
            putBoolean("${key}_24fps", quality.fps24)
        }
    }

    private fun playbackKey(video: Boolean, cellular: Boolean) = "quality_${video}_${cellular}"

    private fun read(key: String) = preferences.getString(key, "").orEmpty()

    companion object {
        fun normalizeURLString(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return (if ("://" in trimmed) trimmed else "https://$trimmed").trimEnd('/')
        }
    }
}
