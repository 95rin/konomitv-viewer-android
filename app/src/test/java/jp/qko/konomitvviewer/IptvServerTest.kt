package jp.qko.konomitvviewer

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IptvServerTest {
    @Test fun onlyMatchingScheduledJobCanBeCancelled() {
        val job = IptvServer.Job("7", "A", "News", 100, 200, "scheduled", 0, null, null)
        assertTrue(job.matches("A", "News", 100))
        assertFalse(job.matches("B", "News", 100))
        assertFalse(job.matches("A", "News", 101))
        assertFalse(job.matches("A", "Other", 100))
        assertFalse(job.copy(state = "done").matches("A", "News", 100))
        assertFalse(job.copy(state = "recording").matches("A", "News", 100))
    }

    @Test fun filePathAndQueryAreEncodedSeparately() = runBlocking {
        val url = IptvServer("https://example.invalid/sub/", "a+b&c").fileUrl("a/b")
        assertTrue(url.endsWith("/sub/api/files/a%2Fb?token=a%2Bb%26c"))
    }

    @Test fun blankConfigurationFailsBeforeNetworkAccess() {
        for (client in listOf(IptvServer("", "x"), IptvServer("https://example.invalid", " "))) {
            val error = assertThrows(IllegalStateException::class.java) { runBlocking { client.list() } }
            assertEquals("サーバー未設定", error.message)
        }
    }
}
