package jp.qko.konomitvviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IptvPlaylistTest {
    @Test fun fullTitlesKeepDistinctGroupsInOrderAfterKansai() {
        val titles = listOf("CS | EU 01", "BS | EU 01", "CS | EU 01 | NSFW", "Kansai | EU 01",
            "CS | EU 02", "CS | EU 01")
        val lines = titles.flatMapIndexed { index, group ->
            listOf("""#EXTINF:-1 group-title="$group",Station $index""", "https://example.invalid/$index")
        }
        val groups = IptvPlaylist.parse(lines.asSequence())
        assertEquals(listOf(titles[3], titles[0], titles[1], titles[4]), groups.keys.toList())
        assertEquals(listOf("Station 0", "Station 5"), groups.getValue(titles[0]).map { it.name })
    }

    @Test fun readsMetadataAndUsesLastComma() {
        val lines = sequenceOf("#EXTM3U",
            """#EXTINF:-1 tvg-id="abc" tvg-logo="https://example.invalid/a.png" group-title="Tokyo | EU 01",extra, ABC""",
            "http://example.invalid/a.ts")
        assertEquals(IptvChannel("abc", "https://example.invalid/a.png", "ABC", "http://example.invalid/a.ts"),
            IptvPlaylist.parse(lines).getValue("Tokyo | EU 01").single())
    }

    @Test fun skipsBrokenAndExcludedEntries() {
        val lines = sequenceOf("""#EXTINF:-1 group-title="BS",Bad""", "file:///local", "https://example.invalid/orphan",
            """#EXTINF:-1 group-title="nsfw extra",Hidden""", "https://example.invalid/hidden",
            """#EXTINF:-1 group-title="BS",Missing""")
        assertTrue(IptvPlaylist.parse(lines).isEmpty())
    }
}
