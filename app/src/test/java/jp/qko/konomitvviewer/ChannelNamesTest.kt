package jp.qko.konomitvviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelNamesTest {
    @Test fun resolvesProvisionalSkyNamesByDisplayId() {
        assertEquals("KNTV", displayChannelName("sky657", "プレミアム33425"))
        assertEquals("パラダイステレビ", displayChannelName("sky946", "プレミアム33300"))
    }

    @Test fun preservesUnmappedOrAlreadyNamedStations() {
        assertEquals("プレミアム33425", displayChannelName("sky999", "プレミアム33425"))
        assertEquals("NHK総合", displayChannelName("gr011", "NHK総合"))
        assertEquals("局の実名", displayChannelName("sky657", "局の実名"))
    }

    @Test fun preservesMissingInputs() {
        assertNull(displayChannelName(null, null))
        assertNull(displayChannelName("sky657", null))
        assertEquals("", displayChannelName("", ""))
        assertEquals("プレミアム33425", displayChannelName(null, "プレミアム33425"))
    }
}
