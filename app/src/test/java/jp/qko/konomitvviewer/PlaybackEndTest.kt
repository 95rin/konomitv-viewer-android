package jp.qko.konomitvviewer

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackEndTest {
    @Test fun recordingEnded() = assertTrue(shouldReturnAfterPlayback(true, true, Player.STATE_ENDED))
    @Test fun liveEnded() = assertFalse(shouldReturnAfterPlayback(false, true, Player.STATE_ENDED))
    @Test fun disabled() = assertFalse(shouldReturnAfterPlayback(true, false, Player.STATE_ENDED))

    @Test fun unfinishedRecording() {
        for (state in listOf(Player.STATE_IDLE, Player.STATE_BUFFERING, Player.STATE_READY)) {
            assertFalse(shouldReturnAfterPlayback(true, true, state))
        }
    }
}
