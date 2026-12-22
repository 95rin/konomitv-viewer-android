package jp.qko.konomitvviewer

import android.graphics.Bitmap
import androidx.annotation.Keep
import java.util.PriorityQueue

@Keep
internal data class CaptionImage(val x: Int, val y: Int, val width: Int, val height: Int, val pixels: IntArray)
@Keep
internal data class CaptionFrame(val pts: Long, val duration: Long, val images: Array<CaptionImage>)
internal data class CaptionBitmap(val x: Int, val y: Int, val bitmap: Bitmap)

@Keep
internal object NativeCaption {
    val available = try {
        System.loadLibrary("viewer_caption")
        true
    } catch (error: LinkageError) {
        android.util.Log.w("AribCaption", "Native renderer unavailable", error)
        false
    }
    external fun create(superimpose: Boolean): Long
    external fun destroy(handle: Long)
    external fun append(handle: Long, bytes: ByteArray, pts: Long)
    external fun render(handle: Long, pts: Long): CaptionFrame
}

internal class CaptionPlayback(private val queue: CaptionQueue) {
    private data class Pending(val at: Long, val order: Long, val sample: CaptionSample)
    private class Plane(superimpose: Boolean) {
        val handle = if (NativeCaption.available) NativeCaption.create(superimpose) else 0L
        var until = Long.MAX_VALUE
        var changed = false
        var images = emptyList<CaptionBitmap>()

        fun update(at: Long) {
            if (handle == 0L || (!changed && at < until)) return
            val frame = NativeCaption.render(handle, at)
            changed = false
            until = frame.takeIf { it.images.isNotEmpty() && it.duration != Long.MAX_VALUE }
                ?.let { it.pts + it.duration } ?: Long.MAX_VALUE
            images = frame.images.map { image ->
                CaptionBitmap(image.x, image.y,
                    Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888))
            }
        }
    }

    private var planes = emptyMap<CaptionKind, Plane>()
    private val pending = PriorityQueue(compareBy<Pending> { it.at }.thenBy { it.order })
    private var firstPts: Long? = null
    private var firstPosition = 0L
    private var nextOrder = 0L
    private var images = emptyList<CaptionBitmap>()

    fun update(position: Long): List<CaptionBitmap> {
        if (!queue.enabled) return emptyList()
        queue.drain().forEach { sample ->
            val base = firstPts ?: sample.pts90k.also {
                firstPts = it
                firstPosition = position
            }
            val delta = ((sample.pts90k - base + PTS_HALF) and PTS_MASK) - PTS_HALF
            if (pending.size < 4096) pending.add(Pending(firstPosition + delta / 90, nextOrder++, sample))
        }
        var changed = false
        while (pending.peek()?.let { it.at <= position } == true) {
            val (at, _, sample) = pending.remove()
            val plane = planes[sample.kind] ?: Plane(sample.kind == CaptionKind.SUPERIMPOSE).also {
                planes = planes + (sample.kind to it)
            }
            if (plane.handle != 0L) {
                val pesData = ByteArray(sample.data.size + 1)
                pesData[0] = sample.kind.indicator.toByte()
                sample.data.copyInto(pesData, destinationOffset = 1)
                NativeCaption.append(plane.handle, pesData, at)
                plane.changed = true
            }
        }
        planes.values.forEach { plane ->
            val previous = plane.images
            plane.update(position)
            changed = changed || previous !== plane.images
        }
        if (changed) images = CaptionKind.entries.flatMap { planes[it]?.images.orEmpty() }
        return images
    }

    fun reset(enabled: Boolean = queue.enabled) {
        queue.reset(enabled)
        pending.clear()
        firstPts = null
        nextOrder = 0L
        planes.values.forEach { if (it.handle != 0L) NativeCaption.destroy(it.handle) }
        planes = emptyMap()
        images = emptyList()
    }

    private companion object {
        const val PTS_HALF = 1L shl 32
        const val PTS_MASK = (1L shl 33) - 1
    }
}
