package jp.qko.konomitvviewer

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter

@OptIn(UnstableApi::class)
internal class StartupPlayback(context: Context, fast: Boolean) {
    val bandwidth = DefaultBandwidthMeter.Builder(context).build()
    val loadControl = StartupLoadControl(fast)
    val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setLoadControl(loadControl)
        .setBandwidthMeter(bandwidth)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(30_000)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .build()
}

@OptIn(UnstableApi::class)
internal class StartupLoadControl(@Volatile var fast: Boolean) : DefaultLoadControl() {
    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean =
        (fast && !parameters.rebuffering && parameters.bufferedDurationUs >= 250_000L) ||
            super.shouldStartPlayback(parameters)
}

internal fun PlaybackQuality.startupQuality(): PlaybackQuality =
    if (playbackQualities.indexOf(base) in 0 until playbackQualities.indexOf("480p")) copy(base = "480p") else this

@OptIn(UnstableApi::class)
internal class PreviewPlayback(
    val playback: StartupPlayback,
    val calls: PlaybackCalls,
    val captions: CaptionQueue,
    val ready: Boolean,
) {
    fun release() {
        calls.close()
        playback.player.release()
    }
}
