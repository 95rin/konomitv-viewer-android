package jp.qko.konomitvviewer

import kotlinx.coroutines.isActive
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.widget.ProgressBar
import androidx.media3.common.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import kotlin.math.roundToInt
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class IptvPlaybackActivity : AppCompatActivity() {
    private lateinit var video: PlayerView

    private val settings by lazy { SettingsStore(this) }
    private val livePlayback get() = if (intent.hasExtra("channel")) settings.iptvPlayback
        else IptvRoutePolicy.Playback.DIRECT
    private var startup: Job? = null
    private lateinit var loading: ProgressBar
    private var qualityButton: Button? = null
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var observing = false
    private var previousLogLevel: Int? = null
    private val networkChanges = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            runOnUiThread { applyQuality() }
        }
        override fun onLost(network: Network) {
            runOnUiThread { applyQuality() }
        }
    }

    private fun applyQuality() {
        if (!observing) return
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        val cellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val selected = settings.iptvQuality
        val cap = selected.effective(cellular)
        val label = when (selected) {
            IptvQuality.AUTO -> "自動"
            IptvQuality.ORIGINAL -> "オリジナル"
            else -> selected.key
        }
        qualityButton?.text = if (selected == cap) "画質 $label" else "画質 $label（上限480）"
        val player = video.player ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(cap.width, cap.height)
            .setMaxVideoBitrate(cap.bitrate)
            .build()
    }

    private var programmePanel: ScrollView? = null
    private var recordButton: Button? = null
    private var inPip = false
    private val pipSupported by lazy {
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }
    private val pipAction = "jp.qko.konomitvviewer.IPTV_PIP_PLAY_PAUSE"
    private val pipControl = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != pipAction || !inPip) return
            val player = video.player ?: return
            if (pipPlaying()) {
                player.pause()
            } else {
                if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                player.play()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        video = PlayerView(this).apply {
            keepScreenOn = true
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            setBackgroundColor(Color.BLACK)
        }
        // Match the main player portrait layout: a 16:9 stage anchored at the
        // top over a black background, instead of a centred video over the theme colour.
        val stage = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                val height = if (portrait && !inPip) {
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec) * 9 / 16, MeasureSpec.EXACTLY)
                } else heightMeasureSpec
                super.onMeasure(widthMeasureSpec, height)
            }
        }.apply { setBackgroundColor(Color.BLACK) }
        stage.addView(video, FrameLayout.LayoutParams(-1, -1))
        loading = ProgressBar(this).apply { isVisible = false }
        stage.addView(loading, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        root.addView(stage, LinearLayout.LayoutParams(-1, -2))
        intent.getStringExtra("channel")?.let { channelName ->
            val clockFmt = DateTimeFormatter.ofPattern("HH:mm")
            fun rangeText(start: Long, end: Long) =
                "${Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault()).format(clockFmt)}\u2013${Instant.ofEpochMilli(end).atZone(ZoneId.systemDefault()).format(clockFmt)}"
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(16))
            }
            panel.addView(TextView(this).apply {
                text = channelName
                textSize = 13f
                setTextColor(Color.GRAY)
            })
            intent.getStringExtra("programme")?.let { title ->
                panel.addView(TextView(this).apply {
                    text = title
                    textSize = 18f
                    setTextColor(Color.WHITE)
                    setPadding(0, dp(4), 0, 0)
                })
                val start = intent.getLongExtra("start", 0L)
                val until = intent.getLongExtra("until", 0L)
                if (start > 0L && until > start) {
                    panel.addView(TextView(this).apply {
                        text = rangeText(start, until)
                        textSize = 13f
                        setTextColor(Color.LTGRAY)
                    })
                }
                intent.getStringExtra("desc")?.takeIf { it.isNotBlank() }?.let { desc ->
                    panel.addView(TextView(this).apply {
                        text = desc
                        textSize = 13f
                        setTextColor(Color.LTGRAY)
                        setPadding(0, dp(8), 0, 0)
                    })
                }
            }
            intent.getStringExtra("next_title")?.let { nextTitle ->
                val ns = intent.getLongExtra("next_start", 0L)
                val nu = intent.getLongExtra("next_until", 0L)
                panel.addView(TextView(this).apply {
                    text = if (ns > 0L && nu > ns) "次  ${rangeText(ns, nu)}  $nextTitle" else "次  $nextTitle"
                    textSize = 13f
                    setTextColor(Color.GRAY)
                    setPadding(0, dp(12), 0, 0)
                })
            }
            val scroll = ScrollView(this)
            programmePanel = scroll
            scroll.addView(panel)
            root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        intent.getStringExtra("channel")?.let { channel ->
            val stream = requireNotNull(intent.getStringExtra("stream"))
            val record = Button(this)
            recordButton = record
            stage.addView(record, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
            if (livePlayback == IptvRoutePolicy.Playback.RELAY) {
                qualityButton = Button(this).apply {
                    setOnClickListener {
                        val old = settings.iptvQuality
                        val next = old.next()
                        settings.iptvQuality = next
                        if ((old == IptvQuality.ORIGINAL) != (next == IptvQuality.ORIGINAL)) {
                            releasePlayer()
                            startRelay(stream)
                        } else {
                            applyQuality()
                        }
                    }
                    stage.addView(this, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
                }
            }
            video.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener {
                qualityButton?.visibility = if (inPip) View.GONE else it
                record.visibility = if (inPip) View.GONE else it
            })
            if (settings.iptvRecTarget == "server") {
                serverButton(record, channel, stream, settings)
                return@let
            }
            lifecycleScope.launch {
                IptvRecordingService.active.collect { active ->
                    record.text = if (active.any { it.stream == stream }) "■ 録画停止" else "● 録画"
                }
            }
            record.setOnClickListener {
                val running = IptvRecordingService.active.value.find { it.stream == stream }
                if (running != null) {
                    IptvRecordingService.stop(this, running)
                } else {
                    requestRecordingNotifications()
                    val now = System.currentTimeMillis()
                    val title = intent.getStringExtra("programme")?.takeIf {
                        now < intent.getLongExtra("until", 0L)
                    } ?: "手動録画"
                    IptvRecording(intent.getStringExtra("id").orEmpty(), channel, stream,
                        title, now, Long.MAX_VALUE).launch(this)
                }
            }
        }
        setContentView(root)
        updateLayout()
        video.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updatePip() }
        window.showRemoteFocus()
    }

    private fun updateLayout() {
        programmePanel?.isVisible = !inPip &&
            resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        video.requestLayout()

        if (inPip) return
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                hide(WindowInsetsCompat.Type.systemBars())
            } else {
                show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateLayout()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateLayout()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (!inPip && lifecycle.currentState == Lifecycle.State.CREATED) {
            releasePlayer()
            finish()
            return
        }
        video.useController = !inPip
        if (inPip) {
            video.hideController()
            recordButton?.isVisible = false
            qualityButton?.isVisible = false
        } else {
            video.showController()
        }
        updateLayout()
    }

    private fun pipAllowed() = pipSupported && pipPlaying() &&
        video.player?.playbackState != Player.STATE_IDLE && !isFinishing

    private fun pipRatio(): Rational {
        val size = video.player?.videoSize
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

    private fun pipPlaying() = video.player?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED } == true

    private fun pipPlayPause(): RemoteAction {
        val playing = pipPlaying()
        val label = if (playing) "一時停止" else "再生"
        val intent = PendingIntent.getBroadcast(this, 0, Intent(pipAction).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val icon = Icon.createWithResource(this, if (playing) R.drawable.ic_playback_pause else R.drawable.ic_playback_play)
        return RemoteAction(icon, label, label, intent)
    }

    private fun updatePip() {
        if (!pipSupported || isFinishing || video.player == null) return
        try {
            setPictureInPictureParams(pipParams(pipAllowed()))
        } catch (_: IllegalStateException) {
            // PiP may be unavailable in the current window mode.
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && !inPip && pipAllowed()) {
            try {
                enterPictureInPictureMode(pipParams(false))
            } catch (_: IllegalStateException) {
                // The activity may no longer be eligible for PiP.
            }
        }
    }

    private fun serverButton(record: Button, channel: String, stream: String, settings: SettingsStore) {
        if (!settings.iptvServerConfigured) {
            record.text = "● 録画"
            record.setOnClickListener {
                android.widget.Toast.makeText(this, "サーバー未設定", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val server = IptvServer(settings)
        val preferences = getSharedPreferences("viewer_settings", MODE_PRIVATE)
        val key = "iptv_active_" + intent.getStringExtra("id").orEmpty().ifBlank { channel }
        var jobId = preferences.getString(key, null)
        fun remember(id: String?) {
            jobId = id
            preferences.edit().putString(key, id).apply()
        }
        var known = false
        fun update(toggle: Boolean) {
            record.isEnabled = false
            lifecycleScope.launch {
                try {
                    if (toggle && known) {
                        val id = jobId
                        if (id != null) {
                            server.stop(id)
                            remember(null)
                        } else {
                            val now = System.currentTimeMillis()
                            val end = intent.getLongExtra("until", 0L).takeIf { it > now } ?: 0L
                            val title = intent.getStringExtra("programme")?.takeIf { end > 0 } ?: "手動録画"
                            remember(server.create(stream, channel, title, now, end).id)
                        }
                    }
                    val active = server.list().filter { it.channel == channel && it.state == "recording" }
                    remember((active.find { it.id == jobId } ?: active.firstOrNull())?.id)
                    known = true
                    record.text = if (jobId == null) "● 録画" else "■ 録画停止"
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    known = false
                    record.text = "録画状態を再確認"
                    android.widget.Toast.makeText(this@IptvPlaybackActivity, e.recorderMessage(),
                        android.widget.Toast.LENGTH_SHORT).show()
                } finally {
                    record.isEnabled = true
                }
            }
        }
        record.text = "確認中…"
        record.setOnClickListener { update(true) }
        update(false)
    }

    override fun onStart() {
        super.onStart()
        val stream = intent.getStringExtra("stream") ?: return finish()
        video.setCustomErrorMessage(null)
        when (livePlayback) {
            IptvRoutePolicy.Playback.DIRECT -> startPlayer(stream)
            IptvRoutePolicy.Playback.UNCONFIGURED -> video.setCustomErrorMessage("サーバー未設定")
            IptvRoutePolicy.Playback.RELAY -> startRelay(stream)
        }
    }

    private fun startRelay(stream: String) {
        video.setCustomErrorMessage(null)
        val original = settings.iptvQuality == IptvQuality.ORIGINAL
        qualityButton?.isVisible = !inPip
        loading.isVisible = true
        connectivity.registerDefaultNetworkCallback(networkChanges)
        observing = true
        applyQuality()
        startup = lifecycleScope.launch {
            val master = try {
                IptvRelay(settings.iptvServerUrl, settings.iptvServerToken).master(stream, original = original)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isActive) return@launch
                video.setCustomErrorMessage((e as? IptvRelay.Failure)?.displayText ?: "中継サーバーに接続できません。")
                return@launch
            } finally {
                if (isActive) loading.isVisible = false
            }
            startPlayer(master.toString(), relay = true)
        }
    }

    private fun startPlayer(stream: String, relay: Boolean = false) {
        // Media3 can include signed HLS child URIs in parser and network diagnostics.
        if (intent.hasExtra("channel")) {
            previousLogLevel = Log.getLogLevel()
            Log.setLogLevel(Log.LOG_LEVEL_OFF)
        }
        if (relay) video.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
        // Keep the signed query out of Media3 diagnostics, including playback errors.
        val serverFile = intent.getBooleanExtra("serverFile", false)
        val mediaUri = if (serverFile || relay) stream.substringBefore('?') else stream
        val client = if (!serverFile && !relay) IptvPlaylist.client else IptvPlaylist.client.newBuilder()
            .addInterceptor { chain ->
                val request = chain.request()
                if (relay && request.url.toString() != mediaUri) return@addInterceptor chain.proceed(request)
                val response = chain.proceed(request.newBuilder().url(stream).build())
                response.newBuilder().request(request).build()
            }.build()
        val data = OkHttpDataSource.Factory(client).setUserAgent(IptvPlaylist.USER_AGENT)
        val source = if (stream.startsWith("file:")) DefaultDataSource.Factory(this) else data
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source))
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .build()
        video.player = player
        applyQuality()
        if (pipSupported) {
            ContextCompat.registerReceiver(this, pipControl, IntentFilter(pipAction),
                ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        video.setCustomErrorMessage(null)
        var item = MediaItem.fromUri(mediaUri)
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_VIDEO_SIZE_CHANGED)) {
                    updatePip()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                // Extensionless HLS initially goes through the progressive (TS) extractor.
                if (!serverFile && !relay && error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED &&
                    item.localConfiguration?.mimeType == null) {
                    item = item.buildUpon().setMimeType(MimeTypes.APPLICATION_M3U8).build()
                    player.setMediaItem(item)
                    player.prepare()
                } else {
                    video.setCustomErrorMessage("再生できませんでした。")
                }
            }
        })
        player.setMediaItem(item)
        player.prepare()
        player.play()
    }

    private fun releasePlayer() {
        startup?.cancel()
        startup = null
        loading.isVisible = false
        if (observing) {
            observing = false
            connectivity.unregisterNetworkCallback(networkChanges)
        }
        val player = video.player ?: return
        if (pipSupported) unregisterReceiver(pipControl)
        video.player = null
        player.stop()
        player.release()
        previousLogLevel?.let { Log.setLogLevel(it) }
        previousLogLevel = null
    }

    override fun onStop() {
        releasePlayer()
        super.onStop()
    }
}
