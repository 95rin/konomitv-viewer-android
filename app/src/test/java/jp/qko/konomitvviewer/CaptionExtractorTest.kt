package jp.qko.konomitvviewer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptionExtractorTest {
    @Test
    fun reassemblesBothKindsAcrossTsPacketsAndReadBoundaries() {
        val pts = (1L shl 32) + 123_456
        val caption = ByteArray(218) { it.toByte() }.apply { this[0] = 0x80.toByte() }
        val superimpose = byteArrayOf(0x81.toByte(), 0xff.toByte(), 0xf0.toByte(), 42)
        val fixture = packetize(pes(pts, caption)) + packetize(pes(pts + 90_000, superimpose), 2)
        val samples = mutableListOf<CaptionSample>()
        val extractor = CaptionExtractor(samples::add)
        for (offset in fixture.indices step 37) extractor.feed(fixture, offset, minOf(37, fixture.size - offset))
        extractor.finish()

        assertEquals(listOf(pts, pts + 90_000), samples.map { it.pts90k })
        assertEquals(listOf(CaptionKind.CAPTION, CaptionKind.SUPERIMPOSE), samples.map { it.kind })
        assertArrayEquals(caption.copyOfRange(1, caption.size), samples[0].data)
        assertArrayEquals(superimpose.copyOfRange(1, superimpose.size), samples[1].data)
    }

    @Test
    fun discardsTruncatedPesAndRecoversAtTheNextStart() {
        val lost = packetize(pes(100, ByteArray(370).apply { this[0] = 0x80.toByte() }))
        val valid = packetize(pes(200, byteArrayOf(0x81.toByte(), 12)), 3)
        val fixture = lost.copyOfRange(0, 188) + lost.copyOfRange(376, 564) + valid
        val samples = mutableListOf<CaptionSample>()
        CaptionExtractor(samples::add).apply {
            feed(fixture, 0, fixture.size)
            finish()
        }
        assertEquals(listOf(200L), samples.map { it.pts90k })
    }

    private fun synchsafe(size: Int) =
        intArrayOf(21, 14, 7, 0).map { ((size shr it) and 127).toByte() }.toByteArray()

    private fun pes(pts: Long, data: ByteArray): ByteArray {
        val priv = "aribb24.js\u0000".encodeToByteArray() + data
        val frame = "PRIV".encodeToByteArray() + synchsafe(priv.size) + byteArrayOf(0, 0) + priv
        val tag = byteArrayOf(0x49, 0x44, 0x33, 4, 0, 0) + synchsafe(frame.size) + frame
        val length = tag.size + 8
        val stamp = intArrayOf(
            0x21 or (((pts shr 30).toInt() and 7) shl 1),
            (pts shr 22).toInt(),
            ((pts shr 14).toInt() and 0xfe) or 1,
            (pts shr 7).toInt(),
            (pts.toInt() shl 1) or 1,
        ).map(Int::toByte).toByteArray()
        return byteArrayOf(0, 0, 1, 0xbd.toByte(), (length shr 8).toByte(), length.toByte(),
            0x80.toByte(), 0x80.toByte(), 5) + stamp + tag
    }

    private fun packetize(pes: ByteArray, counter: Int = 0): ByteArray =
        pes.asList().chunked(184).flatMapIndexed { index, payload ->
            val packet = ByteArray(188) { 0xff.toByte() }
            packet[0] = 0x47
            packet[1] = (if (index == 0) 0x41 else 0x01).toByte()
            packet[2] = 0x03
            val adaptation = 184 - payload.size
            val offset = 4 + adaptation
            packet[3] = ((if (adaptation > 0) 0x30 else 0x10) or ((counter + index) and 15)).toByte()
            if (adaptation > 0) packet[4] = (adaptation - 1).toByte()
            if (adaptation > 1) packet[5] = 0
            payload.toByteArray().copyInto(packet, offset)
            packet.asList()
        }.toByteArray()
}
