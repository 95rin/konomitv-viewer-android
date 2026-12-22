package jp.qko.konomitvviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipRangeTest {
    @Test
    fun initialRangeStartsAtPositionAndFitsRecording() {
        assertEquals(ClipRange(5_000, 35_000), ClipRange.initial(5_000, 600_000))
        assertEquals(ClipRange(590_000, 600_000), ClipRange.initial(590_000, 600_000))
        assertEquals(ClipRange(599_000, 600_000), ClipRange.initial(600_000, 600_000))
        assertEquals(ClipRange(0, 30_000), ClipRange.initial(-10, 600_000))
    }

    @Test
    fun limitIs140Seconds() {
        assertNull(ClipRange(0, CLIP_MAX_MS).problem)
        assertEquals(ClipProblem.TOO_LONG, ClipRange(0, CLIP_MAX_MS + 1).problem)
        assertEquals(ClipProblem.TOO_SHORT, ClipRange(0, 999).problem)
        assertEquals(ClipProblem.ORDER, ClipRange(10_000, 10_000).problem)
        assertEquals(ClipProblem.ORDER, ClipRange(10_000, 9_000).problem)
    }

    @Test
    fun editsStayInsideRecording() {
        val range = ClipRange(1_000, 20_000)
        assertEquals(0L, range.withStart(-1_000, 60_000).startMs)
        assertEquals(60_000L, range.withEnd(61_000, 60_000).endMs)
        assertEquals(150_000L, range.withEnd(150_000, 0).endMs)
    }

    @Test
    fun formatsTimes() {
        assertEquals("01:05.3", clipTime(65_350))
        assertEquals("1:00:00.0", clipTime(3_600_000))
        assertEquals("2:20.0", clipLength(CLIP_MAX_MS))
        assertEquals("0:00.9", clipLength(999))
    }
}
