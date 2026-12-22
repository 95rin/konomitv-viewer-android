package jp.qko.konomitvviewer

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import okhttp3.HttpUrl

@OptIn(UnstableApi::class)
internal class PlaybackCast(
    context: Context,
    button: MediaRouteButton,
    private val available: () -> Unit,
    private val restore: (Long, Boolean, Boolean) -> Unit,
    private val changed: () -> Unit,
) {
    private val cast = CastContext.getSharedInstance(context)
    private val manager = cast.sessionManager
    private val player = CastPlayer(cast)
    private var client: RemoteMediaClient? = null
    private var relay: CastHlsRelay? = null
    private var contentId: String? = null
    private var position = 0L
    private var playing = false
    private var ready = false
    private var live = false
    val remote: Player? get() = player.takeIf { relay != null }

    private val callback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val active = client ?: return
            if (active.mediaInfo?.contentId != contentId) return
            if (active.idleReason == MediaStatus.IDLE_REASON_ERROR) {
                end(restoreLocal = true, failed = true)
                return
            }
            sample()
            changed()
        }
    }

    init {
        CastButtonFactory.setUpMediaRouteButton(context, button)
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                changed()
            }
        })
        player.setSessionAvailabilityListener(object : SessionAvailabilityListener {
            override fun onCastSessionAvailable() = available()
            override fun onCastSessionUnavailable() = clear(restoreLocal = relay != null, failed = false)
        })
    }

    fun checkConnected() {
        if (player.isCastSessionAvailable && relay == null) available()
    }

    fun start(
        title: String,
        url: HttpUrl,
        headers: Map<String, String>,
        live: Boolean,
        position: Long,
        playing: Boolean,
        beforeLoad: () -> Unit,
    ): Boolean {
        val session = manager.currentCastSession ?: return false
        val receiver = session.castDevice?.inetAddress ?: return false
        val mediaClient = session.remoteMediaClient ?: return false
        val server = runCatching { CastHlsRelay(receiver, url, headers, live) }.getOrNull() ?: return false
        val endpoint = runCatching { server.open() }.getOrElse {
            server.close()
            return false
        }
        beforeLoad()
        this.position = if (live) 0 else position
        this.playing = playing
        this.live = live
        ready = false
        relay = server
        client = mediaClient
        contentId = endpoint
        mediaClient.registerCallback(callback)
        val metadata = com.google.android.gms.cast.MediaMetadata(com.google.android.gms.cast.MediaMetadata.MEDIA_TYPE_GENERIC)
        metadata.putString(com.google.android.gms.cast.MediaMetadata.KEY_TITLE, title)
        val info = MediaInfo.Builder(endpoint)
            .setContentType("application/x-mpegURL")
            .setStreamType(if (live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setMetadata(metadata)
            .build()
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(playing)
            .apply { if (!live) setCurrentTime(position) }
            .build()
        mediaClient.load(request).setResultCallback { result ->
            if (relay === server && !result.status.isSuccess) end(restoreLocal = true, failed = true)
        }
        changed()
        return true
    }

    fun sample(): Long {
        client?.takeIf { it.mediaInfo?.contentId == contentId }?.let { active ->
            if (active.isPlaying || active.isPaused) ready = true
            if (active.isPlaying || active.isPaused || active.isBuffering) {
                if (!live) position = active.approximateStreamPosition
                if (!active.isBuffering) playing = active.isPlaying
            }
            if (active.idleReason == MediaStatus.IDLE_REASON_FINISHED) playing = false
        }
        return position
    }

    fun failIfNotReady() {
        if (relay != null && !ready) end(restoreLocal = true, failed = true)
    }

    fun end(restoreLocal: Boolean = false, failed: Boolean = false) {
        sample()
        if (relay != null) player.stop()
        clear(restoreLocal, failed)
        if (manager.currentCastSession != null) manager.endCurrentSession(true)
    }

    private fun clear(restoreLocal: Boolean, failed: Boolean) {
        client?.unregisterCallback(callback)
        client = null
        relay?.close()
        relay = null
        contentId = null
        if (restoreLocal) restore(position, playing, failed)
    }

    fun release() {
        if (relay != null) end()
        player.setSessionAvailabilityListener(null)
        player.release()
    }
}
