package jp.qko.konomitvviewer

import jp.qko.konomitvviewer.SwipePhase.*
import org.junit.Assert.*
import org.junit.Test

class ChannelSwipeTest {
    private fun SwipePhase.step(dx: Int, dy: Int, ms: Long = 100) =
        move(dx.toFloat(), dy.toFloat(), slop = 10, threshold = 56, elapsedMs = ms, timeoutMs = 500)

    @Test fun locksOnlyBeyondSlopAndStrictRatio() {
        assertEquals(TRACKING, TRACKING.step(10, 0))
        assertEquals(TRACKING, TRACKING.step(16, 8))
        assertEquals(LOCKED, TRACKING.step(-17, 8))
    }

    @Test fun downwardDriftDisallowsParentInterception() {
        val phase = TRACKING.step(45, 20)
        assertEquals(LOCKED, phase)
        assertTrue(phase.disallowIntercept)
        assertEquals(LOCKED, phase.step(50, 30))
    }

    @Test fun verticalGestureStopsTracking() {
        assertEquals(STOPPED, TRACKING.step(11, 11))
        assertEquals(STOPPED, TRACKING.step(5, -15).step(80, 0))
    }

    @Test fun verticalTurnReleasesParentEvenInsideSlop() {
        val phase = TRACKING.step(20, 2).step(8, 9)
        assertEquals(STOPPED, phase)
        assertFalse(phase.disallowIntercept)
    }

    @Test fun timeoutReleasesUnconfirmedGesture() {
        assertEquals(STOPPED, TRACKING.step(55, 0, 499).step(56, 0, 500))
        assertEquals(CONFIRMED, TRACKING.step(56, 0, 499).step(70, 0, 600))
    }

    @Test fun thresholdConsumesSwipeEvenAtEdge() {
        assertEquals(LOCKED, TRACKING.step(-55, 20))
        assertEquals(CONFIRMED, LOCKED.step(-56, 20))
        assertEquals(2, swipeCategory(1, 3, -56f, 20f, 56))
        assertNull(swipeCategory(2, 3, -56f, 20f, 56))
    }
}
