package jp.qko.konomitvviewer

import com.google.android.material.R as MaterialR

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.view.isVisible
import androidx.media3.datasource.DataSource
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
internal class TimetablePreview(
    context: Context,
    private val viewer: ViewerApplication,
    private val openPlayback: (PlaybackTarget) -> Unit,
    private val openDetails: (EpgProgram, ChannelInfo) -> Unit,
    private val selectionChanged: () -> Unit,
) : LinearLayout(context) {
    var channel: ChannelInfo? = null
        private set
    private var program: EpgProgram? = null
    val hasPlayer get() = player != null
    private var player: ExoPlayer? = null
    private var calls: PlaybackCalls? = null
    private var playback: StartupPlayback? = null
    private var captions: CaptionQueue? = null
    private var playerListener: Player.Listener? = null
    private var frameRendered = false
    private var muted = false
    private val stopPreview: () -> Unit = { stop() }
    private val video = PlayerView(context).apply { useController = false }
    private val message = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.BLACK)
        setPadding(context.dp(8), 0, context.dp(8), 0)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val picture = FrameLayout(context).apply {
        addView(video, FrameLayout.LayoutParams(-1, -1))
        addView(message, FrameLayout.LayoutParams(-1, -1))
    }
    private val station = info(16f, 2)
    private val stationLogo = timetableLogo(context)
    private val title = info(15f, 1)
    private val time = info(13f, 1)
    private val description = info(13f, 3)
    private val buttons = LinearLayout(context)
    private val fullscreen = buttons.compactAction("全画面で視聴", ::watch)
    private val audio = buttons.compactAction("消音") {
        muted = !muted
        player?.volume = if (muted) 0f else 1f
        audioLabel()
    }
    private val stopButton = buttons.compactAction("停止") { stop() }
    private val details = buttons.compactAction("番組詳細") {
        val selected = channel
        val current = program
        if (selected != null && current != null) openDetails(current, selected)
    }
    private val retry = buttons.compactAction("再試行") {
        channel?.let { start(it, program) }
    }

    init {
        val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                watch()
                return true
            }
        })
        picture.setOnTouchListener { _, event -> gesture.onTouchEvent(event) }
        addView(picture, LayoutParams(0, 0))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(context.dp(12), 0, 0, 0)
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(LinearLayout(context).apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    addView(stationLogo, LayoutParams(context.dp(TIMETABLE_LOGO_WIDTH), context.dp(TIMETABLE_LOGO_HEIGHT)).apply {
                        marginEnd = context.dp(8)
                    })
                    addView(station, LayoutParams(0, -2, 1f))
                })
                addView(title)
                addView(time)
                addView(description)
            }, LayoutParams(-1, 0, 1f))
            addView(context.compactActionScroll(buttons))
        }, LayoutParams(0, -1, 1f))
        stop()
    }

    fun fit(availableHeight: Int): Int {
        val maxHeight = availableHeight * 45 / 100
        val width = minOf(context.dp(336), maxHeight * 16 / 9)
        val height = width * 9 / 16
        picture.layoutParams.width = width
        picture.layoutParams.height = height
        val lines = if (height >= context.dp(160)) 3 else 1
        if (description.maxLines != lines) description.maxLines = lines
        return height
    }

    fun start(selected: ChannelInfo, current: EpgProgram?) {
        if (channel?.id == selected.id && player != null) {
            updateProgram(current)
            return
        }
        release()
        PlaybackSessions.cancelPreviewTransfer()
        channel = selected
        stationLogo.isVisible = true
        stationLogo.loadTimetableLogo(viewer, selected)
        updateProgram(current)
        selectionChanged()
        retry.isVisible = false
        showMessage("読み込み中…")
        try {
            if (PlaybackSessions.target is PlaybackTarget.Live) PlaybackSessions.stop()
            check(PlaybackSessions.target !is PlaybackTarget.Live)
            val api = viewer.api
            val url = api.liveStream(selected.display_channel_id, "480p")
            val requests = api.playbackCalls(url, live = true)
            calls = requests
            val previewPlayback = StartupPlayback(context, viewer.settings.stagedStartupEnabled)
            playback = previewPlayback
            val active = previewPlayback.player
            val queue = CaptionQueue().apply { reset(false) }
            captions = queue
            player = active
            PlaybackSessions.stopTimetablePreview = stopPreview
            video.player = active
            active.volume = if (muted) 0f else 1f
            val listener = object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    frameRendered = true
                    previewPlayback.loadControl.fast = false
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (player !== active) return
                    when (state) {
                        Player.STATE_BUFFERING -> showMessage("読み込み中…")
                        Player.STATE_READY -> message.isVisible = false
                        Player.STATE_ENDED -> fail()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (player === active) fail()
                }
            }
            playerListener = listener
            active.addListener(listener)
            val upstream = requests.dataSourceFactory()
            val source = DataSource.Factory { TeeDataSource(upstream.createDataSource(), queue) }
            active.setMediaSource(ProgressiveMediaSource.Factory(source)
                .createMediaSource(MediaItem.fromUri(url.toString())))
            active.playWhenReady = true
            active.prepare()
            audio.isVisible = true
        } catch (_: Exception) {
            fail()
        }
    }

    fun updateProgram(current: EpgProgram?) {
        program = current
        val selected = channel
        station.text = selected?.let {
            listOfNotNull(it.channelNumberLabel(), it.displayName).joinToString("  ")
        }.orEmpty()
        title.text = current?.title ?: if (selected != null) "放送中の番組情報はありません" else ""
        time.text = current?.let {
            val extended = viewer.sync.extendedClock
            "${broadcastTime(it.start_time, extended)}〜${broadcastTime(it.end_time, extended)}"
        }.orEmpty()
        description.text = current?.description.orEmpty()
        fullscreen.isVisible = selected != null
        stopButton.isVisible = selected != null
        details.isVisible = current != null
    }

    fun stop() {
        release()
        val hadSelection = channel != null
        channel = null
        stationLogo.clearTimetableLogo()
        stationLogo.isVisible = false
        updateProgram(null)
        retry.isVisible = false
        showMessage("局名か放送中の番組をタップするとプレビュー")
        if (hadSelection) selectionChanged()
    }

    private fun watch() {
        val selected = channel ?: return
        val target = PlaybackTarget.Live(selected.display_channel_id, selected.displayName, program?.title, program?.start_time)
        openPlayback(target)
    }

    fun takeFor(target: PlaybackTarget.Live): PreviewPlayback? {
        if (channel?.display_channel_id != target.channelId) return null
        val active = player ?: return null
        val transfer = PreviewPlayback(checkNotNull(playback), checkNotNull(calls), checkNotNull(captions), frameRendered)
        playerListener?.let(active::removeListener)
        player = null
        calls = null
        stop()
        active.volume = 1f
        return transfer
    }

    private fun fail() {
        release()
        showMessage("プレビューを再生できません。\nチューナーの空きや接続を確認してください。")
        retry.isVisible = true
    }

    private fun release() {
        if (PlaybackSessions.stopTimetablePreview === stopPreview) PlaybackSessions.stopTimetablePreview = null
        calls?.close()
        calls = null
        val active = player
        player = null
        video.player = null
        active?.release()
        playback = null
        captions = null
        playerListener = null
        frameRendered = false
        audio.isVisible = false
    }

    private fun showMessage(value: String) {
        message.text = value
        message.isVisible = true
    }

    private fun audioLabel() {
        audio.text = if (muted) "音声オン" else "消音"
    }

    private fun info(size: Float, lines: Int) = TextView(context).apply {
        setPadding(0, context.dp(2), 0, 0)
        textSize = size
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }
}
