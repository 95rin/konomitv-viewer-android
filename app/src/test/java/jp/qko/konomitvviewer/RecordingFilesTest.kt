package jp.qko.konomitvviewer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RecordingFilesTest {
    private val start = "2026-12-16T21:00:00+09:00"
    private fun program(id: Int = 1, size: Long? = null) = RecordedProgram(
        id, RecordedVideoInfo(100 + id, "Recorded", 60.0, size),
        title = "ドラマＡ", start_time = start, end_time = start, duration = 60.0)
    private val file = RecordingFile("ドラマA.ts", "保存", 100, start)
    private fun index(vararg files: RecordingFile) = RecordingFiles(emptyList(), files.toList())

    @Test fun timeBoundariesAndUnknownStart() {
        for (time in listOf("11:58:00", "12:02:00")) {
            assertEquals("保存", index(file.copy(start = "2026-12-16T${time}Z")).match(program())?.folder)
        }
        for (time in listOf(null, "bad", "2026-12-16T12:02:01Z", "2026-12-16T11:57:59Z")) {
            assertNull(index(file.copy(start = time)).match(program()))
        }
    }

    @Test fun concurrentProgramsUseSizeAndNormalizedTitle() {
        val other = file.copy(file = "ニュース.ts", size = 200)
        assertEquals(file, index(other, file).match(program()))
        assertEquals(file, index(file, file.copy(file = "ドラマA_cut.ts", size = 200)).match(program(size = 100)))
        assertNull(index(other).match(program(size = 100)))
    }

    @Test fun ambiguousAndDuplicateNamesAreUnsafe() {
        assertNull(index(file, file.copy(folder = "")).match(program()))
        assertNull(index(file, file.copy(file = "ドラマA2.ts")).match(program()))
    }

    @Test fun sizeSummaryIncludesUnknownAndLargeFiles() {
        assertEquals("合計 3.00 GiB（ほか 1 件はサイズ不明）",
            sizeSummary(listOf(program(size = 1L shl 30), program(size = 2L shl 30), program())))
        assertEquals("合計サイズ不明（1 件）", sizeSummary(listOf(program())))
        assertEquals("合計 0 B", sizeSummary(listOf(program(size = 0))))
    }

    @Test fun sequentialDeleteContinuesAfterFailures() = runBlocking {
        val ids = mutableListOf<Int>()
        val result = deleteRecordings((1..4).map { program(it) }) {
            ids.add(it)
            if (it == 2) throw ApiError.BadStatus(403, "保護中")
            if (it == 3) throw ApiError.BadStatus(500)
        }
        assertEquals(listOf(1,2,3,4), ids)
        assertEquals("削除 2 件／失敗 2 件\nドラマＡ (#2)　保護中\nドラマＡ (#3)　HTTP 500", result.summary("削除"))
    }

    @Test(expected = CancellationException::class)
    fun cancellationStopsBatch() {
        runBlocking { deleteRecordings(listOf(program())) { throw CancellationException() } }
    }

    @Test fun moveMissingOrFailedResultIsReported() {
        val result = moveResults(listOf("a","b","c"), listOf(MoveResult("b", false, "重複"), MoveResult("a", true)))
        assertEquals(2, result.errors.size)
        assertTrue(result.summary("移動").contains("b　重複"))
    }

    @Test fun reservedFoldersAreReadOnly() {
        assertFalse(Folder("").editable)
        assertFalse(Folder("CM", builtin = true).editable)
        assertTrue(Folder("保存").editable)
    }
}
