package jp.qko.konomitvviewer

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.hls.HlsDataSourceFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TimeBar
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.mediarouter.app.MediaRouteButton
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class PlaybackActivity : AppCompatActivity() {
    private val viewer get() = application as ViewerApplication
    private lateinit var target: PlaybackTarget
    private lateinit var quality: PlaybackQuality
    private var qualityCooldownUntil = 0L
    private var cellular = false
    private val recording get() = if (::target.isInitialized) target as? PlaybackTarget.Recording else null

    private lateinit var root: LinearLayout
    private lateinit var stage: FrameLayout
    private lateinit var topControls: LinearLayout
    private lateinit var bottomControls: LinearLayout
    private lateinit var toolbarTitle: TextView
    private lateinit var toolbar: LinearLayout
    private lateinit var transportControls: LinearLayout
    private lateinit var portrait: LinearLayout
    private lateinit var portraitControls: LinearLayout
    private var landscapeButtonMinWidth = 0
    private var landscapeButtonPadding = 0
    private lateinit var backButton: MaterialButton
    private lateinit var commentOptions: MaterialButton
    private lateinit var commentControls: LinearLayout
    private lateinit var commentScroll: HorizontalScrollView
    private lateinit var portraitCommentActions: LinearLayout
    private var programPanel: LiveProgramPanel? = null
    private var portraitLive = false
    private var channelInfo: LiveChannel? = null
    private var channelUpdates: Job? = null
    private var edcb = false
    private var reserving = false
    private var reservedProgram: LiveProgram? = null
    private var recordingPrompt: AlertDialog? = null

    private lateinit var video: PlayerView
    private lateinit var controls: FrameLayout
    private lateinit var fullscreenButton: MaterialButton
    private var remoteControls = false
    private val hideControls = Runnable {
        if (hasWindowFocus() && !clipMode) hideRemoteControls()
    }
    private var channelCatalog = emptyList<LiveChannel>()
    private var pendingChannelId: String? = null
    private var channelSwitchJob: Job? = null
    private var remoteChannelSwitch = false
    private lateinit var channelBanner: TextView
    private lateinit var qualityButton: MaterialButton
    private lateinit var playPause: MaterialButton
    private lateinit var rewind: MaterialButton
    private lateinit var forward: MaterialButton
    private lateinit var timeBar: DefaultTimeBar
    private lateinit var timeLabel: TextView
    private lateinit var feedback: LinearLayout
    private lateinit var status: TextView
    private lateinit var retry: MaterialButton

    private lateinit var playbackOverlay: PlaybackOverlay
    private lateinit var postButton: MaterialButton
    private var captionsEnabled = false
    private var commentsEnabled = false
    private var captions: CaptionPlayback? = null
    private var overlayUpdates: Job? = null
    private var commentLoad: Job? = null
    private var liveJikkyo: LiveJikkyoSession? = null
    private var liveProgramStart: Instant? = null
    private var liveCommentOffset: Double? = null
    private var player: ExoPlayer? = null
    private var engine: StartupPlayback? = null
    private var qualityGoal: PlaybackQuality? = null
    private var playbackListener: Player.Listener? = null
    private var bandwidthListener: AnalyticsListener? = null
    private var tuneListener: TuneTiming? = null
    private var pendingTuneStart: Long? = null
    private var cast: PlaybackCast? = null
    private var castPrompt: AlertDialog? = null
    private var castProgress: Job? = null
    private val remotePlayer get() = cast?.remote
    private val activePlayer get(): Player? = remotePlayer ?: player
    private var calls: PlaybackCalls? = null
    private var keepAlive: Job? = null
    private var progress: Job? = null
    private var startWatchdog: Job? = null
    private var position = 0L
    private var duration = C.TIME_UNSET
    private var scrubbing = false
    private var failure: String? = null
    private var startOnOpen = true
    private var historyStart: Job? = null
    private var historyUpdate: Job? = null
    private var historyIdentity: SyncIdentity? = null
    private var openedAt = 0L
    private var lastHistoryAt = 0L
    private var historyRecording = false
    private var historyReady = false
    private var historyHasPlayed = false
    private var broadcastStart: Instant? = null
    private var reportJob: Job? = null
    private var reportUnavailable = false
    private var lastReportedAt = 0L
    private var lastReportedPosition = 0.0

    private var frameRendered = false
    private var capturing = false
    private var sharingCapture = false
    private var playbackAfterShare: Boolean? = null
    private val captureStoragePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) captureFrame(save = true)
        else recordingNotice("画像を保存するにはストレージへのアクセス許可が必要です。")
    }
    private var clipPanel: ClipPanel? = null
    private lateinit var captureRow: LinearLayout
    private var clipMode = false
    private var clipJob: Job? = null
    private var lastClip: ExportedClip? = null
    private var pendingClipShare: ExportedClip? = null
    private var pendingClipSave: ClipRange? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private lateinit var pipButton: MaterialButton
    private val pipSupported by lazy {
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }
    private var inPip = false
    /** Set while this screen starts another activity itself, so leaving it does not turn into PiP. */
    private var pipSuppressed = false
    private var pipState: String? = null
    private val pipControl = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_PIP_PLAY_PAUSE) togglePlayback()
        }
    }
    /** Set when a different channel/recording arrives through onNewIntent and the screen is rebuilt for it. */
    private var switchingTarget = false
    private val clipStoragePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val range = pendingClipSave
        pendingClipSave = null
        if (granted && range != null) exportClip(range, share = false)
        else if (!granted) recordingNotice("動画を保存するにはストレージへのアクセス許可が必要です。")
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // A switch to another channel/recording rebuilds this screen; it must start fresh, not restore the old one.
        val next = state?.takeIf { it.getBoolean(STATE_SWITCH) }?.let { bundleIntent(it) }
        if (next != null) intent = next
        val savedInstanceState = state?.takeUnless {
            it.getBoolean(STATE_SWITCH) && next?.getBooleanExtra(EXTRA_REMOTE_SWITCH, false) != true
        }
        target = targetFrom(intent) ?: run {
            finish()
            return
        }
        val queue = if (savedInstanceState != null) PlaybackSessions.queue else
            intent.getStringExtra(PLAYLIST_ID)?.let { Playlists(this).find(it) }
                ?.items?.takeIf { it.isNotEmpty() }?.let { PlaylistQueue(it) }
        if (queue != null) target = queue.current.target()
        PlaybackSessions.open(this, target, queue)
        ContextCompat.registerReceiver(this, pipControl, IntentFilter(ACTION_PIP_PLAY_PAUSE),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leavePlayer()
        })
        if (savedInstanceState == null) requestNotificationPermission()
        cellular = savedInstanceState?.getBoolean("cellular") ?: isCellular()
        quality = viewer.settings.playbackQuality(recording != null, cellular)
        savedInstanceState?.getString("quality_base")?.takeIf { it in playbackQualities }?.let {
            quality = PlaybackQuality(it, savedInstanceState.getBoolean("quality_hevc"), savedInstanceState.getBoolean("quality_24fps"))
        }
        qualityCooldownUntil = savedInstanceState?.getLong("quality_cooldown_until") ?: 0L
        position = if (next == null) savedInstanceState?.getLong("position") ?: 0L else 0L
        startOnOpen = next != null || savedInstanceState?.getBoolean("autoplay") != false
        captionsEnabled = savedInstanceState?.getBoolean("captions", false) ?: false
        commentsEnabled = savedInstanceState?.getBoolean("comments", false) ?: false
        openedAt = SystemClock.elapsedRealtime()
        historyIdentity = viewer.sync.identity
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        createViews()
        savedInstanceState?.let { requestedOrientation = it.getInt("orientation", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) }
        applyOrientation(resources.configuration)
        if (next?.getBooleanExtra(EXTRA_REMOTE_SWITCH, false) == true) {
            showChannelBanner()
            controls.isVisible = false
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val next = targetFrom(intent) ?: return
        // Same channel/recording (mini player tap, notification tap): just come back to the running playback.
        if (!::target.isInitialized || (next.sameContent(target) && !intent.hasExtra(PLAYLIST_ID))) return
        switchingTarget = true
        pendingSwitch = intent
        recreate()
    }

    private var pendingSwitch: Intent? = null

    @Suppress("DEPRECATION")
    private fun bundleIntent(state: Bundle): Intent? = state.getParcelable(STATE_SWITCH_INTENT)

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) return
        val preferences = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        if (preferences.getBoolean(KEY_NOTIFICATION_ASKED, false)) return
        preferences.edit().putBoolean(KEY_NOTIFICATION_ASKED, true).apply()
        pipSuppressed = true
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onStart() {
        super.onStart()
        if (!::target.isInitialized) return
        val kept = player
        if (kept != null) {
            // Playback continued in the background or in the mini player; take the video surface back.
            video.player = null
            video.player = kept
        }
        PlaybackSessions.hostStarted(this, true)
        if (!channelBanner.isVisible) showControls()
        startJikkyo()
        startChannelUpdates()
        if (kept != null) {
            playbackAfterShare = null
            render()
            return
        }
        val resumeAfterShare = playbackAfterShare
        playbackAfterShare = null
        if (resumeAfterShare != null) {
            startPlayback(play = resumeAfterShare, seekPosition = position)
        } else if (startOnOpen) {
            startOnOpen = false
            val item = recording
            val queue = PlaybackSessions.queue
            if (queue != null) {
                playQueue(queue, position)
            } else if (item != null && (viewer.sync.enabled || originalTimeEnabled) && position == 0L) {
                historyStart = lifecycleScope.launch {
                    withTimeoutOrNull(2_000) {
                        val program = optionalRequest { viewer.api.fetchVideo(item.programId) }
                        broadcastStart = program?.recorded_video?.recording_start_time?.let(::parseInstant)
                        historyReady = program != null
                        historyRecording = program?.recorded_video?.status == "Recording"
                        if (viewer.sync.enabled && !historyRecording) {
                            val saved = optionalRequest { viewer.sync.lastPosition(item.programId) }
                                ?: program?.let { (it.watched_ratio ?: 0.0) * it.duration } ?: 0.0
                            val floor = (program?.recording_start_margin ?: 0.0) + 2
                            val limit = program?.duration ?: Double.POSITIVE_INFINITY
                            if (saved > floor && saved < limit - 10) position = (maxOf(saved - 10, floor) * 1000).toLong()
                        }
                    }
                    startPlayback(play = true)
                }
            } else {
                val preview = PlaybackSessions.takePreview(intent)
                val desired = quality
                if (preview != null) quality = PlaybackQuality("480p", false, false)
                else if (recording == null && viewer.settings.stagedStartupEnabled) quality = desired.startupQuality()
                qualityGoal = desired.takeIf { it != quality }
                startPlayback(play = true, preview = preview)
            }
        } else {
            render()
        }
    }

    override fun onResume() {
        super.onResume()
        pipSuppressed = false
        cast?.checkConnected()
        updatePip(force = true)
        sharingCapture = false
        pendingClipShare?.let { clip ->
            pendingClipShare = null
            shareClip(clip)
        }
    }

    override fun onStop() {
        if (sharingCapture) playbackAfterShare = player?.playWhenReady
        sharingCapture = false
        channelSwitchJob?.cancel()
        pendingChannelId = null
        if (::controls.isInitialized) controls.removeCallbacks(hideControls)
        recordingPrompt?.dismiss()
        recordingPrompt = null
        commentLoad?.cancel()
        liveJikkyo?.close()
        liveJikkyo = null
        if (!::target.isInitialized) return super.onStop()
        if (isFinishing) PlaybackSessions.closed(this) else PlaybackSessions.hostStarted(this, false)
        if (continuesInBackground()) {
            // Home, screen off, another app, or the mini player: keep playing (audio + media notification).
            // The player, keep-alive, history and channel updates keep running until the user stops playback.
            playbackAfterShare = null
            super.onStop()
            return
        }
        channelUpdates?.cancel()
        historyStart?.cancel()
        saveFinalHistory()
        releasePlayback()
        super.onStop()
    }

    private fun continuesInBackground() =
        !isFinishing && !switchingTarget && !isChangingConfigurations && activePlayer != null && failure == null

    override fun onDestroy() {
        if (::target.isInitialized) {
            if (activePlayer != null) {
                saveFinalHistory()
                releasePlayback()
            }
            castProgress?.cancel()
            castPrompt?.dismiss()
            cast?.release()
            PlaybackSessions.closed(this)
            unregisterReceiver(pipControl)
        }
        super.onDestroy()
    }

    /** Ends playback on request from outside the screen (mini player ×, notification stop, PiP closed). */
    internal fun stopFromOutside() {
        if (isFinishing || isDestroyed) return
        channelUpdates?.cancel()
        historyStart?.cancel()
        saveFinalHistory()
        releasePlayback()
        cast?.end()
        PlaybackSessions.closed(this)
        finish()
    }

    /** 戻る / system back: keep the playback in the mini player (YouTube style) unless nothing is playing. */
    private fun leavePlayer() {
        val keep = activePlayer != null && failure == null
        if (keep && clipJob?.isActive != true && clipMode) closeClipMode()
        if (inPip) return finish()
        showMainScreen()
        if (!keep) finish()
    }

    private fun showMainScreen(recordings: Boolean = false) {
        val main = packageManager.getLaunchIntentForPackage(packageName) ?: Intent(this, MainActivity::class.java)
        if (recordings) {
            main.putExtra(MainActivity.SHOW_RECORDINGS, true)
            main.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        main.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
            Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        startInternal(main)
    }

    /** Starts one of our own screens/sheets without the system treating it as "user left": no auto PiP. */
    private fun startInternal(intent: Intent) {
        pipSuppressed = true
        updatePip()
        try {
            startActivity(intent)
        } catch (error: Exception) {
            pipSuppressed = false
            updatePip()
            throw error
        }
    }

    private fun saveFinalHistory() {
        val item = recording
        if (item != null && historyHasPlayed && viewer.sync.enabled && viewer.sync.identity == historyIdentity && !historyRecording) {
            val seconds = currentPosition() / 1000.0
            val register = SystemClock.elapsedRealtime() - openedAt >= 30_000
            val account = historyIdentity
            val previous = historyUpdate
            viewer.background.launch {
                previous?.join()
                if (viewer.sync.enabled && viewer.sync.identity == account) {
                    optionalRequest { viewer.sync.savePosition(item.programId, seconds, register) }
                }
            }
            historyHasPlayed = false
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (switchingTarget) {
            outState.putBoolean(STATE_SWITCH, true)
            outState.putParcelable(STATE_SWITCH_INTENT, pendingSwitch)
            if (!remoteChannelSwitch) {
                super.onSaveInstanceState(outState)
                return
            }
        }
        outState.putInt("orientation", requestedOrientation)
        outState.putLong("position", currentPosition())
        if (::quality.isInitialized) {
            val savedQuality = qualityGoal ?: quality
            outState.putString("quality_base", savedQuality.base)
            outState.putBoolean("quality_hevc", savedQuality.hevc)
            outState.putBoolean("quality_24fps", savedQuality.fps24)
            outState.putLong("quality_cooldown_until", qualityCooldownUntil)
        }
        outState.putBoolean("autoplay", (activePlayer?.playWhenReady ?: playbackAfterShare) == true ||
            (PlaybackSessions.queue != null && historyStart?.isActive == true))
        outState.putBoolean("cellular", cellular)
        outState.putBoolean("captions", captionsEnabled)
        outState.putBoolean("comments", commentsEnabled)
        super.onSaveInstanceState(outState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientation(newConfig)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ enters PiP by itself through setAutoEnterEnabled.
        if (Build.VERSION.SDK_INT < 31 && pipAllowed()) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (!::controls.isInitialized) return
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            // The PiP window was closed (not expanded): stop like YouTube does.
            inPip = false
            stopFromOutside()
            return
        }
        inPip = isInPictureInPictureMode
        PlaybackSessions.pictureInPicture(this, inPip)
        controls.removeCallbacks(hideControls)
        playbackOverlay.commentsEnabled = commentsEnabled && !inPip
        playbackOverlay.invalidate()
        applyOrientation(newConfig)
        if (inPip) controls.isVisible = false else showControls()
        render()
    }

    private fun pipAllowed(): Boolean {
        val active = player ?: return false
        return pipSupported && !pipSuppressed && failure == null && active.playWhenReady &&
            active.playbackState != Player.STATE_ENDED && clipJob?.isActive != true
    }

    private fun pipRatio(): Rational {
        val size = player?.videoSize
        var width = 16
        var height = 9
        if (size != null && size.width > 0 && size.height > 0) {
            width = (size.width * size.pixelWidthHeightRatio).roundToInt()
            height = size.height
        }
        val ratio = width.toFloat() / height
        return when {
            ratio > 2.39f -> Rational(239, 100)
            ratio < 1 / 2.39f -> Rational(100, 239)
            else -> Rational(width, height)
        }
    }

    private fun videoBounds(): Rect? {
        val content = video.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: video
        val bounds = Rect()
        return bounds.takeIf { content.isShown && content.getGlobalVisibleRect(it) && !it.isEmpty }
    }

    private fun pipParams(autoEnter: Boolean): PictureInPictureParams =
        PictureInPictureParams.Builder().setAspectRatio(pipRatio()).setActions(listOf(pipPlayPause())).apply {
            videoBounds()?.let(::setSourceRectHint)
            if (Build.VERSION.SDK_INT >= 31) {
                setAutoEnterEnabled(autoEnter)
                setSeamlessResizeEnabled(true)
            }
        }.build()

    private fun pipPlaying() = player?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED } == true

    private fun pipPlayPause(): RemoteAction {
        val playing = pipPlaying()
        val label = if (playing) "一時停止" else "再生"
        val intent = PendingIntent.getBroadcast(this, 0, Intent(ACTION_PIP_PLAY_PAUSE).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val icon = Icon.createWithResource(this, if (playing) R.drawable.ic_playback_pause else R.drawable.ic_playback_play)
        return RemoteAction(icon, label, label, intent)
    }

    /** Keeps the system's PiP parameters in sync; auto-enter is on only while actually playing. */
    private fun updatePip(force: Boolean = false) {
        if (!pipSupported || isFinishing || !::video.isInitialized) return
        val auto = pipAllowed()
        val key = "$auto ${pipPlaying()} ${pipRatio()} ${videoBounds()}"
        if (!force && key == pipState) return
        pipState = key
        try {
            setPictureInPictureParams(pipParams(auto))
        } catch (_: Exception) {
            // PiP disabled by the user or unsupported window mode.
        }
    }

    private fun enterPip(): Boolean {
        if (!pipSupported || inPip || player == null || failure != null) return false
        if (clipMode && clipJob?.isActive != true) closeClipMode()
        return try {
            enterPictureInPictureMode(pipParams(pipAllowed()))
        } catch (_: Exception) {
            false
        }
    }

    private fun manualPip() {
        if (player == null || failure != null) {
            recordingNotice("再生中に使えます。")
        } else if (!enterPip()) {
            recordingNotice("ピクチャー イン ピクチャーを利用できません。端末の設定でこのアプリの許可を確認してください。")
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::controls.isInitialized) {
            applyOrientation(resources.configuration)
            scheduleControlsHide()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!::controls.isInitialized) return super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            remoteControls = false
            controls.removeCallbacks(hideControls)
        }
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            scheduleControlsHide()
        }
        return handled
    }

    private fun applyOrientation(config: Configuration) {
        if (!::fullscreenButton.isInitialized) return
        val landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
        applyLiveLayout(programPanel != null && !landscape && !inPip)
        if (recording != null) {
            for (button in listOf(backButton, qualityButton, fullscreenButton)) {
                button.minWidth = if (landscape) landscapeButtonMinWidth else 0
                val padding = if (landscape) landscapeButtonPadding else dp(8)
                button.setPaddingRelative(padding, button.paddingTop, padding, button.paddingBottom)
            }
        }
        clipPanel?.setLandscape(landscape)
        fullscreenButton.text = if (landscape) "全画面終了" else "全画面"
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (portraitLive) isAppearanceLightStatusBars = false
            if (landscape) hide(WindowInsetsCompat.Type.systemBars())
            else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun applyLiveLayout(usePortrait: Boolean) {
        if (portraitLive == usePortrait) return
        portraitLive = usePortrait
        stage.layoutParams = if (usePortrait) LinearLayout.LayoutParams(-1, -2)
            else LinearLayout.LayoutParams(-1, 0, 1f)
        root.setPadding(0, 0, 0, 0)
        controls.setPadding(0, 0, 0, 0)
        (toolbar.parent as android.view.ViewGroup).removeView(toolbar)
        (playPause.parent as android.view.ViewGroup).removeView(playPause)
        (bottomControls.parent as android.view.ViewGroup).removeView(bottomControls)
        toolbarTitle.isVisible = !usePortrait
        transportControls.isVisible = !usePortrait
        portrait.isVisible = usePortrait
        controls.isVisible = !usePortrait && !inPip
        bottomControls.setBackgroundColor(if (usePortrait) Color.TRANSPARENT else 0xA6000000.toInt())
        commentControls.removeView(commentOptions)
        commentControls.removeView(postButton)
        portraitCommentActions.removeAllViews()
        if (usePortrait) {
            portraitControls.addView(toolbar, 0, LinearLayout.LayoutParams(-1, -2))
            toolbar.addView(playPause)
            commentScroll.removeView(commentControls)
            bottomControls.removeView(commentScroll)
            bottomControls.addView(commentControls, 0, LinearLayout.LayoutParams(-1, -2))
            bottomControls.addView(portraitCommentActions, 1, LinearLayout.LayoutParams(-1, -2))
            portraitCommentActions.addView(commentOptions)
            portraitCommentActions.addView(postButton)
            portraitControls.addView(bottomControls, LinearLayout.LayoutParams(-1, -2))
        } else {
            bottomControls.removeView(portraitCommentActions)
            bottomControls.removeView(commentControls)
            commentControls.addView(commentOptions)
            commentControls.addView(postButton)
            commentScroll.addView(commentControls)
            bottomControls.addView(commentScroll, 0)
            topControls.addView(toolbar, 0)
            transportControls.addView(playPause)
            controls.addView(bottomControls, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        for (index in 0..1) {
            val toggle = commentControls.getChildAt(index) as SwitchCompat
            toggle.layoutParams = if (usePortrait) LinearLayout.LayoutParams(0, -2, 1f)
                else LinearLayout.LayoutParams(-2, -2)
            toggle.setTextColor(if (usePortrait) MaterialColors.getColor(toggle, MaterialR.attr.colorOnSurface)
                else Color.WHITE)
            toggle.maxLines = if (usePortrait) 1 else Int.MAX_VALUE
            toggle.ellipsize = if (usePortrait) TextUtils.TruncateAt.END else null
            toggle.gravity = Gravity.CENTER_VERTICAL
            toggle.minHeight = if (usePortrait) dp(40) else 0
        }
        listOf(backButton, qualityButton, fullscreenButton, pipButton, playPause, commentOptions, postButton)
            .forEach { button ->
                button.layoutParams = controlLayout(usePortrait)
                button.maxLines = if (usePortrait) 1 else Int.MAX_VALUE
                button.ellipsize = if (usePortrait) TextUtils.TruncateAt.END else null
                button.minWidth = if (usePortrait) 0 else landscapeButtonMinWidth
                val padding = if (usePortrait) dp(4) else landscapeButtonPadding
                button.setPaddingRelative(padding, button.paddingTop, padding, button.paddingBottom)
            }
        compactPipButton(usePortrait)
        ViewCompat.requestApplyInsets(root)
        scheduleControlsHide()
    }

    private fun compactPipButton(equalWidth: Boolean = false) {
        pipButton.minWidth = 0
        pipButton.minimumWidth = 0
        val padding = dp(if (equalWidth) 4 else 12)
        pipButton.setPaddingRelative(padding, pipButton.paddingTop, padding, pipButton.paddingBottom)
    }

    private fun toggleFullscreen() {
        requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun hideRemoteControls() {
        remoteControls = false
        if (remotePlayer == null) controls.isVisible = false
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::controls.isInitialized || inPip) return super.dispatchKeyEvent(event)
        val key = event.keyCode
        val navigateControls = remoteControls || clipMode || remotePlayer != null
        val action = playbackRemoteAction(key, navigateControls)
        if (action == null) {
            if (navigateControls && event.action == KeyEvent.ACTION_DOWN) scheduleControlsHide()
            return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN || switchingTarget) return true
        if (event.repeatCount > 0 && action !in repeatingRemoteActions) return true
        when (action) {
            PlaybackRemoteAction.CONTROLS -> {
                if (remoteControls && !clipMode) hideRemoteControls()
                else {
                    remoteControls = true
                    showControls()
                    (playPause.takeIf { it.isEnabled } ?: backButton).requestFocusFromTouch()
                }
            }
            PlaybackRemoteAction.TOGGLE -> togglePlayback()
            PlaybackRemoteAction.PLAY -> {
                val active = activePlayer
                if (active == null) togglePlayback()
                else if (active.playbackState == Player.STATE_ENDED && recording != null && remotePlayer == null) {
                    startPlayback(play = true, seekPosition = 0)
                } else active.play()
            }
            PlaybackRemoteAction.PAUSE -> activePlayer?.pause()
            PlaybackRemoteAction.LEFT, PlaybackRemoteAction.RIGHT -> remoteSeek(action == PlaybackRemoteAction.RIGHT, false)
            PlaybackRemoteAction.PREVIOUS, PlaybackRemoteAction.NEXT -> {
                val next = action == PlaybackRemoteAction.NEXT
                if (recording == null) changeChannel(if (next) 1 else -1)
                else remoteSeek(next, true)
            }
            PlaybackRemoteAction.UP, PlaybackRemoteAction.DOWN -> {
                if (recording == null) changeChannel(if (action == PlaybackRemoteAction.UP) -1 else 1)
            }
            PlaybackRemoteAction.CHANNEL_UP, PlaybackRemoteAction.CHANNEL_DOWN -> {
                if (recording == null) changeChannel(if (action == PlaybackRemoteAction.CHANNEL_UP) -1 else 1)
            }
        }
        if (navigateControls) scheduleControlsHide()
        return true
    }

    private fun remoteSeek(forward: Boolean, longSeek: Boolean) {
        if (recording == null) {
            recordingNotice("ライブ放送はシークできません。")
            return
        }
        val active = activePlayer ?: return
        if (!active.isCurrentMediaItemSeekable) return
        val offset = remoteSeekOffset(forward, longSeek)
        val end = active.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        val destination = (currentPosition() + offset).coerceIn(0, end)
        seekRecording(destination)
        showControls()
        updateTime(destination)
    }

    private fun changeChannel(step: Int) {
        val live = target as? PlaybackTarget.Live ?: return
        if (remotePlayer != null || castProgress?.isActive == true) return
        val kind = channelCatalog.firstOrNull { it.display_channel_id == live.channelId }?.type
        val order = live.channelOrder.ifEmpty {
            channelCatalog.filter { it.type == kind && it.is_display != false && it.is_watchable != false }
                .map { it.display_channel_id }
        }
        val index = order.indexOf(pendingChannelId ?: live.channelId)
        val next = order.getOrNull(index + step)?.takeIf { index >= 0 } ?: return
        pendingTuneStart = SystemClock.elapsedRealtime()
        pendingChannelId = next
        channelSwitchJob?.cancel()
        channelSwitchJob = lifecycleScope.launch {
            delay(240)
            if (next == live.channelId) {
                pendingTuneStart = null
                pendingChannelId = null
                return@launch
            }
            val channel = viewer.recentChannels(next)?.firstOrNull { it.display_channel_id == next }
                ?: optionalRequest { fetchLiveChannel(next) }
            val program = channel?.program_present
            val destination = PlaybackTarget.Live(next, channel?.displayName ?: next, program?.title,
                program?.start_time, order)
            pendingSwitch = intent(this@PlaybackActivity, destination).putExtra(EXTRA_REMOTE_SWITCH, true)
                .putExtra(EXTRA_TUNE_START, pendingTuneStart ?: SystemClock.elapsedRealtime())
            remoteChannelSwitch = true
            switchingTarget = true
            releasePlayback()
            recreate()
        }
    }

    private fun showChannelBanner() {
        val live = target as? PlaybackTarget.Live ?: return
        channelBanner.text = listOfNotNull(live.title, live.program).joinToString("  ·  ")
        channelBanner.isVisible = true
        channelBanner.postDelayed({ channelBanner.isVisible = false }, 3_500)
    }

    private fun showControls() {
        if (inPip) return
        controls.isVisible = !portraitLive
        scheduleControlsHide()
    }

    private fun scheduleControlsHide() {
        controls.removeCallbacks(hideControls)
        if (!clipMode && hasWindowFocus() && (remoteControls || (!portraitLive && controls.isVisible && remotePlayer == null))) {
            controls.postDelayed(hideControls, 4_000)
        }
    }

    private fun createViews() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        stage = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val height = if (portraitLive) {
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec) * 9 / 16, MeasureSpec.EXACTLY)
                } else heightMeasureSpec
                super.onMeasure(widthMeasureSpec, height)
            }
        }.apply { setBackgroundColor(Color.BLACK) }
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        video = PlayerView(this).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            contentDescription = "再生操作を表示"
            setOnClickListener { showControls() }
            isFocusable = false
        }
        stage.addView(video, FrameLayout.LayoutParams(-1, -1))
        playbackOverlay = PlaybackOverlay(this).apply { commentsEnabled = this@PlaybackActivity.commentsEnabled }
        video.overlayFrameLayout?.addView(playbackOverlay, -1, -1)

        controls = FrameLayout(this)
        topControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xA6000000.toInt())
        }
        bottomControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xA6000000.toInt())
        }
        controls.addView(topControls, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        controls.addView(bottomControls, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        backButton = button("戻る") { leavePlayer() }
        landscapeButtonMinWidth = backButton.minWidth
        landscapeButtonPadding = backButton.paddingStart
        toolbar.addView(backButton)
        toolbarTitle = TextView(this).apply {
            text = playbackTitle()
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        toolbar.addView(toolbarTitle, LinearLayout.LayoutParams(0, -2, 1f))
        qualityButton = button("") { showQualities() }
        toolbar.addView(qualityButton)
        fullscreenButton = button("全画面") { toggleFullscreen() }
        toolbar.addView(fullscreenButton)
        // Icon only, so the title keeps its room in the portrait toolbar.
        pipButton = button("") { manualPip() }.apply {
            contentDescription = "ピクチャー イン ピクチャー"
            setIconResource(R.drawable.ic_playback_pip)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            iconPadding = 0
            isVisible = pipSupported
        }
        compactPipButton()
        toolbar.addView(pipButton)
        val castButton = MediaRouteButton(ContextThemeWrapper(this, R.style.ThemeOverlay_Viewer_CastButton))
        toolbar.addView(castButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        topControls.addView(toolbar)
        (target as? PlaybackTarget.Live)?.program?.takeIf { it.isNotBlank() }?.let { program ->
            topControls.addView(TextView(this).apply {
                text = program
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(16), 0, dp(16), dp(8))
                setTextColor(Color.WHITE)
            })
        }

        commentOptions = button("実況設定") { showCommentOptions() }
        postButton = button("投稿", primary = true) { showPostDialog() }.apply { isVisible = false }
        commentControls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(playbackSwitch("字幕", captionsEnabled) { enabled ->
                captionsEnabled = enabled
                captions?.reset(enabled)
                playbackOverlay.captions = emptyList()
                playbackOverlay.invalidate()
                if (enabled && recording != null) player?.let { active ->
                    startPlayback(active.playWhenReady, active.currentPosition)
                }
            })
            addView(playbackSwitch("実況", commentsEnabled) { enabled ->
                commentsEnabled = enabled
                playbackOverlay.commentsEnabled = enabled
                playbackOverlay.invalidate()
            })
            addView(commentOptions)
            addView(postButton)
        }
        if (target is PlaybackTarget.Live) {
            commentScroll = HorizontalScrollView(this).apply {
                isFillViewport = true
                isHorizontalScrollBarEnabled = false
                addView(commentControls)
            }
            bottomControls.addView(commentScroll)
        } else {
            bottomControls.addView(commentControls)
        }
        status = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        retry = button("再試行", primary = true) {
            if (remotePlayer != null) stopFromOutside() else startPlayback(play = true)
        }
        feedback = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xA6000000.toInt())
                cornerRadius = dp(Radius.CONTAINER).toFloat()
            }
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(status)
            addView(retry)
        }
        stage.addView(feedback, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        timeBar = DefaultTimeBar(this).apply {
            addListener(object : TimeBar.OnScrubListener {
                override fun onScrubStart(bar: TimeBar, position: Long) {
                    scrubbing = true
                    updateTime(position)
                }

                override fun onScrubMove(bar: TimeBar, position: Long) = updateTime(position)

                override fun onScrubStop(bar: TimeBar, position: Long, canceled: Boolean) {
                    scrubbing = false
                    if (!canceled) seekRecording(position)
                    render()
                }
            })
        }
        timeLabel = TextView(this).apply {
            textSize = 12f
            setPadding(0, dp(4), 0, 0)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        if (recording != null) {
            bottomControls.addView(timeBar, LinearLayout.LayoutParams(-1, dp(32)).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
            })
            bottomControls.addView(timeLabel)
        }

        rewind = button("10秒戻す") { seekRecording(currentPosition() - 10_000) }
        forward = button("30秒送る") { seekRecording(currentPosition() + 30_000) }
        playPause = button("再生", primary = true) { togglePlayback() }
        transportControls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            if (recording != null) addView(rewind)
            addView(playPause)
            if (recording != null) addView(forward)
        }
        bottomControls.addView(transportControls)
        recording?.let {
            createClipPanel()
            monitorCommercials(it.programId)
        }
        captureRow = captureControls()
        bottomControls.addView(captureRow)
        stage.addView(controls, FrameLayout.LayoutParams(-1, -1))
        channelBanner = TextView(this).apply {
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xDD45237B.toInt())
                cornerRadius = dp(Radius.CONTAINER).toFloat()
            }
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isVisible = false
        }
        stage.addView(channelBanner, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(30)
        })
        (target as? PlaybackTarget.Live)?.let { live ->
            portraitControls = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainerLow))
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            portraitCommentActions = LinearLayout(this).apply { gravity = Gravity.CENTER }
            portrait = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(com.google.android.material.color.MaterialColors.getColor(
                    this, MaterialR.attr.colorSurface, Color.BLACK))
                addView(portraitControls, LinearLayout.LayoutParams(-1, -2))
            }
            programPanel = LiveProgramPanel(this, live, ::confirmRecording).also {
                portrait.addView(it, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            portrait.isVisible = false
            root.addView(portrait, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val padding = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val paddedView = if (portraitLive) root else controls
            paddedView.setPadding(padding.left, padding.top, padding.right, padding.bottom)
            insets
        }
        setContentView(root)
        window.showRemoteFocus()
        status.setPadding(0, 0, 0, dp(8))
        cast = runCatching {
            PlaybackCast(this, castButton, ::offerCast, ::restoreAfterCast, ::render)
        }.getOrNull()
        castButton.setAlwaysVisible(cast != null)
        castButton.isVisible = cast != null
        render()
    }

    private fun controlLayout(equalWidth: Boolean) =
        LinearLayout.LayoutParams(if (equalWidth) 0 else -2, -2, if (equalWidth) 1f else 0f).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        }

    private fun button(label: String, primary: Boolean = false, action: () -> Unit) =
        MaterialButton(this, null, if (primary) MaterialR.attr.materialButtonStyle else R.attr.viewerTonalButtonStyle).apply {
            text = label
            layoutParams = controlLayout(equalWidth = false)
            setOnClickListener { action() }
        }

    private fun captureControls() = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        if (recording != null) addView(button("切り抜き") { openClipMode() })
        addView(button("キャプチャ") { captureFrame(save = false) })
        addView(button("画像を保存") {
            if (Build.VERSION.SDK_INT < 29 &&
                checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            ) {
                captureStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                captureFrame(save = true)
            }
        })
    }

    private fun captureFrame(save: Boolean) {
        if (capturing) return
        val surface = video.videoSurfaceView as? SurfaceView
        val active = player
        val frame = surface?.holder?.surfaceFrame
        if (active == null || !frameRendered || failure != null || surface?.holder?.surface?.isValid != true ||
            frame == null || frame.isEmpty
        ) {
            recordingNotice("映像をキャプチャできませんでした。")
            return
        }

        val shareText = shareText()
        val bitmap = Bitmap.createBitmap(frame.width(), frame.height(), Bitmap.Config.ARGB_8888)
        capturing = true
        try {
            PixelCopy.request(surface, bitmap, { result ->
                if (result == PixelCopy.SUCCESS && player === active &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) {
                    exportCapture(bitmap, save, shareText)
                } else {
                    bitmap.recycle()
                    capturing = false
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        recordingNotice("映像をキャプチャできませんでした。")
                    }
                }
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            bitmap.recycle()
            capturing = false
            recordingNotice("映像をキャプチャできませんでした。")
        }
    }

    private fun exportCapture(bitmap: Bitmap, save: Boolean, shareText: String) {
        lifecycleScope.launch {
            try {
                if (save) {
                    withContext(Dispatchers.IO) { saveCapture(applicationContext, bitmap) }
                    recordingNotice("画像を Pictures/KonomiTV に保存しました。")
                } else {
                    val uri = withContext(Dispatchers.IO) { cacheCapture(applicationContext, bitmap) }
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        startInternal(captureChooser(uri, shareText))
                        sharingCapture = true
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                recordingNotice(if (save) "画像を保存できませんでした。" else "画像を共有できませんでした。")
            } finally {
                bitmap.recycle()
                capturing = false
            }
        }
    }

    private fun shareText() = when (val item = target) {
        is PlaybackTarget.Live -> {
            val channel = channelInfo
            val program = if (channel == null) item.program else channel.program_present?.title
            listOf(channel?.displayName ?: item.title, program)
        }
        is PlaybackTarget.Recording -> listOf(item.channelName, item.title)
    }.filterNotNull().filter { it.isNotBlank() }.plus("#KonomiTV").joinToString(" ")

    private fun createClipPanel() {
        val panel = ClipPanel(
            this,
            button = { label, primary, action -> button(label, primary, action) },
            position = ::currentPosition,
            duration = { player?.duration?.takeIf { it != C.TIME_UNSET } ?: duration },
            seek = ::seekRecording,
            export = ::exportClip,
            cancelExport = {
                clipJob?.cancel()
                recordingNotice("切り抜きの書き出しを中止しました。")
            },
            close = ::closeClipMode,
        )
        panel.isVisible = false
        panel.setLandscape(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        clipPanel = panel
        bottomControls.addView(panel, LinearLayout.LayoutParams(-1, -2))
    }

    private fun openClipMode() {
        val panel = clipPanel ?: return
        val active = player
        val length = active?.duration ?: C.TIME_UNSET
        if (active == null || failure != null || length == C.TIME_UNSET || length <= 0 || !active.isCurrentMediaItemSeekable) {
            recordingNotice("再生が始まってから切り抜きを開始してください。")
            return
        }
        clipMode = true
        panel.open()
        panel.isVisible = true
        commentControls.isVisible = false
        captureRow.isVisible = false
        controls.removeCallbacks(hideControls)
        controls.isVisible = true
    }

    private fun closeClipMode() {
        val panel = clipPanel ?: return
        clipJob?.cancel()
        clipMode = false
        panel.isVisible = false
        commentControls.isVisible = true
        captureRow.isVisible = true
        scheduleControlsHide()
    }

    private fun exportClip(range: ClipRange, share: Boolean) {
        val item = recording ?: return
        val panel = clipPanel ?: return
        if (clipJob?.isActive == true || range.problem != null) return
        if (!share && Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingClipSave = range
            clipStoragePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        // Clips are posted to SNS, so request H.264 even when playback uses HEVC.
        val clipQuality = quality.copy(hevc = false).apiValue
        val cached = lastClip?.takeIf { it.range == range && it.quality == clipQuality && it.file.isFile }
        player?.pause()
        clipJob = lifecycleScope.launch {
            var exported = cached != null
            try {
                val clip = cached ?: run {
                    var stage = "書き出し中…"
                    panel.showProgress(stage)
                    exportRecordingClip(applicationContext, viewer.api, item.programId, clipQuality, range,
                        onReencode = {
                            stage = "再エンコードして書き出し中…"
                            panel.showProgress(stage)
                        },
                        onProgress = { percent -> panel.showProgress("$stage $percent%") },
                    ).also { result ->
                        lastClip?.takeIf { it.file != result.file }?.file?.delete()
                        lastClip = result
                    }
                }
                exported = true
                panel.showProgress(null)
                if (share) {
                    shareClip(clip)
                } else {
                    withContext(Dispatchers.IO) { saveClip(applicationContext, clip) }
                    recordingNotice("動画を Movies/KonomiTV に保存しました。")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                recordingNotice(if (exported) "動画を保存できませんでした。"
                    else "切り抜きを書き出せませんでした。接続先とネットワークを確認してください。")
            } finally {
                panel.showProgress(null)
            }
        }
    }

    private fun shareClip(clip: ExportedClip) {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            pendingClipShare = clip
            return
        }
        try {
            startInternal(captureChooser(clipUri(applicationContext, clip), shareText(), CLIP_MIME_TYPE))
            sharingCapture = true
        } catch (_: Exception) {
            recordingNotice("動画を共有できませんでした。")
        }
    }

    private fun showQualities() {
        val menu = PopupMenu(this, qualityButton)
        playbackQualities.forEachIndexed { index, base ->
            menu.menu.add(1, index, index, base).isChecked = base == quality.base
        }
        menu.menu.setGroupCheckable(1, true, true)
        menu.menu.add(0, OPTIONS, playbackQualities.size, "画質オプション")
        menu.setOnMenuItemClickListener { item ->
            if (item.itemId == OPTIONS) showQualityOptions()
            else selectQuality(quality.copy(base = playbackQualities[item.itemId]))
            true
        }
        menu.show()
    }

    private fun showQualityOptions() {
        val options = booleanArrayOf(quality.hevc, quality.fps24)
        MaterialAlertDialogBuilder(this)
            .setTitle("画質オプション")
            .setMultiChoiceItems(arrayOf("通信節約（HEVC）", "24fps（1080p-60fps を除く）"), options) { _, index, enabled ->
                options[index] = enabled
            }
            .setNegativeButton("キャンセル", null)
            .setPositiveButton("適用") { _, _ ->
                selectQuality(quality.copy(hevc = options[0], fps24 = options[1]))
            }
            .showWithRemoteFocus()
    }

    private fun selectQuality(selected: PlaybackQuality, automatic: Boolean = false) {
        qualityGoal = null
        if (!automatic) viewer.settings.savePlaybackQuality(recording != null, cellular, selected)
        if (selected == quality) return
        val changedStream = quality.apiValue != selected.apiValue
        quality = selected
        qualityCooldownUntil = SystemClock.elapsedRealtime() + QUALITY_COOLDOWN_MS
        if (changedStream) {
            startPlayback(play = player?.playWhenReady ?: true)
        } else {
            render()
        }
    }

    private fun offerCast() {
        if (castPrompt != null || isFinishing || switchingTarget || remotePlayer != null || inPip) return
        if (clipJob?.isActive == true || capturing || sharingCapture) {
            recordingNotice("保存操作が終わってからキャストしてください。")
            cast?.end()
            return
        }
        val live = recording == null
        val input = if (live) EditText(this).apply {
            hint = "KTV-M3U のチャンネル別 HLS URL"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            isSaveEnabled = false
        } else null
        var submitted = false
        val dialog = AlertDialog.Builder(this)
            .setTitle("テレビで再生")
            .setMessage(
                "スマホとテレビを同じ LAN に接続してください。スマホが配信を中継します。" +
                    "Tailscale や公開ドメインの URL にテレビから直接接続できない場合も、スマホから配信元に接続できれば中継できます。" +
                    if (live) "\n\n視聴中のチャンネルの .m3u8 URL を入力してください。" else ""
            )
            .setNegativeButton("キャンセル", null)
            .setPositiveButton("キャスト", null)
            .apply { input?.let { setView(it) } }
            .create()
        castPrompt = dialog
        dialog.setOnDismissListener {
            castPrompt = null
            input?.text?.clear()
            if (!submitted && !isDestroyed && !isFinishing) cast?.end()
        }
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.window?.showRemoteFocus()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val url = input?.text?.toString()?.trim()?.toHttpUrlOrNull()
            if (live && (url == null || !url.encodedPath.endsWith(".m3u8", ignoreCase = true) ||
                    url.username.isNotEmpty() || url.password.isNotEmpty())) {
                input?.error = "HTTP(S) の .m3u8 URL を入力してください。"
                return@setOnClickListener
            }
            submitted = true
            dialog.dismiss()
            beginCast(url)
        }
    }

    private fun beginCast(liveUrl: HttpUrl?) {
        val controller = cast ?: return
        val api = viewer.api
        val item = recording
        // AVC is supported on more Cast receivers than the handset's optional HEVC profile.
        val profile = quality.copy(hevc = false).apiValue
        val session = UUID.randomUUID().toString()
        val url = liveUrl ?: try {
            api.recordingPlaylist(requireNotNull(item).programId, profile, session)
        } catch (_: ApiError.NotConfigured) {
            recordingNotice("マイページで接続先 URL を設定してください。")
            controller.end()
            return
        }
        val started = controller.start(
            target.title, url, if (item == null) emptyMap() else api.playbackHeaders(),
            item == null, currentPosition(), player?.playWhenReady ?: true,
        ) {
            historyStart?.cancel()
            startOnOpen = false
            if (clipMode) closeClipMode()
            releasePlayback()
            failure = null
        }
        if (!started) {
            recordingNotice("中継を開始できません。同じ LAN への接続を確認してください。")
            controller.end()
            return
        }
        if (item != null) {
            keepAlive = lifecycleScope.launch {
                while (isActive) {
                    optionalRequest { api.keepRecordingAlive(item.programId, profile, session) }
                    delay(10_000)
                }
            }
        }
        castProgress = lifecycleScope.launch {
            val deadline = SystemClock.elapsedRealtime() + 45_000
            while (isActive) {
                controller.sample()
                if (!scrubbing) updateTime()
                if (remotePlayer?.isPlaying == true) {
                    updateHistory()
                    reportProgress()
                }
                if (SystemClock.elapsedRealtime() >= deadline) controller.failIfNotReady()
                delay(250)
            }
        }
        showControls()
    }

    private fun restoreAfterCast(at: Long, play: Boolean, failed: Boolean) {
        castProgress?.cancel()
        castProgress = null
        if (isFinishing || switchingTarget || isDestroyed) return
        if (failed) recordingNotice("テレビで再生できませんでした。LAN 接続と配信元の HLS URL・認証を確認してください。")
        startPlayback(play, at)
        showControls()
    }

    private fun togglePlayback() {
        if (historyStart?.isActive == true) return
        remotePlayer?.let { remote ->
            if (remote.playbackState == Player.STATE_ENDED && remote.isCurrentMediaItemSeekable) remote.seekTo(0)
            if (remote.playWhenReady) remote.pause() else remote.play()
            return
        }
        val active = player
        when {
            active == null -> startPlayback(play = true)
            active.playWhenReady -> active.pause()
            active.playbackState == Player.STATE_ENDED -> {
                if (recording != null) startPlayback(play = true, seekPosition = 0)
                else active.play()
            }
            else -> active.play()
        }
    }

    private fun startPlayback(
        play: Boolean,
        seekPosition: Long? = null,
        preview: PreviewPlayback? = null,
        reusePlayer: Boolean = false,
    ) {
        val reused = engine.takeIf { reusePlayer }
        releasePlayback(keepPlayer = reused != null)
        if (seekPosition != null) position = seekPosition
        failure = null
        val started = intent.getLongExtra(EXTRA_TUNE_START, SystemClock.elapsedRealtime())
        intent.removeExtra(EXTRA_TUNE_START)
        val timing = TuneTiming(started, when {
            preview != null -> "preview"
            reusePlayer -> "upgrade"
            recording == null -> "mpegts"
            else -> "hls"
        })
        val api = viewer.api
        val requestedQuality = quality.apiValue
        val session = UUID.randomUUID().toString()
        val url = try {
            when (val item = target) {
                is PlaybackTarget.Live -> api.liveStream(item.channelId, requestedQuality)
                is PlaybackTarget.Recording -> api.recordingPlaylist(item.programId, requestedQuality, session)
            }
        } catch (_: ApiError.NotConfigured) {
            preview?.release()
            reused?.player?.let {
                video.player = null
                it.release()
                PlaybackSessions.detach(this, it)
            }
            fail("マイページで接続先 URL を設定してください。")
            return
        }

        val live = recording == null
        val requests = preview?.calls ?: api.playbackCalls(url, live)
        calls = requests
        timing.resolved = SystemClock.elapsedRealtime()
        val upstream = requests.dataSourceFactory()
        val measuredMedia = requests.dataSourceFactory(timing::receivedByte)
        val captionQueue = (preview?.captions ?: CaptionQueue()).apply { reset(captionsEnabled) }
        captions = CaptionPlayback(captionQueue)
        val sourceFactory = DataSource.Factory { TeeDataSource(measuredMedia.createDataSource(), captionQueue) }
        val media = MediaItem.Builder().setUri(Uri.parse(url.toString())).setMediaMetadata(sessionMetadata()).build()
        val source = if (preview != null) null else if (live) {
            ProgressiveMediaSource.Factory(sourceFactory, DefaultExtractorsFactory()).createMediaSource(media)
        } else {
            HlsMediaSource.Factory(HlsDataSourceFactory { dataType ->
                if (dataType == C.DATA_TYPE_MEDIA) sourceFactory.createDataSource()
                else upstream.createDataSource()
            }).createMediaSource(media)
        }
        val playback = preview?.playback ?: reused ?: StartupPlayback(this, live && viewer.settings.stagedStartupEnabled)
        engine = playback
        val bandwidth = playback.bandwidth
        val adaptation = AdaptiveQuality(quality)
        var lastBandwidthSampleAt: Long? = null
        var stableSince: Long? = null
        val active = playback.player
        player = active
        frameRendered = preview?.ready == true
        tuneListener = timing
        active.addAnalyticsListener(timing)
        val bandwidthEvents = object : AnalyticsListener {
            override fun onBandwidthEstimate(
                eventTime: AnalyticsListener.EventTime,
                totalLoadTimeMs: Int,
                totalBytesLoaded: Long,
                bitrateEstimate: Long,
            ) {
                if (totalLoadTimeMs > 0 && totalBytesLoaded > 0) {
                    lastBandwidthSampleAt = eventTime.realtimeMs
                }
            }
        }
        bandwidthListener = bandwidthEvents
        active.addAnalyticsListener(bandwidthEvents)
        val events = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                frameRendered = true
            }

            override fun onEvents(player: Player, events: Player.Events) = render()

            override fun onPlayerError(error: PlaybackException) {
                if (upgradeStartup()) return
                val http = generateSequence<Throwable>(error) { it.cause }
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                    .firstOrNull()
                val detail = if (http != null) "（HTTP ${http.responseCode}）" else ""
                fail("再生できませんでした。接続先、ネットワーク、画質を確認してください。$detail")
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) adaptation.reset()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) adaptation.reset()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    startWatchdog?.cancel()
                    startWatchdog = null
                }
                if (live && playbackState == Player.STATE_ENDED) {
                    fail("ライブ配信が終了しました。")
                } else if ((!live && playbackState == Player.STATE_ENDED && PlaybackSessions.queue != null) ||
                    shouldReturnAfterPlayback(!live, viewer.settings.returnAfterPlayback, playbackState)) {
                    // Leave the Media3 callback before releasing the player. A seek or switch may supersede it.
                    Handler(Looper.getMainLooper()).post {
                        if (isFinishing || isDestroyed || switchingTarget || isChangingConfigurations ||
                            PlaybackSessions.host !== this@PlaybackActivity || player !== active ||
                            playbackListener !== this || remotePlayer != null || castProgress?.isActive == true ||
                            active.playbackState != Player.STATE_ENDED) return@post
                        val queue = PlaybackSessions.queue
                        if (queue == null) finishRecording() else advance(queue)
                    }
                }
            }
        }
        playbackListener = events
        active.addListener(events)
        if (source != null) active.setMediaSource(source, if (live) C.TIME_UNSET else position)
        else active.currentMediaItem?.let { active.replaceMediaItem(active.currentMediaItemIndex,
            it.buildUpon().setMediaMetadata(sessionMetadata()).build()) }
        video.player = active
        active.playWhenReady = play
        if (active.playbackState != Player.STATE_READY) {
            startWatchdog = lifecycleScope.launch {
                delay(30_000)
                if (!upgradeStartup()) fail("再生を開始できませんでした。接続先、ネットワーク、画質を確認してください。")
            }
        }
        if (source != null) active.prepare()
        if (preview != null) android.util.Log.i("KonomiTune", "promoted player=${System.identityHashCode(active)} ready=${preview.ready}")
        PlaybackSessions.attach(this, active)
        recording?.let { item ->
            keepAlive = lifecycleScope.launch {
                while (isActive) {
                    launch {
                        try {
                            api.keepRecordingAlive(item.programId, requestedQuality, session)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // Playback errors are reported by the media source. Try again on the next tick.
                        }
                    }
                    delay(10_000)
                }
            }
        }
        progress = lifecycleScope.launch {
            while (isActive) {
                if (!scrubbing) updateTime()
                if (active.isPlaying) {
                    updateHistory()
                    reportProgress()
                }
                val now = SystemClock.elapsedRealtime()
                stableSince = if (active.isPlaying && !capturing && !sharingCapture &&
                    !clipMode && remotePlayer == null && castProgress?.isActive != true) stableSince ?: now else null
                if (stableSince?.let { now - it >= 3_000 } == true) {
                    playback.loadControl.fast = false
                    if (upgradeStartup()) break
                }
                val recentEstimate = lastBandwidthSampleAt?.takeIf { now - it <= 10_000 }
                    ?.let { bandwidth.bitrateEstimate }
                val lower = adaptation.observe(
                    now = now,
                    monitoringAllowed = viewer.settings.adaptiveQualityEnabled && active.playWhenReady &&
                        now >= qualityCooldownUntil && !scrubbing && !capturing && !sharingCapture,
                    playing = active.isPlaying,
                    buffering = active.playbackState == Player.STATE_BUFFERING,
                    bufferedMs = active.totalBufferedDuration,
                    estimatedBps = recentEstimate,
                )
                if (lower != null) {
                    val selected = quality.copy(base = lower)
                    selectQuality(selected, automatic = true)
                    Toast.makeText(this@PlaybackActivity, "回線状態により ${selected.apiValue} に下げました", Toast.LENGTH_SHORT).show()
                    break
                }
                delay(250)
            }
        }
        overlayUpdates = lifecycleScope.launch {
            while (isActive) {
                updateOverlay(active)
                delay(33)
            }
        }
        render()
    }

    private fun upgradeStartup(): Boolean {
        val desired = qualityGoal ?: return false
        qualityGoal = null
        val changedStream = desired.apiValue != quality.apiValue
        quality = desired
        qualityCooldownUntil = SystemClock.elapsedRealtime() + QUALITY_COOLDOWN_MS
        if (changedStream) {
            android.util.Log.i("KonomiTune", "upgrade player=${System.identityHashCode(player)} quality=${desired.apiValue}")
            startPlayback(play = true, reusePlayer = true)
        }
        return changedStream
    }

    private var cmMonitor: Job? = null
    private var cmButton: View? = null

    private fun monitorCommercials(id: Int) {
        cmMonitor?.cancel()
        cmButton?.let { bottomControls.removeView(it) }
        val cm = viewer.api.cm
        val version = cm.generation
        var ranges = emptyList<CmRange>()
        fun destination(): Long? {
            val active = player ?: return null
            if (version != cm.generation || remotePlayer != null || scrubbing || clipMode ||
                !active.isCurrentMediaItemSeekable || active.playbackState != Player.STATE_READY) return null
            return skipDestination(ranges, active.currentPosition, active.duration)
        }
        val skip = button("CM スキップ") { destination()?.let(::seekRecording) }
        cmButton = skip
        skip.isVisible = false
        bottomControls.addView(skip, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER })
        cmMonitor = lifecycleScope.launch {
            try {
                ranges = cm.cached(id) ?: cm.chapters(viewer.api.fetchVideo(id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (version == cm.generation) recordingNotice("CM ヘルパーに接続できません。")
                return@launch
            }
            var attempted: Long? = null
            while (ranges.isNotEmpty() && version == cm.generation) {
                val target = destination()
                skip.isVisible = target != null
                if (target != null && target != attempted && viewer.settings.cmAutoSkip && player?.isPlaying == true) {
                    attempted = target
                    seekRecording(target)
                } else if (target == null && player?.playbackState == Player.STATE_READY && !scrubbing) {
                    attempted = null
                }
                delay(300)
            }
            skip.isVisible = false
        }
    }

    private fun seekRecording(at: Long) {
        val active = activePlayer ?: return
        if (recording == null || !active.isCurrentMediaItemSeekable) return
        val end = active.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        val seek = at.coerceIn(0, end)
        // A buffered HLS seek does not reopen segments. Reopen the source so
        // the caption parser can resynchronize with bytes near the new position.
        if (captionsEnabled && remotePlayer == null) startPlayback(active.playWhenReady, seek) else active.seekTo(seek)
    }

    private fun updateOverlay(active: ExoPlayer) {
        val content = video.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
        val parent = video.overlayFrameLayout
        var changed = false
        if (content != null && parent != null) {
            val bounds = playbackOverlay.videoBounds
            val x = content.x - parent.x
            val y = content.y - parent.y
            val right = x + content.width
            val bottom = y + content.height
            if (bounds.left != x || bounds.top != y || bounds.right != right || bounds.bottom != bottom) {
                bounds.set(x, y, right, bottom)
                changed = true
            }
        }
        val at = active.currentPosition
        if (active.playbackState == Player.STATE_READY) {
            val images = captions?.update(at).orEmpty()
            if (playbackOverlay.captions !== images) {
                playbackOverlay.captions = images
                changed = true
            }
            if (recording == null && liveCommentOffset == null) {
                liveProgramStart?.let { start ->
                    liveCommentOffset = (System.currentTimeMillis() - start.toEpochMilli() - at) / 1000.0
                }
            }
        }
        val commentTime = if (recording != null) at / 1000.0
            else liveCommentOffset?.plus(at / 1000.0) ?: Double.NEGATIVE_INFINITY
        if (playbackOverlay.commentTime != commentTime) {
            playbackOverlay.commentTime = commentTime
            changed = changed || commentsEnabled
        }
        if (changed) playbackOverlay.invalidate()
    }

    private fun playbackSwitch(label: String, enabled: Boolean, action: (Boolean) -> Unit) =
        SwitchCompat(this).apply {
            text = label
            switchPadding = dp(4)
            setPadding(dp(8), 0, dp(8), 0)
            setTextColor(Color.WHITE)
            isChecked = enabled
            setOnCheckedChangeListener { _, checked -> action(checked) }
        }

    private suspend fun fetchLiveChannel(channelId: String, force: Boolean = false): LiveChannel? =
        ((if (force) null else viewer.recentChannels(channelId)) ?: viewer.fetchCatalog()).firstOrNull { it.display_channel_id == channelId }

    private fun startChannelUpdates() {
        val live = target as? PlaybackTarget.Live ?: return
        val panel = programPanel ?: return
        if (channelUpdates?.isActive == true) return
        channelUpdates = lifecycleScope.launch {
            launch {
                val bytes = optionalRequest { viewer.api.fetchChannelLogo(live.channelId) }
                bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.let(panel::setLogo)
            }
            launch {
                edcb = optionalRequest { viewer.api.fetchBackend() } == "EDCB"
                updateRecordButton()
            }
            while (isActive) {
                val cached = viewer.recentChannels(live.channelId)
                (cached ?: optionalRequest { viewer.fetchCatalog() })?.let { channelCatalog = it }
                val channel = channelCatalog.firstOrNull { it.display_channel_id == live.channelId }
                if (channel != null && channel != channelInfo) {
                    channelInfo = channel
                    panel.bind(channel)
                    updateSessionMetadata()
                }
                updateRecordButton()
                delay(if (cached != null) viewer.refreshDelay() else 30_000L)
            }
        }
    }

    private fun LiveProgram.isOnAir(): Boolean {
        val start = parseInstant(start_time) ?: return false
        val end = parseInstant(end_time) ?: return false
        val now = Instant.now()
        return now >= start && now < end
    }

    private fun LiveProgram.sameBroadcast(other: LiveProgram?): Boolean =
        other != null && id == other.id && parseInstant(start_time) == parseInstant(other.start_time)

    private fun LiveProgram.canRecord(): Boolean =
        !id.isNullOrBlank() && duration?.let { it.isFinite() && it > 0 } == true && isOnAir()

    private fun updateRecordButton() {
        val program = channelInfo?.program_present
        val alreadyReserved = program?.sameBroadcast(reservedProgram) == true
        val label = when {
            !edcb || program?.canRecord() != true -> null
            reserving -> "録画予約を追加中…"
            alreadyReserved -> "録画予約済み"
            else -> "録画開始"
        }
        programPanel?.showRecording(label, enabled = label != null && !reserving && !alreadyReserved)
    }

    private fun confirmRecording() {
        val live = target as? PlaybackTarget.Live ?: return
        val program = channelInfo?.program_present ?: return
        if (!edcb || !program.canRecord() || reserving || program.sameBroadcast(reservedProgram)) return
        if (recordingPrompt?.isShowing == true) return
        recordingPrompt = showRecordingPresetDialog(this, viewer, "録画開始", "${program.title}\n${channelInfo?.displayName ?: live.title}", "録画開始") { preset ->
            reserveLiveProgram(live, program, preset)
        }
    }

    private fun reserveLiveProgram(live: PlaybackTarget.Live, program: LiveProgram, preset: Preset) {
        if (reserving || program.sameBroadcast(reservedProgram)) return
        reserving = true
        updateRecordButton()
        lifecycleScope.launch {
            try {
                val api = viewer.api
                val settings = preset.record_settings.copy(is_enabled = true)
                val current = fetchLiveChannel(live.channelId, force = true)?.program_present
                if (current == null || !current.canRecord() || !current.sameBroadcast(program)) {
                    throw ApiError.Message("放送中の番組が変わったか、番組情報を取得できませんでした。")
                }
                api.addReservation(requireNotNull(current.id), settings, ReservationAddProgram.from(current))
                reservedProgram = current
                setResult(RESULT_OK)
                PlaybackSessions.reservationsChanged = true
                recordingNotice("録画予約を追加しました。")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val detail = (error as? ApiError.BadStatus)?.detail
                val message = when (detail) {
                    "The same program_id is already reserved", "The fallback event is already reserved" -> {
                        reservedProgram = program
                        "この番組は既に録画予約されています。"
                    }
                    "Specified program has already ended" -> "放送が終了したため、録画予約できません。"
                    "This API is only available when the backend is EDCB" -> {
                        edcb = false
                        "録画予約は EDCB バックエンドで利用できます。"
                    }
                    "Specified program duration is unknown" -> "放送時間が未定のため、録画予約できません。"
                    else -> "録画予約を追加できませんでした。 ${error.localizedMessage.orEmpty()}"
                }
                recordingNotice(message)
            } finally {
                reserving = false
                updateRecordButton()
            }
        }
    }

    /** Channel and program shown in the media notification and on the lock screen. */
    private fun sessionMetadata(): MediaMetadata = when (val item = target) {
        is PlaybackTarget.Live -> {
            val channel = channelInfo?.displayName ?: item.title
            val program = channelInfo?.program_present?.title ?: item.program
            MediaMetadata.Builder()
                .setTitle(program?.takeIf { it.isNotBlank() } ?: channel)
                .setArtist(channel)
                .setStation(channel)
                .build()
        }
        is PlaybackTarget.Recording -> MediaMetadata.Builder()
            .setTitle(item.title)
            .setArtist(item.channelName)
            .build()
    }

    private fun updateSessionMetadata() {
        val active = player ?: return
        val current = active.currentMediaItem ?: return
        val metadata = sessionMetadata()
        if (current.mediaMetadata == metadata) return
        // Same URI, so ExoPlayer updates the item in place without reloading the stream.
        active.replaceMediaItem(0, current.buildUpon().setMediaMetadata(metadata).build())
    }

    private fun recordingNotice(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun startJikkyo() {
        playbackOverlay.setComments(emptyList())
        commentLoad = lifecycleScope.launch {
            val api = viewer.api
            when (val item = target) {
                is PlaybackTarget.Recording -> {
                    val result = optionalRequest { api.recordedJikkyo(item.programId) }
                    if (result?.is_success == true) playbackOverlay.setComments(result.comments)
                }
                is PlaybackTarget.Live -> {
                    val start = item.programStart?.let(::parseInstant)
                        ?: optionalRequest { fetchLiveChannel(item.channelId) }
                            ?.program_present?.start_time?.let(::parseInstant)
                        ?: Instant.now()
                    liveProgramStart = start
                    val result = optionalRequest { api.liveJikkyo(item.channelId) } ?: return@launch
                    if (!result.is_success) return@launch
                    playbackOverlay.setComments(result.comments)
                    val auth = if (viewer.settings.isLoggedIn) optionalRequest { api.niconicoAuth() } else null
                    // The iOS API returns a linking URL. A linked identity is reported by users/me.
                    val authenticated = auth?.authenticated ?: (viewer.settings.isLoggedIn &&
                        optionalRequest { api.fetchCurrentUser() }?.niconico_user_id != null)
                    liveJikkyo = LiveJikkyoSession(lifecycleScope, api, result, start, authenticated,
                        playbackOverlay::addLiveComment, { postButton.isVisible = it },
                        { error -> Toast.makeText(this@PlaybackActivity, error ?: "コメントを送信しました。",
                            Toast.LENGTH_SHORT).show() }).also { it.start() }
                }
            }
        }
    }

    private fun showPostDialog() {
        val session = liveJikkyo ?: return
        val input = EditText(this).apply { hint = "コメント"; isSingleLine = true }
        MaterialAlertDialogBuilder(this).setTitle("実況コメント").setView(input)
            .setNegativeButton("キャンセル", null)
            .setPositiveButton("送信") { _, _ -> session.post(input.text.toString().trim()) }.showWithRemoteFocus()
    }

    private fun showCommentOptions() {
        MaterialAlertDialogBuilder(this).setTitle("実況設定")
            .setItems(arrayOf("ミュート", "ハイライト", "コメント検索")) { _, which ->
                val input = EditText(this).apply {
                    isSingleLine = true
                    setText(when (which) { 0 -> playbackOverlay.muted; 1 -> playbackOverlay.highlighted; else -> "" })
                }
                MaterialAlertDialogBuilder(this).setTitle(arrayOf("ミュートする語句・投稿者 ID",
                    "ハイライトする語句", "コメント検索")[which]).setView(input)
                    .setNegativeButton("キャンセル", null)
                    .setPositiveButton("適用") { _, _ ->
                        val value = input.text.toString().trim()
                        when (which) {
                            0 -> playbackOverlay.muted = value
                            1 -> playbackOverlay.highlighted = value
                            else -> showCommentMatches(value)
                        }
                        playbackOverlay.invalidate()
                    }.showWithRemoteFocus()
            }.showWithRemoteFocus()
    }

    private fun showCommentMatches(query: String) {
        val matches = playbackOverlay.findComments(query)
        val dialog = MaterialAlertDialogBuilder(this).setTitle("コメント検索").setNegativeButton("閉じる", null)
        if (matches.isEmpty()) dialog.setMessage("一致するコメントがありません。")
        else dialog.setItems(matches.map { "${displayTime((it.time * 1000).toLong())}  ${it.text}" }.toTypedArray()) { _, index ->
            if (recording != null) seekRecording((matches[index].time * 1000).toLong())
        }
        dialog.showWithRemoteFocus()
    }

    private val originalTimeEnabled get() = viewer.sync.local.flag("show_original_broadcast_time_during_playback")

    private fun reportProgress() {
        val item = recording ?: return
        if (reportUnavailable || reportJob?.isActive == true || viewer.sync.identity != historyIdentity) return
        val seconds = currentPosition() / 1000.0
        val advanced = seconds - lastReportedPosition
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastReportedAt
        if (advanced <= 0 || (elapsed < 20_000 && (advanced < 10 || elapsed < 5_000))) return
        lastReportedAt = now
        lastReportedPosition = seconds
        reportJob = lifecycleScope.launch {
            try {
                viewer.api.reportWatched(item.programId, seconds)
            } catch (error: CancellationException) {
                throw error
            } catch (error: ApiError.BadStatus) {
                if (error.code in listOf(404, 405, 501)) reportUnavailable = true
            } catch (_: Exception) {
                // Try again as playback advances.
            }
        }
    }

    private fun updateHistory() {
        val item = recording ?: return
        if (!viewer.sync.enabled || viewer.sync.identity != historyIdentity || historyRecording) return
        historyHasPlayed = true
        val now = SystemClock.elapsedRealtime()
        if (historyUpdate?.isActive == true || now - lastHistoryAt < 10_000) return
        val register = now - openedAt >= 30_000
        val seconds = currentPosition() / 1000.0
        lastHistoryAt = now
        historyUpdate = viewer.background.launch {
            if (!historyReady) {
                val metadata = optionalRequest { viewer.api.fetchVideo(item.programId) }
                historyRecording = metadata?.recorded_video?.status == "Recording"
                historyReady = metadata != null
            }
            if (!historyRecording && viewer.sync.identity == historyIdentity) {
                optionalRequest { viewer.sync.savePosition(item.programId, seconds, register) }
            }
        }
    }

    private fun playbackTitle(): String {
        val queue = PlaybackSessions.queue ?: return target.title
        return "${target.title}　プレイリスト ${queue.index + 1}/${queue.items.size}" +
            (queue.next()?.let { "　次：${it.current.title}" } ?: "")
    }

    private fun finishRecording() {
        if (!inPip && !pipSuppressed && lifecycle.currentState == Lifecycle.State.RESUMED) {
            showMainScreen(recordings = true)
        }
        stopFromOutside()
    }

    private fun advance(queue: PlaylistQueue, failed: Boolean = false) {
        val next = queue.next()
        if (next != null) playQueue(next, 0L)
        else if (queue.shouldReturn(viewer.settings.returnAfterPlayback)) finishRecording()
        else if (failed) {
            releasePlayback()
            status.text = "プレイリストの再生が終了しました"
            status.isVisible = true
        }
    }

    private fun playQueue(first: PlaylistQueue, offset: Long) {
        historyStart?.cancel()
        historyStart = lifecycleScope.launch {
            var candidate = first
            while (true) {
                val id = candidate.current.id
                val program = withTimeoutOrNull(8_000) { optionalRequest { viewer.api.fetchVideo(id) } }
                if (PlaybackSessions.host !== this@PlaybackActivity || isFinishing || switchingTarget ||
                    isChangingConfigurations || remotePlayer != null) return@launch
                val playable = candidate.afterLookup(program != null)
                if (playable == null) {
                    advance(candidate, failed = true)
                    return@launch
                }
                if (program == null) {
                    candidate = playable
                    continue
                }
                saveFinalHistory()
                historyReady = true
                historyRecording = program.recorded_video.status == "Recording"
                historyHasPlayed = false
                broadcastStart = program.recorded_video.recording_start_time?.let(::parseInstant)
                openedAt = SystemClock.elapsedRealtime()
                lastHistoryAt = 0L
                lastReportedAt = 0L
                lastReportedPosition = 0.0
                reportUnavailable = false
                if (recording?.programId != id) {
                    duration = C.TIME_UNSET
                    if (clipMode) closeClipMode()
                    commentLoad?.cancel()
                    target = candidate.current.target()
                    intent.putExtra(EXTRA_ID, id).putExtra(EXTRA_TITLE, target.title)
                    monitorCommercials(id)
                    startJikkyo()
                }
                PlaybackSessions.select(candidate)
                toolbarTitle.text = playbackTitle()
                startPlayback(play = true, seekPosition = if (candidate == first) offset else 0L, reusePlayer = true)
                return@launch
            }
        }
    }

    private fun fail(message: String) {
        val queue = PlaybackSessions.queue
        if (queue != null && remotePlayer == null) {
            val listener = playbackListener
            Handler(Looper.getMainLooper()).post {
                if (PlaybackSessions.host === this && PlaybackSessions.queue === queue &&
                    playbackListener === listener && !isFinishing && !switchingTarget && !isChangingConfigurations) {
                    advance(queue, failed = true)
                }
            }
            return
        }
        releasePlayback()
        failure = message
        PlaybackSessions.failed(this, message)
        render()
    }

    private fun currentPosition() = if (::target.isInitialized && recording != null) {
        if (remotePlayer != null) cast?.sample() ?: position else player?.currentPosition ?: position
    } else {
        0L
    }

    private fun releasePlayback(keepPlayer: Boolean = false) {
        frameRendered = false
        position = currentPosition()
        startWatchdog?.cancel()
        startWatchdog = null
        keepAlive?.cancel()
        keepAlive = null
        reportJob?.cancel()
        progress?.cancel()
        progress = null
        overlayUpdates?.cancel()
        overlayUpdates = null
        captions?.reset()
        captions = null
        liveCommentOffset = null
        if (::playbackOverlay.isInitialized) {
            playbackOverlay.captions = emptyList()
            playbackOverlay.commentTime = Double.NEGATIVE_INFINITY
            playbackOverlay.invalidate()
        }
        val active = player
        player = null
        engine = null
        calls?.close()
        calls = null
        if (active != null) {
            playbackListener?.let(active::removeListener)
            bandwidthListener?.let(active::removeAnalyticsListener)
            tuneListener?.let(active::removeAnalyticsListener)
            if (keepPlayer) {
                active.stop()
            } else {
                video.player = null
                active.release()
                PlaybackSessions.detach(this, active)
            }
        }
        playbackListener = null
        bandwidthListener = null
        tuneListener = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun render() {
        val casting = remotePlayer != null
        val active = activePlayer
        qualityButton.isVisible = !casting
        pipButton.isVisible = pipSupported && !casting
        captureRow.isVisible = !casting && !clipMode
        commentControls.isVisible = !casting && !clipMode
        if (::portraitCommentActions.isInitialized) portraitCommentActions.isVisible = !casting
        playbackOverlay.isVisible = !casting
        val paused = active?.playWhenReady != true || active.playbackState == Player.STATE_ENDED
        qualityButton.text = "画質: ${quality.apiValue}"
        playPause.text = if (paused) "再生" else "一時停止"
        playPause.isEnabled = failure == null
        val canSeek = recording != null && active?.isCurrentMediaItemSeekable == true
        rewind.isEnabled = canSeek
        forward.isEnabled = canSeek
        timeBar.isEnabled = canSeek
        status.text = when {
            casting -> if (active?.playbackState == Player.STATE_READY) "テレビで再生中" else "テレビに接続中…"
            failure != null -> failure
            active?.playbackState == Player.STATE_BUFFERING -> "読み込み中…"
            else -> ""
        }
        status.isVisible = status.text.isNotEmpty()
        retry.text = if (casting) "停止" else "再試行"
        retry.isVisible = casting || failure != null
        feedback.isVisible = (status.isVisible || retry.isVisible) && !inPip
        if (paused) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!scrubbing) updateTime()
        updatePip()
    }

    private fun updateTime(at: Long = currentPosition()) {
        if (recording == null) return
        activePlayer?.duration?.takeIf { it != C.TIME_UNSET }?.let { duration = it }
        timeBar.setDuration(duration)
        timeBar.setPosition(at)
        timeBar.setBufferedPosition(activePlayer?.bufferedPosition ?: at)
        val clock = broadcastStart?.takeIf { originalTimeEnabled }?.plusMillis(at)?.atZone(broadcastZone)
        val broadcastLabel = clock?.let {
            "  放送時刻 ${broadcastTime(it.toOffsetDateTime().toString(), viewer.sync.extendedClock)}"
        }.orEmpty()
        val label = "${displayTime(at)} / ${displayTime(duration)}$broadcastLabel"
        if (timeLabel.text != label) timeLabel.text = label
    }

    private fun displayTime(milliseconds: Long): String {
        if (milliseconds == C.TIME_UNSET) return "--:--"
        val seconds = milliseconds.coerceAtLeast(0) / 1000
        return if (seconds >= 3600) {
            String.format(Locale.JAPAN, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        } else {
            String.format(Locale.JAPAN, "%02d:%02d", seconds / 60, seconds % 60)
        }
    }

    private fun isCellular(): Boolean {
        val manager = getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
    }

    companion object {
        private const val EXTRA_TUNE_START = "tune_start"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_CHANNEL = "channel"
        private const val EXTRA_CHANNEL_NAME = "channel_name"
        private const val EXTRA_PROGRAM = "program"
        private const val EXTRA_CHANNEL_ORDER = "channel_order"
        private const val EXTRA_REMOTE_SWITCH = "remote_channel_switch"
        private const val EXTRA_PROGRAM_START = "program_start"
        private const val EXTRA_ID = "program_id"
        private const val OPTIONS = 100
        private const val ACTION_PIP_PLAY_PAUSE = "jp.qko.konomitvviewer.PIP_PLAY_PAUSE"
        private const val STATE_SWITCH = "switch_target"
        private const val STATE_SWITCH_INTENT = "switch_intent"
        private const val PREFERENCES = "playback"
        private const val KEY_NOTIFICATION_ASKED = "notification_permission_requested"

        private fun targetFrom(intent: Intent): PlaybackTarget? {
            val title = intent.getStringExtra(EXTRA_TITLE) ?: return null
            return intent.getStringExtra(EXTRA_CHANNEL)?.let {
                PlaybackTarget.Live(it, displayChannelName(it, title) ?: title, intent.getStringExtra(EXTRA_PROGRAM), intent.getStringExtra(EXTRA_PROGRAM_START),
                    intent.getStringArrayListExtra(EXTRA_CHANNEL_ORDER).orEmpty())
            } ?: PlaybackTarget.Recording(intent.getIntExtra(EXTRA_ID, 0), title, intent.getStringExtra(EXTRA_CHANNEL_NAME))
        }

        internal fun intent(context: Context, target: PlaybackTarget) =
            Intent(context, PlaybackActivity::class.java).putExtra(EXTRA_TITLE, target.title).apply {
                putExtra(EXTRA_TUNE_START, SystemClock.elapsedRealtime())
                when (target) {
                    is PlaybackTarget.Live -> {
                        putExtra(EXTRA_CHANNEL, target.channelId)
                        putExtra(EXTRA_PROGRAM, target.program)
                        putExtra(EXTRA_PROGRAM_START, target.programStart)
                        putStringArrayListExtra(EXTRA_CHANNEL_ORDER, ArrayList(target.channelOrder))
                    }
                    is PlaybackTarget.Recording -> {
                        putExtra(EXTRA_ID, target.programId)
                        putExtra(EXTRA_CHANNEL_NAME, target.channelName)
                    }
                }
            }
    }
}

internal fun shouldReturnAfterPlayback(isRecording: Boolean, enabled: Boolean, state: Int) =
    isRecording && enabled && state == Player.STATE_ENDED
