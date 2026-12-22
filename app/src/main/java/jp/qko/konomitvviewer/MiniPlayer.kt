package jp.qko.konomitvviewer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.view.isVisible
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Small 16:9 player pinned to the bottom-right of the main screen while a playback continues behind it.
 * Tapping it returns to the full player; × stops the playback.
 */
@OptIn(UnstableApi::class)
internal class MiniPlayer(
    context: Context,
    private val onExpand: () -> Unit,
    private val onClose: () -> Unit,
) : FrameLayout(context) {
    private val video = PlayerView(context).apply {
        useController = false
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        setShutterBackgroundColor(Color.BLACK)
        isClickable = false
        isFocusable = false
    }
    private val message = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 12f
        gravity = Gravity.CENTER
        setPadding(context.dp(8), 0, context.dp(8), 0)
        isVisible = false
    }
    private val playPause = iconButton(R.drawable.ic_playback_pause, "一時停止") { togglePlayback() }
    private val close = iconButton(R.drawable.ic_playback_close, "ミニプレーヤーを閉じて再生を停止") { onClose() }
    private var bound: Player? = null
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = renderState()
    }

    init {
        contentDescription = "再生画面に戻る"
        background = GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = context.dp(Radius.CONTAINER).toFloat()
        }
        clipToOutline = true
        elevation = context.dp(8).toFloat()
        addView(video, LayoutParams(-1, -1))
        addView(message, LayoutParams(-1, -1))
        addView(playPause, LayoutParams(context.dp(40), context.dp(40), Gravity.BOTTOM or Gravity.START).apply {
            setMargins(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
        })
        addView(close, LayoutParams(context.dp(40), context.dp(40), Gravity.TOP or Gravity.END).apply {
            setMargins(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
        })
        id = View.generateViewId()
        playPause.id = View.generateViewId()
        close.id = View.generateViewId()
        nextFocusLeftId = playPause.id
        nextFocusRightId = close.id
        playPause.nextFocusRightId = id
        close.nextFocusLeftId = id
        isFocusable = true
        descendantFocusability = FOCUS_BEFORE_DESCENDANTS
        setOnClickListener { onExpand() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 42% of the available width at 16:9, but never taller than 45% of the available height (landscape).
        var width = MeasureSpec.getSize(widthMeasureSpec) * 42 / 100
        var height = width * 9 / 16
        val available = MeasureSpec.getSize(heightMeasureSpec)
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED && available > 0 && height > available * 45 / 100) {
            height = available * 45 / 100
            width = height * 16 / 9
        }
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
    }

    /** Binds the shared player (or none). Passing the same player re-takes the video surface. */
    fun bind(player: Player?, failure: String?, retake: Boolean) {
        if (bound !== player) {
            bound?.removeListener(listener)
            bound = player
            player?.addListener(listener)
        }
        // PlayerView ignores a repeated setPlayer; reset it so the surface moves back from the full player.
        if (video.player !== player || retake) {
            video.player = null
            video.player = player
        }
        message.text = failure ?: if (player == null) "再生は停止しています" else ""
        message.isVisible = message.text.isNotEmpty()
        renderState()
    }

    fun unbind() {
        bound?.removeListener(listener)
        bound = null
        video.player = null
        keepScreenOn = false
    }

    private fun togglePlayback() {
        val player = bound ?: return onExpand()
        // A finished recording restarts from the full player, which also resets captions and history.
        if (player.playbackState == Player.STATE_ENDED) return onExpand()
        if (player.playWhenReady) player.pause() else player.play()
        renderState()
    }

    private fun renderState() {
        val player = bound
        val playing = player != null && player.playWhenReady && player.playbackState != Player.STATE_ENDED
        playPause.isVisible = player != null
        playPause.setImageResource(if (playing) R.drawable.ic_playback_pause else R.drawable.ic_playback_play)
        playPause.contentDescription = if (playing) "一時停止" else "再生"
        keepScreenOn = player?.isPlaying == true
    }

    private fun iconButton(icon: Int, description: String, action: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        contentDescription = description
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x8C000000.toInt())
        }
        val inset = context.dp(6)
        setPadding(inset, inset, inset, inset)
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        setOnClickListener { action() }
    }
}
