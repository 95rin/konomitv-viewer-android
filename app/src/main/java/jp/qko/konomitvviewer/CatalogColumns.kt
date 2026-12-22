package jp.qko.konomitvviewer

internal fun channelColumns(widthDp: Int): Int = when {
    widthDp >= 1400 -> 4
    widthDp >= 900 -> 3
    widthDp >= 600 -> 2
    else -> 1
}

internal fun recordingColumns(widthDp: Int): Int = when {
    widthDp >= 1000 -> 3
    widthDp >= 600 -> 2
    else -> 1
}

internal fun recordingTileColumns(widthDp: Int): Int = when {
    widthDp >= 1000 -> 4
    widthDp >= 600 -> 3
    else -> 2
}
