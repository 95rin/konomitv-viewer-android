package jp.qko.konomitvviewer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Process-wide state of the one playback that may outlive the player screen.
 *
 * The player screen ([PlaybackActivity]) owns the ExoPlayer. This object shares it with the mini player in
 * [MainActivity] and with the media session that drives the notification, the lock screen and background
 * playback. Everything here runs on the main thread.
 */
@OptIn(UnstableApi::class)
internal object PlaybackSessions {
    /** The player screen that owns the current playback, or null when nothing is open. */
    var host: PlaybackActivity? = null
        private set
    var target: PlaybackTarget? = null
        private set
    var player: ExoPlayer? = null
        private set
    var failure: String? = null
        private set
    var inPictureInPicture = false
        private set
    /** True while the player screen itself is visible, so the mini player must not take the video surface. */
    var hostStarted = false
        private set
    /** Set when a recording reservation was added from the player; consumed by the timetable. */
    var reservationsChanged = false
    var queue: PlaylistQueue? = null
        private set

    fun select(queue: PlaylistQueue) {
        this.queue = queue
        target = queue.current.target()
        // Refresh the notification PendingIntent when reusing the same MediaSession.
        if (session != null) appContext?.let { sessionActivity(it) }
        changed()
    }

    private val listeners = mutableListOf<() -> Unit>()
    private val handler = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    private var service: PlaybackService? = null
    private var appContext: Context? = null

    private var pendingPreview: Pair<String, PreviewPlayback>? = null

    fun offerPreview(intent: Intent, preview: PreviewPlayback) {
        cancelPreviewTransfer()
        val token = java.util.UUID.randomUUID().toString()
        intent.putExtra("preview_transfer", token)
        pendingPreview = token to preview
        handler.postDelayed({
            if (pendingPreview?.first == token) cancelPreviewTransfer()
        }, 3_000)
    }

    fun takePreview(intent: Intent): PreviewPlayback? {
        val pending = pendingPreview ?: return null
        if (pending.first != intent.getStringExtra("preview_transfer")) {
            cancelPreviewTransfer()
            return null
        }
        pendingPreview = null
        intent.removeExtra("preview_transfer")
        return pending.second
    }

    fun cancelPreviewTransfer() {
        pendingPreview?.second?.release()
        pendingPreview = null
    }

    var stopTimetablePreview: (() -> Unit)? = null

    val active get() = host != null

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun changed() = listeners.toList().forEach { it() }

    fun open(activity: PlaybackActivity, target: PlaybackTarget, queue: PlaylistQueue?) {
        this.queue = queue
        stopTimetablePreview?.invoke()
        host = activity
        this.target = target
        appContext = activity.applicationContext
        failure = null
        changed()
    }

    fun closed(activity: PlaybackActivity) {
        if (host !== activity) return
        host = null
        if (!activity.isChangingConfigurations) queue = null
        target = null
        player = null
        failure = null
        inPictureInPicture = false
        hostStarted = false
        releaseSession()
        changed()
    }

    fun hostStarted(activity: PlaybackActivity, started: Boolean) {
        if (host !== activity || hostStarted == started) return
        hostStarted = started
        changed()
    }

    fun pictureInPicture(activity: PlaybackActivity, enabled: Boolean) {
        if (host !== activity || inPictureInPicture == enabled) return
        inPictureInPicture = enabled
        changed()
    }

    fun failed(activity: PlaybackActivity, message: String?) {
        if (host !== activity || failure == message) return
        failure = message
        changed()
    }

    /** Publishes a newly created player to the media session, the service and the mini player. */
    fun attach(activity: PlaybackActivity, player: ExoPlayer) {
        if (host !== activity) return
        this.player = player
        failure = null
        val context = activity.applicationContext
        val current = session
        if (current == null) {
            session = MediaSession.Builder(context, player)
                .setId(SESSION_ID)
                .setSessionActivity(sessionActivity(context))
                .setCallback(SessionCallback)
                .build()
                .also { it.setCustomLayout(ImmutableList.of(stopButton)) }
        } else if (current.player !== player) {
            current.player = player
        }
        val running = service
        if (running == null) {
            try {
                context.startService(Intent(context, PlaybackService::class.java))
            } catch (_: IllegalStateException) {
                // Background start is not allowed. The session still works while the app is visible.
            }
        } else {
            session?.let(running::addSession)
        }
        changed()
    }

