package jp.qko.konomitvviewer

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingSortTest {
    private fun row(id: Int, title: String, station: String? = null, duration: Double = 60.0) =
        RecordingSortKey(id, title, station, Instant.ofEpochSecond(id.toLong()), duration)

    private fun sorted(sort: RecordingSort, vararg rows: RecordingSortKey) =
        sortRecordings(rows.toList(), sort) { it }.map { it.id }

    @Test fun episodeNumbersAndBroadcastTags() {
        assertEquals(listOf(5, 4, 3, 2, 1), sorted(RecordingSort.TITLE,
            row(1, "連続ドラマ #400"), row(2, "連続ドラマ #366"), row(3, "［字］連続ドラマ ＃３６５"),
            row(4, "[再] 連続ドラマ #99"), row(5, "連続ドラマ #9")))
    }

    @Test fun sameTitleUsesNewestThenId() {
        val newer = row(3, "[字] ニュース")
        assertEquals(listOf(3, 2, 1), sorted(RecordingSort.TITLE,
            row(1, "ニュース"), newer, row(2, "ニュース").copy(started = newer.started)))
    }

    @Test fun stationUsesJapaneseOrderThenNewestAndMissingLast() {
        assertEquals(listOf(4, 2, 1, 3), sorted(RecordingSort.STATION,
            row(1, "番組", "か局"), row(2, "番組", "あ局"), row(3, "番組"), row(4, "番組", "あ局")))
    }

    @Test fun longerDurationFirstThenNewest() {
        assertEquals(listOf(3, 1, 2), sorted(RecordingSort.DURATION,
            row(1, "番組", duration = 120.0), row(2, "番組"), row(3, "番組", duration = 120.0)))
    }
}
