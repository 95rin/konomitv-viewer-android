package jp.qko.konomitvviewer

internal sealed interface PlaybackTarget {
    val title: String

    data class Live(val channelId: String, override val title: String, val program: String?, val programStart: String? = null,
        val channelOrder: List<String> = emptyList(),
    ) : PlaybackTarget
    data class Recording(val programId: Int, override val title: String, val channelName: String? = null) : PlaybackTarget
}

internal val playbackQualities = listOf("1080p-60fps", "1080p", "810p", "720p", "540p", "480p", "360p", "240p")

internal data class PlaybackQuality(val base: String, val hevc: Boolean, val fps24: Boolean) {
    val apiValue: String get() = buildString {
        append(base)
        if (hevc) append("-hevc")
        if (fps24 && base != "1080p-60fps") append("-24fps")
    }
}
