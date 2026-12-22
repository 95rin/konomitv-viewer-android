package jp.qko.konomitvviewer

import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogColumnsTest {
    @Test fun channelBreakpoints() {
        val cases = mapOf(360 to 1, 599 to 1, 600 to 2, 800 to 2, 899 to 2,
            900 to 3, 1024 to 3, 1399 to 3, 1400 to 4, 1920 to 4)
        cases.forEach { (width, columns) ->
            assertEquals("Channel columns at ${width}dp", columns, channelColumns(width))
        }
    }

    @Test fun recordingBreakpoints() {
        val cases = mapOf(360 to 1, 599 to 1, 600 to 2, 800 to 2, 999 to 2,
            1000 to 3, 1024 to 3, 1400 to 3)
        cases.forEach { (width, columns) ->
            assertEquals("Recording columns at ${width}dp", columns, recordingColumns(width))
        }
    }
}
