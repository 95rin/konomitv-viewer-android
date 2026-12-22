package jp.qko.konomitvviewer

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteNavigationTest {
    @Test fun selectsContainingProgramIncludingStartBoundary() {
        val programs = listOf(ProgramInterval(0, 30), ProgramInterval(30, 90))
        assertEquals(1, closestProgram(programs, 30))
        assertEquals(1, closestProgram(programs, 70))
    }

    @Test fun selectsNearestAcrossGapsAndUsesEarlierStartForTies() {
        val programs = listOf(ProgramInterval(0, 20), ProgramInterval(41, 80))
        assertEquals(0, closestProgram(programs, 30))
        assertEquals(1, closestProgram(programs, 31))
        assertNull(closestProgram(emptyList(), 30))
    }

    @Test fun arrowsAndConfirmUsePlatformFocusInControls() {
        assertEquals(PlaybackRemoteAction.UP, playbackRemoteAction(KeyEvent.KEYCODE_DPAD_UP, false))
        assertEquals(PlaybackRemoteAction.TOGGLE, playbackRemoteAction(KeyEvent.KEYCODE_ENTER, false))
        assertNull(playbackRemoteAction(KeyEvent.KEYCODE_DPAD_UP, true))
        assertNull(playbackRemoteAction(KeyEvent.KEYCODE_ENTER, true))
        assertEquals(PlaybackRemoteAction.CHANNEL_UP, playbackRemoteAction(KeyEvent.KEYCODE_CHANNEL_UP, true))
        assertEquals(PlaybackRemoteAction.TOGGLE, playbackRemoteAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, true))
        assertNull(playbackRemoteAction(KeyEvent.KEYCODE_VOLUME_UP, false))
        assertNull(playbackRemoteAction(KeyEvent.KEYCODE_BACK, false))
    }

    @Test fun recordingOffsetsAreSymmetric() {
        assertEquals(-10_000L, remoteSeekOffset(forward = false, longSeek = false))
        assertEquals(10_000L, remoteSeekOffset(forward = true, longSeek = false))
        assertEquals(-30_000L, remoteSeekOffset(forward = false, longSeek = true))
        assertEquals(30_000L, remoteSeekOffset(forward = true, longSeek = true))
    }
}
