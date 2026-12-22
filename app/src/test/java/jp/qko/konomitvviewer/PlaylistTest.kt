package jp.qko.konomitvviewer

import org.junit.Assert.*
import org.junit.Test

class PlaylistTest {
    private val items = (1..3).map { PlaylistItem(it, "Sample $it") }
    private val queue = PlaylistQueue(items)

    @Test fun edgesDoNotWrap() {
        assertTrue(isCategorySwipe(-100f, 0f, 56))
        assertNull(swipeCategory(0, 5, 100f, 0f, 56))
        assertNull(swipeCategory(4, 5, -100f, 0f, 56))
        assertNull(swipeCategory(0, 1, -100f, 0f, 56))
    }

    @Test fun adjacentTabs() {
        assertEquals(2, swipeCategory(1, 4, -100f, 5f, 56))
        assertEquals(0, swipeCategory(1, 4, 100f, 5f, 56))
    }

    @Test fun ignoreShortOrDiagonal() {
        assertNull(swipeCategory(1, 4, 55f, 0f, 56))
        assertNull(swipeCategory(1, 4, -90f, 60f, 56))
    }

    @Test fun preserveFirstOccurrence() {
        val list = Playlist("test", "name", items.take(1))
        assertEquals(items, list.append(items + items).items)
    }

    @Test fun advanceInOrder() {
        assertEquals(2, queue.next()?.current?.id)
        assertFalse(queue.shouldReturn(true))
    }

    @Test fun skipMissing() {
        assertEquals(3, queue.next()?.afterLookup(false)?.afterLookup(true)?.current?.id)
        assertNull(queue.afterLookup(false)?.afterLookup(false)?.afterLookup(false))
    }

    @Test fun endPolicy() {
        val last = queue.copy(index = 2)
        assertNull(last.next())
        assertTrue(last.shouldReturn(true))
        assertFalse(last.shouldReturn(false))
    }
}
