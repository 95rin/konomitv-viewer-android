package jp.qko.konomitvviewer

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData

/** Times are elapsed milliseconds from the selection, without stream URLs or credentials. */
@OptIn(UnstableApi::class)
internal class TuneTiming(private val started: Long, private val kind: String) : AnalyticsListener {
    var resolved: Long? = null
    @Volatile var firstByte: Long? = null
        private set
    private var manifest: Long? = null
    private var segment: Long? = null
    private var decoder: Long? = null
    private var reported = false

    fun receivedByte() {
        if (firstByte == null) firstByte = SystemClock.elapsedRealtime()
    }

    override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, info: LoadEventInfo, data: MediaLoadData) {
        when (data.dataType) {
            C.DATA_TYPE_MANIFEST -> if (manifest == null) manifest = info.elapsedRealtimeMs
            C.DATA_TYPE_MEDIA -> if (segment == null && kind == "hls") segment = info.elapsedRealtimeMs
        }
        if (reported && kind == "hls" && data.dataType == C.DATA_TYPE_MEDIA && segment == info.elapsedRealtimeMs) {
            Log.i(TAG, "hls first_segment_ms=${relative(segment)}")
        }
    }

    override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, name: String,
        initializedTimestampMs: Long, initializationDurationMs: Long) {
        if (decoder == null) decoder = initializedTimestampMs
    }

    override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
        if (reported) return
        reported = true
        Log.i(TAG, "kind=$kind resolve_ms=${relative(resolved)} manifest_ms=${relative(manifest)} " +
            "first_byte_ms=${relative(firstByte)} first_segment_ms=${relative(segment)} " +
            "decoder_ms=${relative(decoder)} first_frame_ms=${relative(renderTimeMs)}")
    }

    private fun relative(time: Long?) = time?.let { (it - started).coerceAtLeast(0).toString() } ?: "NA"

    companion object {
        private const val TAG = "KonomiTune"
    }
}
