package jp.qko.konomitvviewer

import android.view.KeyEvent
import android.view.View

internal fun Int.isRemoteConfirm() = this == KeyEvent.KEYCODE_DPAD_CENTER || this == KeyEvent.KEYCODE_ENTER

internal fun View.allowRemoteExitFromEditor() {
    setOnKeyListener { view, key, event ->
        val direction = when (key) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            else -> return@setOnKeyListener false
        }
        event.action == KeyEvent.ACTION_DOWN && view.focusSearch(direction)?.requestFocus(direction) == true
    }
}

internal data class ProgramInterval(val start: Int, val end: Int)

/** Keep the original time across consecutive horizontal presses, including across gaps. */
internal fun closestProgram(intervals: List<ProgramInterval>, minute: Int): Int? =
    intervals.indices.minWithOrNull(compareBy(
        { index ->
            val item = intervals[index]
            when {
                minute < item.start -> item.start - minute
                minute >= item.end -> minute - item.end + 1
                else -> 0
            }
        },
        { intervals[it].start },
    ))

internal enum class PlaybackRemoteAction {
    CONTROLS, TOGGLE, PLAY, PAUSE, LEFT, RIGHT, PREVIOUS, NEXT, UP, DOWN, CHANNEL_UP, CHANNEL_DOWN,
}

internal val repeatingRemoteActions = setOf(
    PlaybackRemoteAction.LEFT, PlaybackRemoteAction.RIGHT, PlaybackRemoteAction.UP, PlaybackRemoteAction.DOWN,
    PlaybackRemoteAction.CHANNEL_UP, PlaybackRemoteAction.CHANNEL_DOWN,
)

internal fun playbackRemoteAction(key: Int, controls: Boolean): PlaybackRemoteAction? {
    return when (key) {
        KeyEvent.KEYCODE_MENU -> PlaybackRemoteAction.CONTROLS
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> PlaybackRemoteAction.TOGGLE
        KeyEvent.KEYCODE_MEDIA_PLAY -> PlaybackRemoteAction.PLAY
        KeyEvent.KEYCODE_MEDIA_PAUSE -> PlaybackRemoteAction.PAUSE
        KeyEvent.KEYCODE_MEDIA_REWIND -> PlaybackRemoteAction.LEFT
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> PlaybackRemoteAction.RIGHT
        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> PlaybackRemoteAction.PREVIOUS
        KeyEvent.KEYCODE_MEDIA_NEXT -> PlaybackRemoteAction.NEXT
        KeyEvent.KEYCODE_CHANNEL_UP -> PlaybackRemoteAction.CHANNEL_UP
        KeyEvent.KEYCODE_CHANNEL_DOWN -> PlaybackRemoteAction.CHANNEL_DOWN
        else -> if (controls) null else when (key) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> PlaybackRemoteAction.TOGGLE
            KeyEvent.KEYCODE_DPAD_LEFT -> PlaybackRemoteAction.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> PlaybackRemoteAction.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> PlaybackRemoteAction.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> PlaybackRemoteAction.DOWN
            else -> null
        }
    }
}

internal fun remoteSeekOffset(forward: Boolean, longSeek: Boolean): Long {
    val magnitude = if (longSeek) 30_000L else 10_000L
    return if (forward) magnitude else -magnitude
}
