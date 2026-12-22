package jp.qko.konomitvviewer

import org.junit.Assert.*
import org.junit.Test

class CmTest {
    private val ranges = listOf(CmRange(1.0, 2.0001), CmRange(3.0, 5.0))

    @Test fun halfOpen() {
        assertNull(skipDestination(ranges, 999, 6000))
        assertEquals(2001L, skipDestination(ranges, 1000, 6000))
        assertEquals(2001L, skipDestination(ranges, 2000, 6000))
        assertNull(skipDestination(ranges, 2001, 6000))
        assertNull(skipDestination(ranges, 5000, 6000))
    }

    @Test fun endDoesNotRepeat() {
        assertEquals(4000L, skipDestination(ranges, 3500, 4000))
        assertNull(skipDestination(ranges, 4000, 4000))
        assertNull(skipDestination(ranges, 3500, -1))
    }

    @Test fun consecutiveBreaks() {
        val merged = breaks(ranges + listOf(CmRange(2.0, 3.0), CmRange(6.0, 5.0)))
        assertEquals(5000L, skipDestination(merged, 1200, 6000))
        assertNull(skipDestination(merged, 5000, 6000))
        assertNull(skipDestination(emptyList(), 0, 6000))
    }
}
