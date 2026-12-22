package jp.qko.konomitvviewer

import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EpgCacheTest {
    private lateinit var directory: File
    private val zone = ZoneId.of("Asia/Tokyo")
    private val day = ZonedDateTime.of(2026, 12, 10, 4, 0, 0, 0, zone)
    private var now = day.plusHours(8).toInstant().toEpochMilli()
    private val server = "https://tv.example.test"
    private val key = EpgKey(day, "GR", emptyList())

    /** Mock server: counts requests and returns a timetable stamped with the request number. */
    private var requests = 0
    private val fetch: suspend () -> EpgResponse = {
        requests++
        response("番組 $requests")
    }
    private val shown = mutableListOf<Pair<String, Boolean>>()
    private val show: (EpgResponse, Boolean) -> Unit = { response, fromCache ->
        shown += response.channels.first().programs.first().title to fromCache
    }

    @Before fun setUp() { directory = Files.createTempDirectory("epg").toFile() }
    @After fun tearDown() { directory.deleteRecursively() }

    private fun cache() = EpgCache(directory) { now }
    private fun open(cache: EpgCache, force: Boolean = false, server: String = this.server) =
        runBlocking { loadWithCache(cache, server, key, force, fetch, show) }

    private fun response(title: String) = EpgResponse(
        listOf(EpgChannel(ChannelInfo("NID1-SID1", "gr011", "テスト"),
            listOf(EpgProgram("1", title, "2026-12-10T12:00:00+09:00", "2026-12-10T13:00:00+09:00")))),
        EpgRange("2026-12-09T04:00:00+09:00", "2026-12-17T04:00:00+09:00"),
    )

    @Test
    fun firstOpenFetchesThenSecondOpenIsServedFromCacheWithoutRequest() {
        open(cache())
        assertEquals(listOf("番組 1" to false), shown)
        assertEquals(1, requests)

        // App restart: a new cache instance reads the persisted file and shows it immediately.
        now += 10 * 60_000L
        shown.clear()
        open(cache())
        assertEquals(listOf("番組 1" to true), shown)
        assertEquals(1, requests)
    }

    @Test
    fun staleEntryIsShownImmediatelyThenRevalidated() {
        val cache = cache()
        open(cache)
        now += EpgCache.FRESH_FOR.toMillis() + 1
        shown.clear()
        open(cache)
        assertEquals(listOf("番組 1" to true, "番組 2" to false), shown)
        assertEquals(2, requests)
        // The revalidated response is fresh again.
        shown.clear()
        open(cache)
        assertEquals(listOf("番組 2" to true), shown)
        assertEquals(2, requests)
    }

    @Test
    fun unchangedRevalidationDoesNotRedraw() {
        val cache = cache()
        runBlocking { loadWithCache(cache, server, key, false, { response("同じ") }, show) }
        val persisted = directory.listFiles()!!.single()
        val originalBytes = persisted.readBytes()
        now += EpgCache.FRESH_FOR.toMillis() + 1
        shown.clear()
        runBlocking { loadWithCache(cache, server, key, false, { requests++; response("同じ") }, show) }
        assertEquals(listOf("同じ" to true), shown)
        assertEquals(1, requests)
        assertTrue(originalBytes.contentEquals(persisted.readBytes()))
        val reopened = cache().read(server, key)!!
        assertTrue(reopened.fresh)
        assertEquals(now, reopened.fetchedAtMillis)
    }

    @Test
    fun refreshButtonForcesRequestEvenWhenFresh() {
        val cache = cache()
        open(cache)
        shown.clear()
        open(cache, force = true)
        assertEquals(listOf("番組 2" to false), shown)
        assertEquals(2, requests)
        assertEquals("番組 2", cache.read(server, key)!!.response.channels[0].programs[0].title)
    }

    @Test
    fun changingServerInvalidatesCache() {
        val cache = cache()
        open(cache)
        cache.writeChannels(server, emptyList())
        // Another server never sees the first server's data.
        shown.clear()
        open(cache, server = "https://other.example.test")
        assertEquals(listOf("番組 2" to false), shown)
        assertEquals(2, requests)
        // Saving a new connection clears everything (TimetablePage.reset).
        cache.clear()
        assertNull(cache().read(server, key))
        assertNull(cache().readChannels(server))
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun expiredCoverageAndOldEntriesAreNotUsed() {
        val cache = cache()
        cache.write(server, key, response("a"))
        now = day.plusHours(24).toInstant().toEpochMilli()
        assertNull(cache().read(server, key))

        now = day.plusHours(1).toInstant().toEpochMilli()
        val nextDay = EpgKey(day.plusDays(1), "GR", emptyList())
        cache.write(server, nextDay, response("b"))
        now += EpgCache.MAX_AGE.toMillis()
        assertNull(cache().read(server, nextDay))
    }

    @Test
    fun entryCountIsBounded() {
        val cache = cache()
        repeat(EpgCache.MAX_ENTRIES + 5) { index ->
            now += 1_000
            cache.write(server, EpgKey(day.plusDays(index.toLong()), "GR", emptyList()), response("$index"))
        }
        val files = directory.listFiles { file -> file.name.startsWith("epg_") }.orEmpty()
        assertEquals(EpgCache.MAX_ENTRIES, files.size)
        assertNull(cache().read(server, key))
        assertNotNull(cache().read(server, EpgKey(day.plusDays(EpgCache.MAX_ENTRIES + 4L), "GR", emptyList())))
    }

    @Test
    fun reservationChangeDropsTimetablesButKeepsChannels() {
        val cache = cache()
        cache.write(server, key, response("a"))
        cache.writeChannels(server, emptyList())
        cache.clearTimetables()
        assertNull(cache().read(server, key))
        assertNotNull(cache().readChannels(server))
    }

    @Test
    fun corruptFileIsDiscarded() {
        val cache = cache()
        cache.write(server, key, response("a"))
        directory.listFiles { file -> file.name.startsWith("epg_") }!!.single().writeText("{broken")
        assertNull(cache().read(server, key))
        assertFalse(directory.listFiles { file -> file.name.startsWith("epg_") }!!.isNotEmpty())
    }
}
