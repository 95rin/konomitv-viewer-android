package jp.qko.konomitvviewer

internal const val QUALITY_COOLDOWN_MS = 30_000L

internal class AdaptiveQuality(quality: PlaybackQuality) {
    private val lower = playbackQualities.indexOf(quality.base).takeIf { it >= 0 }
        ?.let { playbackQualities.getOrNull(it + 1) }
    private val lowBandwidthThresholdBps = quality.nominalKbps * 750L
    private var hasPlayed = false
    private var bufferingSince: Long? = null
    private var lastRebuffer: Long? = null
    private var lowBandwidthSince: Long? = null

    fun reset() {
        hasPlayed = false
        clearEvidence()
    }

    fun observe(
        now: Long,
        monitoringAllowed: Boolean,
        playing: Boolean,
        buffering: Boolean,
        bufferedMs: Long,
        estimatedBps: Long?,
    ): String? {
        hasPlayed = hasPlayed || playing
        if (!monitoringAllowed || !hasPlayed || (!playing && !buffering) || lower == null) {
            clearEvidence()
            return null
        }

        if (buffering) {
            if (bufferingSince == null) bufferingSince = now
        } else {
            val start = bufferingSince
            if (start != null && now - start >= 2_000) lastRebuffer = now
            bufferingSince = null
        }

        val lowBandwidth = estimatedBps != null &&
            estimatedBps < lowBandwidthThresholdBps && bufferedMs < 2_000
        if (lowBandwidth) {
            if (lowBandwidthSince == null) lowBandwidthSince = now
        } else {
            lowBandwidthSince = null
        }

        val stallDuration = bufferingSince?.let { now - it } ?: 0L
        val repeatedStall = stallDuration >= 2_000 && lastRebuffer?.let { now - it <= 20_000 } == true
        val sustainedShortage = lowBandwidthSince?.let { now - it >= 5_000 } == true
        return if (repeatedStall || stallDuration >= 8_000 || sustainedShortage) {
            lower
        } else {
            null
        }
    }

    private fun clearEvidence() {
        bufferingSince = null
        lastRebuffer = null
        lowBandwidthSince = null
    }
}

// Nominal video + audio rates of the KonomiTV encoding presets, in kbps.
private val PlaybackQuality.nominalKbps: Int
    get() = when (base) {
        "1080p-60fps" -> if (hevc) 3692 else 9756
        "1080p" -> if (hevc) 3192 else 9756
        "810p" -> if (hevc) 2692 else 5692
        "720p" -> if (hevc) 2192 else 4692
        "540p" -> if (hevc) 1592 else 3192
        "480p" -> if (hevc) 1242 else 2192
        "360p" -> if (hevc) 878 else 1228
        else -> if (hevc) 578 else 678
    }
