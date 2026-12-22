package jp.qko.konomitvviewer

import java.io.ByteArrayOutputStream

internal enum class CaptionKind(val indicator: Int) { CAPTION(0x80), SUPERIMPOSE(0x81) }

internal data class CaptionSample(val pts90k: Long, val kind: CaptionKind, val data: ByteArray)

/** One parser per TS resource. */
internal class CaptionExtractor(private val emit: (CaptionSample) -> Unit) {
    private val packet = ByteArray(188)
    private var packetSize = 0
    private val pes = ByteArrayOutputStream()
    private var collecting = false
    private var continuity = -1
    private var expectedSize = 0

    fun feed(bytes: ByteArray, offset: Int, length: Int) {
        var cursor = offset
        val end = offset + length
        while (cursor < end) {
            if (packetSize == 0 && (bytes.u(cursor) != 0x47 ||
                    (cursor + packet.size < end && bytes.u(cursor + packet.size) != 0x47))) {
                cursor++
                continue
            }
            val count = minOf(end - cursor, packet.size - packetSize)
            bytes.copyInto(packet, packetSize, cursor, cursor + count)
            packetSize += count
            cursor += count
            if (packetSize == packet.size) {
                readPacket()
                packetSize = 0
            }
        }
    }

    private fun readPacket() {
        val pid = ((packet.u(1) and 31) shl 8) or packet.u(2)
        if (pid != 0x103) return
        val control = packet.u(3)
        val flags = (control shr 4) and 3
        val hasAdaptation = flags and 2 != 0
        if (packet.u(1) and 0x80 != 0 || control and 0xc0 != 0 ||
            (hasAdaptation && packet.u(4) > 0 && packet.u(5) and 0x80 != 0)) {
            clearPes()
            continuity = -1
            if (packet.u(1) and 0x80 != 0 || control and 0xc0 != 0) return
        }
        if (flags and 1 == 0) return
        val counter = control and 15
        if (counter == continuity) return
        if (continuity >= 0 && counter != ((continuity + 1) and 15)) clearPes()
        continuity = counter
        val offset = if (hasAdaptation) 5 + packet.u(4) else 4
        if (offset >= packet.size) return
        if (packet.u(1) and 0x40 != 0) {
            finish()
            collecting = true
        }
        if (!collecting) return
        pes.write(packet, offset, packet.size - offset)
        if (expectedSize == 0 && pes.size() >= 6) {
            val head = pes.toByteArray()
            val length = (head.u(4) shl 8) or head.u(5)
            if (length != 0) expectedSize = length + 6
        }
        if (expectedSize > 0 && pes.size() >= expectedSize) finish()
        if (pes.size() > 65536 + 188) clearPes()
    }

    fun finish() {
        if (collecting && pes.size() >= maxOf(14, expectedSize)) {
            val bytes = pes.toByteArray()
            if (bytes.u(0) == 0 && bytes.u(1) == 0 && bytes.u(2) == 1 &&
                bytes.u(7) and 0x80 != 0 && bytes.u(8) >= 5 &&
                bytes.u(9) and 1 != 0 && bytes.u(11) and 1 != 0 && bytes.u(13) and 1 != 0) {
                val pts = ((bytes.u(9) and 14).toLong() shl 29) or
                    (bytes.u(10).toLong() shl 22) or ((bytes.u(11) and 254).toLong() shl 14) or
                    (bytes.u(12).toLong() shl 7) or (bytes.u(13).toLong() shr 1)
                readId3(bytes, 9 + bytes.u(8), expectedSize.takeIf { it != 0 } ?: bytes.size, pts)
            }
        }
        clearPes()
    }

    private fun clearPes() {
        pes.reset()
        expectedSize = 0
        collecting = false
    }

    private fun readId3(bytes: ByteArray, start: Int, limit: Int, pts: Long) {
        if (start + 10 > limit || bytes.decodeToString(start, start + 3) != "ID3") return
        val version = bytes.u(start + 3)
        if (version !in 3..4) return
        val size = bytes.sizeAt(start + 6, synchsafe = true)
        if (size < 0 || size > limit - start - 10) return
        val flags = bytes.u(start + 5)
        val body = start + 10
        if (version == 3 && flags and 0x80 != 0) {
            val decoded = removeUnsynchronization(bytes, body, body + size)
            readFrames(decoded, 0, decoded.size, version, flags and 0x7f, pts)
        } else {
            readFrames(bytes, body, body + size, version, flags, pts)
        }
    }

    private fun readFrames(bytes: ByteArray, start: Int, end: Int, version: Int, flags: Int, pts: Long) {
        var frame = start
        if (flags and 0x40 != 0) {
            if (frame + 4 > end) return
            val extended = bytes.sizeAt(frame, synchsafe = version == 4)
            if (extended < 0 || extended > end - frame) return
            frame += extended + if (version == 3) 4 else 0
        }
        while (frame + 10 <= end) {
            val length = bytes.sizeAt(frame + 4, synchsafe = version == 4)
            val body = frame + 10
            if (length <= 0 || length > end - body) return
            val next = body + length
            val format = bytes.u(frame + 9)
            if (bytes.decodeToString(frame, frame + 4) == "PRIV" &&
                (if (version == 3) format and 0xe0 == 0 else format and 0x4d == 0) &&
                next > body + 12 && bytes.decodeToString(body, body + 11) == "aribb24.js\u0000") {
                val indicator = body + 11
                CaptionKind.entries.firstOrNull { it.indicator == bytes.u(indicator) }?.let { kind ->
                    val data = if (flags and 0x80 != 0 || (version == 4 && format and 2 != 0)) {
                        removeUnsynchronization(bytes, indicator + 1, next)
                    } else bytes.copyOfRange(indicator + 1, next)
                    emit(CaptionSample(pts, kind, data))
                }
            }
            frame = next
        }
    }

    private fun removeUnsynchronization(bytes: ByteArray, start: Int, end: Int): ByteArray {
        val output = ByteArrayOutputStream(end - start)
        var index = start
        while (index < end) {
            val value = bytes.u(index++)
            output.write(value)
            if (value == 255 && index < end && bytes.u(index) == 0) index++
        }
        return output.toByteArray()
    }

    private fun ByteArray.u(index: Int) = this[index].toInt() and 255

    private fun ByteArray.sizeAt(index: Int, synchsafe: Boolean): Int {
        var size = 0L
        repeat(4) {
            val value = u(index + it)
            if (synchsafe && value > 127) return -1
            size = (size shl if (synchsafe) 7 else 8) or value.toLong()
        }
        return if (size <= Int.MAX_VALUE) size.toInt() else -1
    }
}
