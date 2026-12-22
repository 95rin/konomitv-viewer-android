package jp.qko.konomitvviewer

import java.util.Locale

/** Longest clip that can be posted with a free X account. */
internal const val CLIP_MAX_MS = 140_000L
internal const val CLIP_MIN_MS = 1_000L
internal const val CLIP_DEFAULT_MS = 30_000L
internal const val CLIP_NUDGE_MS = 1_000L

internal enum class ClipProblem(val message: String) {
    ORDER("終点を始点より後にしてください。"),
    TOO_SHORT("1 秒以上の区間を指定してください。"),
    TOO_LONG("上限 2:20（140 秒）を超えています。"),
}

/** A clip interval on the recording's playback timeline, in milliseconds. */
internal data class ClipRange(val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs

    val problem: ClipProblem?
        get() = when {
            lengthMs <= 0 -> ClipProblem.ORDER
            lengthMs < CLIP_MIN_MS -> ClipProblem.TOO_SHORT
            lengthMs > CLIP_MAX_MS -> ClipProblem.TOO_LONG
            else -> null
        }

    fun withStart(at: Long, durationMs: Long) = copy(startMs = clamp(at, durationMs))
    fun withEnd(at: Long, durationMs: Long) = copy(endMs = clamp(at, durationMs))

    companion object {
        /** Starts at the playback position and covers up to [CLIP_DEFAULT_MS] of the recording. */
        fun initial(positionMs: Long, durationMs: Long): ClipRange {
            val end = clamp(clamp(positionMs, durationMs) + CLIP_DEFAULT_MS, durationMs)
            val start = clamp(positionMs, durationMs).coerceAtMost(end - CLIP_MIN_MS).coerceAtLeast(0)
            return ClipRange(start, end)
        }

        private fun clamp(at: Long, durationMs: Long) =
            if (durationMs > 0) at.coerceIn(0, durationMs) else at.coerceAtLeast(0)
    }
}

/** Formats a position as `mm:ss.s` or `h:mm:ss.s`. */
internal fun clipTime(milliseconds: Long): String {
    val tenths = milliseconds.coerceAtLeast(0) / 100
    val seconds = tenths / 10
    return if (seconds >= 3600) {
        String.format(Locale.JAPAN, "%d:%02d:%02d.%d", seconds / 3600, seconds / 60 % 60, seconds % 60, tenths % 10)
    } else {
        String.format(Locale.JAPAN, "%02d:%02d.%d", seconds / 60, seconds % 60, tenths % 10)
    }
}

/** Formats a clip length as `m:ss.s`. */
internal fun clipLength(milliseconds: Long): String {
    val tenths = milliseconds.coerceAtLeast(0) / 100
    val seconds = tenths / 10
    return String.format(Locale.JAPAN, "%d:%02d.%d", seconds / 60, seconds % 60, tenths % 10)
}
