package jp.qko.konomitvviewer

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec

internal class CaptionQueue {
    @Volatile var enabled = true
        private set
    @Volatile var generation = 0
        private set
    private val samples = ArrayDeque<CaptionSample>()
    private val loggedKinds = mutableSetOf<CaptionKind>()

    @Synchronized
    fun reset(enabled: Boolean = this.enabled) {
        this.enabled = enabled
        generation++
        samples.clear()
        loggedKinds.clear()
    }

    @Synchronized
    fun offer(sample: CaptionSample, generation: Int) {
        if (!enabled || generation != this.generation) return
        if (samples.size == 4096) samples.removeFirst()
        samples.addLast(sample)
        if (sample.kind !in loggedKinds) {
            loggedKinds.add(sample.kind)
            android.util.Log.d("AribCaption", "TS sample ${sample.kind} PTS=${sample.pts90k}")
        }
    }

    @Synchronized
    fun drain(): List<CaptionSample> = samples.toList().also { samples.clear() }
}

@OptIn(UnstableApi::class)
internal class TeeDataSource(private val upstream: DataSource, private val queue: CaptionQueue) :
    DataSource by upstream {
    private var extractor: CaptionExtractor? = null
    private var generation = -1

    override fun open(dataSpec: DataSpec): Long {
        val length = upstream.open(dataSpec)
        generation = -1
        extractor = null
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val currentGeneration = queue.generation
        val count = upstream.read(buffer, offset, length)
        if (!queue.enabled) return count
        if (generation != currentGeneration) {
            generation = currentGeneration
            extractor = CaptionExtractor { queue.offer(it, currentGeneration) }
        }
        if (count > 0) extractor?.feed(buffer, offset, count)
        if (count == C.RESULT_END_OF_INPUT) extractor?.finish()
        return count
    }

    override fun close() {
        extractor = null
        upstream.close()
    }
}
