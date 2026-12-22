package jp.qko.konomitvviewer

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton

/** Clip controls shown above the recording transport while choosing an interval. */
internal class ClipPanel(
    context: Context,
    private val button: (label: String, primary: Boolean, action: () -> Unit) -> MaterialButton,
    private val position: () -> Long,
    private val duration: () -> Long,
    private val seek: (Long) -> Unit,
    private val export: (ClipRange, share: Boolean) -> Unit,
    private val cancelExport: () -> Unit,
    private val close: () -> Unit,
) : LinearLayout(context) {
    var range: ClipRange? = null
        private set
    private var progress: String? = null

    private val points = LinearLayout(context)
    private val startLabel = pointLabel("始点へ移動") { range?.let { seek(it.startMs) } }
    private val endLabel = pointLabel("終点へ移動") { range?.let { seek(it.endMs) } }
    private val summary = TextView(context).apply {
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(2), dp(8), dp(2))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val closeButton = button("閉じる", false) { close() }
    private val shareButton = button("切り出して共有", true) { range?.takeIf { it.problem == null }?.let { export(it, true) } }
    private val saveButton = button("ギャラリーに保存", false) { range?.takeIf { it.problem == null }?.let { export(it, false) } }
    private val cancelButton = button("中止", false) { cancelExport() }

    init {
        orientation = VERTICAL
        points.addView(pointRow(startLabel, start = true))
        points.addView(pointRow(endLabel, start = false))
        addView(points, LayoutParams(-1, -2))
        addView(summary, LayoutParams(-1, -2))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(closeButton)
            addView(shareButton)
            addView(saveButton)
            addView(cancelButton)
        }, LayoutParams(-1, -2))
        setLandscape(false)
        render()
    }

    val exporting get() = progress != null

    fun open() {
        range = ClipRange.initial(position(), duration())
        render()
    }

    fun setLandscape(landscape: Boolean) {
        points.orientation = if (landscape) HORIZONTAL else VERTICAL
        points.gravity = Gravity.CENTER
    }

    /** Shows export progress, or returns to editing when [text] is null. */
    fun showProgress(text: String?) {
        progress = text
        render()
    }

    private fun update(change: (ClipRange, Long) -> ClipRange) {
        val current = range ?: return
        if (exporting) return
        range = change(current, duration())
        render()
    }

    private fun render() {
        val current = range
        startLabel.text = "始点 ${current?.let { clipTime(it.startMs) } ?: "--:--"}"
        endLabel.text = "終点 ${current?.let { clipTime(it.endMs) } ?: "--:--"}"
        val problem = current?.problem
        summary.text = progress ?: when {
            current == null -> ""
            problem == ClipProblem.ORDER -> problem.message
            problem != null -> "長さ ${clipLength(current.lengthMs)}　${problem.message}"
            else -> "長さ ${clipLength(current.lengthMs)}（上限 2:20）"
        }
        summary.setTextColor(if (progress == null && problem != null) WARNING else Color.WHITE)
        val editable = !exporting
        for (index in 0 until points.childCount) {
            val row = points.getChildAt(index) as LinearLayout
            for (child in 0 until row.childCount) row.getChildAt(child).isEnabled = editable
        }
        shareButton.isVisible = editable
        saveButton.isVisible = editable
        closeButton.isVisible = editable
        cancelButton.isVisible = !editable
        shareButton.isEnabled = problem == null && current != null
        saveButton.isEnabled = shareButton.isEnabled
    }

    private fun pointLabel(description: String, action: () -> Unit) = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 15f
        minWidth = dp(112)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(4), 0)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
        tooltipText = description
    }

    private fun pointRow(label: TextView, start: Boolean) = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        addView(label, LayoutParams(-2, dp(48)))
        fun set(change: (ClipRange, Long) -> ClipRange) = update(change)
        addView(button("−1秒", false) {
            set { r, d -> if (start) r.withStart(r.startMs - CLIP_NUDGE_MS, d) else r.withEnd(r.endMs - CLIP_NUDGE_MS, d) }
        })
        addView(button("+1秒", false) {
            set { r, d -> if (start) r.withStart(r.startMs + CLIP_NUDGE_MS, d) else r.withEnd(r.endMs + CLIP_NUDGE_MS, d) }
        })
        addView(button("現在位置", false) {
            set { r, d -> if (start) r.withStart(position(), d) else r.withEnd(position(), d) }
        }.apply { contentDescription = if (start) "現在位置を始点にする" else "現在位置を終点にする" })
    }

    private fun dp(value: Int) = context.dp(value)

    private companion object {
        const val WARNING = 0xFFFFB74D.toInt()
    }
}
