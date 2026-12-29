package jp.qko.konomitvviewer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

internal class PlaybackOverlay(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val region = RectF()
    private val comments = ArrayList<JikkyoComment>()
    private val liveSeen = LinkedHashSet<JikkyoComment>()

    private class DrawInfo(comment: JikkyoComment) {
        val text = comment.text.replace('\n', ' ').take(300)
        val color = runCatching { Color.parseColor(comment.color) }.getOrDefault(Color.WHITE)
        var size = -1f
        var width = 0f
        var query: String? = null
        var highlight = false
    }

    private val drawing = java.util.IdentityHashMap<JikkyoComment, DrawInfo>()

    val videoBounds = RectF()
    var captions = emptyList<CaptionBitmap>()
    var commentTime = 0.0
    var commentsEnabled = false
    var muted = ""
    var highlighted = ""

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setComments(items: List<JikkyoComment>) {
        drawing.clear()
        comments.clear()
        liveSeen.clear()
        comments.addAll(items.filter { it.time.isFinite() && it.text.isNotBlank() }.sortedBy { it.time })
        invalidate()
    }

    fun addLiveComment(comment: JikkyoComment) {
        if (!comment.time.isFinite() || !liveSeen.add(comment)) return
        if (liveSeen.size > 10_000) liveSeen.remove(liveSeen.first())
        val index = lowerBound(comment.time)
        comments.add(index, comment)
        if (comments.size > 10_000) drawing.remove(comments.removeAt(0))
        if (commentsEnabled && commentTime - comment.time in 0.0..TRAVEL) invalidate()
    }

    fun findComments(query: String): List<JikkyoComment> =
        comments.asSequence().filter { query.isNotBlank() && it.text.contains(query, ignoreCase = true) }
            .take(100).toList()

    override fun onDraw(canvas: Canvas) {
        val area = videoBounds
        if (area.isEmpty) return
        canvas.save()
        canvas.clipRect(area)
        canvas.translate(area.left, area.top)
        if (commentsEnabled) drawComments(canvas, area.width(), area.height())
        val sx = area.width() / 960f
        val sy = area.height() / 540f
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        for ((x, y, bitmap) in captions) {
            region.set(x * sx, y * sy, (x + bitmap.width) * sx, (y + bitmap.height) * sy)
            canvas.drawBitmap(bitmap, null, region, paint)
        }
        canvas.restore()
    }

    private fun drawComments(canvas: Canvas, width: Float, height: Float) {
        val laneHeight = (height / 13).coerceAtLeast(20 * resources.displayMetrics.density)
        val lanes = (height / laneHeight).toInt().coerceAtLeast(4) - 2
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = laneHeight / 12
        for (index in lowerBound(commentTime - TRAVEL)..comments.lastIndex) {
            val comment = comments[index]
            val elapsed = commentTime - comment.time
            if (elapsed < 0) break
            if (muted.isNotBlank() && (comment.text.contains(muted, ignoreCase = true) || comment.author == muted)) continue
            if ((comment.type == "top" || comment.type == "bottom") && elapsed >= 4) continue
            paint.textSize = laneHeight * when (comment.size) {
                "big" -> 0.95f
                "small" -> 0.56f
                else -> 0.75f
            }
            val info = drawing.getOrPut(comment) { DrawInfo(comment) }
            val text = info.text
            if (info.size != paint.textSize) {
                info.size = paint.textSize
                info.width = paint.measureText(text)
            }
            if (info.query != highlighted) {
                info.query = highlighted
                info.highlight = highlighted.isNotBlank() && text.contains(highlighted, ignoreCase = true)
            }
            val textWidth = info.width
            val x = when (comment.type) {
                "top", "bottom" -> (width - textWidth) / 2
                else -> width - (width + textWidth) * (elapsed / TRAVEL).toFloat()
            }
            val y = when (comment.type) {
                "top" -> laneHeight
                "bottom" -> height - laneHeight / 3
                else -> (index % lanes + 2) * laneHeight
            }
            paint.style = Paint.Style.STROKE
            paint.color = Color.BLACK
            canvas.drawText(text, x, y, paint)
            paint.style = Paint.Style.FILL
            paint.color = if (info.highlight) Color.YELLOW else info.color
            canvas.drawText(text, x, y, paint)
        }
    }

    private fun lowerBound(time: Double): Int {
        var low = 0
        var high = comments.size
        while (low < high) {
            val mid = (low + high) / 2
            if (comments[mid].time < time) low = mid + 1 else high = mid
        }
        return low
    }

    private companion object {
        const val TRAVEL = 7.0
    }
}