    /**
     * Called after the owner released [released]. A replacement is usually attached in the same call stack
     * (quality change, caption resync); only tear the session down when none arrives.
     */
    fun detach(activity: PlaybackActivity, released: ExoPlayer) {
        if (host !== activity || player !== released) return
        player = null
        handler.post {
            if (player == null) {
                releaseSession()
                changed()
            }
        }
    }

    /** Explicit stop by the user (mini player ×, notification stop, PiP dismissed, task swiped). */
    fun stop() {
        val activity = host
        if (activity == null) {
            releaseSession()
            return
        }
        activity.stopFromOutside()
    }

    fun expandIntent(context: Context): Intent? = target?.let { PlaybackActivity.intent(context, it) }

    internal fun serviceCreated(created: PlaybackService) {
        service = created
        val current = session
        if (current == null) created.stopSelf() else created.addSession(current)
    }

    internal fun serviceDestroyed(destroyed: PlaybackService) {
        if (service === destroyed) service = null
    }

    internal fun sessionFor(): MediaSession? = session

    internal fun taskRemoved(rootIntent: Intent?) {
        val playerTask = rootIntent?.component?.className == PlaybackActivity::class.java.name
        // Swiping the app away from recents ends playback, as YouTube does. A PiP window stays alive when
        // only the main screen's task is removed.
        if (playerTask || !inPictureInPicture) stop()
    }

    private fun releaseSession() {
        val current = session ?: return
        session = null
        val running = service
        service = null
        running?.removeSession(current)
        current.release()
        running?.stopSelf()
        if (running == null) appContext?.let { it.stopService(Intent(it, PlaybackService::class.java)) }
    }

    private fun sessionActivity(context: Context): PendingIntent {
        val intent = expandIntent(context) ?: Intent(context, MainActivity::class.java)
        return PendingIntent.getActivity(context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private const val SESSION_ID = "konomitv-playback"
    private const val ACTION_STOP = "jp.qko.konomitvviewer.STOP"
    private val stopCommand = SessionCommand(ACTION_STOP, Bundle.EMPTY)
    private val stopButton = CommandButton.Builder()
        .setDisplayName("停止")
        .setIconResId(R.drawable.ic_playback_close)
        .setSessionCommand(stopCommand)
        .build()

    /** Only play/pause and stop are offered outside the app; seeking stays in the player screen. */
    private val remotePlayerCommands = Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA,
        Player.COMMAND_GET_AUDIO_ATTRIBUTES,
        Player.COMMAND_GET_VOLUME,
        Player.COMMAND_GET_DEVICE_VOLUME,
        Player.COMMAND_GET_TRACKS,
    ).build()

    private object SessionCallback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(stopCommand).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setAvailablePlayerCommands(remotePlayerCommands)
                .setCustomLayout(ImmutableList.of(stopButton))
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACTION_STOP) {
                handler.post { stop() }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
        }
    }
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    override fun onCreate() {
        super.onCreate()
        PlaybackSessions.serviceCreated(this)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = PlaybackSessions.sessionFor()

    override fun onTaskRemoved(rootIntent: Intent?) {
        PlaybackSessions.taskRemoved(rootIntent)
    }

    override fun onDestroy() {
        PlaybackSessions.serviceDestroyed(this)
        super.onDestroy()
    }
}

internal fun PlaybackTarget.sameContent(other: PlaybackTarget?): Boolean = when (this) {
    is PlaybackTarget.Live -> other is PlaybackTarget.Live && other.channelId == channelId
    is PlaybackTarget.Recording -> other is PlaybackTarget.Recording && other.programId == programId
}
