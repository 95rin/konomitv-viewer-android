package jp.qko.konomitvviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdaptiveQualityTest {
    @Test
    fun repeatedRebufferLowersOneStep() {
        val quality = PlaybackQuality("720p", hevc = true, fps24 = true)
        val monitor = AdaptiveQuality(quality)
        assertNull(monitor.sample(0))
        assertNull(monitor.sample(1_000, buffering = true))
        assertNull(monitor.sample(3_000))
        assertNull(monitor.sample(4_000, buffering = true))
        assertEquals("540p", monitor.sample(6_000, buffering = true))
    }

    @Test
    fun singleShortInterruptionAndInitialLoadingDoNotLower() {
        val monitor = AdaptiveQuality(PlaybackQuality("720p", false, false))
        assertNull(monitor.sample(0, buffering = true))
        assertNull(monitor.sample(15_000, buffering = true))
        assertNull(monitor.sample(16_000))
        assertNull(monitor.sample(17_000, buffering = true))
        assertNull(monitor.sample(18_000))
        assertNull(monitor.sample(19_000, buffering = true))
        assertNull(monitor.sample(21_000, buffering = true))
    }

    @Test
    fun lowBandwidthRequiresSustainedLowBuffer() {
        val quality = PlaybackQuality("480p", false, false)
        val monitor = AdaptiveQuality(quality)
        assertNull(monitor.sample(0, bandwidth = 400_000))
        assertNull(monitor.sample(10_000, bandwidth = 400_000))
        assertNull(monitor.sample(11_000, bandwidth = 400_000, bufferedMs = 1_000))
        assertEquals("360p", monitor.sample(16_000, bandwidth = 400_000, bufferedMs = 1_000))
    }

    @Test
    fun cooldownAndSeekClearEvidenceAndMinimumNeverChanges() {
        val quality = PlaybackQuality("360p", false, false)
        val monitor = AdaptiveQuality(quality)
        assertNull(monitor.sample(0))
        assertNull(monitor.sample(1_000, buffering = true))
        assertNull(monitor.sample(9_000, buffering = true, allowed = false))
        assertNull(monitor.sample(30_000, buffering = true))
        monitor.reset()
        assertNull(monitor.sample(38_000, buffering = true))
        assertNull(monitor.sample(39_000))
        assertNull(monitor.sample(40_000, buffering = true))
        val minimum = quality.copy(base = "240p")
        assertEquals(minimum.base, monitor.sample(48_000, buffering = true))
        val minimumMonitor = AdaptiveQuality(minimum)
        assertNull(minimumMonitor.sample(0))
        assertNull(minimumMonitor.sample(1_000, buffering = true))
        assertNull(minimumMonitor.sample(9_000, buffering = true))
        assertNull(minimumMonitor.sample(10_000, bandwidth = 100_000_000))
    }

    private fun AdaptiveQuality.sample(
        now: Long,
        buffering: Boolean = false,
        allowed: Boolean = true,
        bandwidth: Long? = null,
        bufferedMs: Long = 3_000,
    ) = observe(now, allowed, !buffering, buffering, bufferedMs, bandwidth)
}
