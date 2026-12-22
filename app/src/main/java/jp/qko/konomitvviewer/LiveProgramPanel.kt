package jp.qko.konomitvviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

internal class LiveProgramPanel(
    context: Context,
    private val target: PlaybackTarget.Live,
    onRecord: () -> Unit,
) : ScrollView(context) {
    private val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(24))
    }
    private val logo = ImageView(context).apply { isVisible = false }
    private val broadcaster = TextView(context).apply { textSize = 16f }
    private val title: TextView
    private val time: TextView
    private val description: TextView
    private val genres: ChipGroup
    private val next: TextView
    private val stats: TextView
    private val record: MaterialButton

    init {
        addView(body)
        body.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(logo, LinearLayout.LayoutParams(context.dp(64), context.dp(36)).apply {
                marginEnd = context.dp(10)
            })
            addView(broadcaster, LinearLayout.LayoutParams(0, -2, 1f))
        })
        title = line(22f, 12, bold = true)
        time = line(14f, 4)
        description = line(14f, 12)
        genres = ChipGroup(context).also { body.addView(it, rowParams(8)) }
        next = line(14f, 16)
        stats = line(14f, 12)
        record = MaterialButton(context).apply {
            setOnClickListener { onRecord() }
        }.also { body.addView(it, rowParams(10)) }
        bind(null)
        showRecording(null, enabled = false)
    }

    fun setLogo(bitmap: Bitmap) {
        logo.setImageBitmap(bitmap)
        logo.isVisible = true
    }

    fun bind(channel: LiveChannel?) {
        val station = listOfNotNull(channelNumberLabel(channel?.channel_number),
            channel?.displayName ?: target.title).joinToString("  ")
        broadcaster.text = station
        val current = channel?.program_present
        title.text = (current?.title ?: target.program.takeIf { channel == null }
            ?: "放送中の番組情報なし").replace("🈑", "［字］").replace("[字]", "［字］")
        time.show(current?.let { programTime(it, includeDuration = true) })
        description.show(current?.description)
        val labels = current?.genres.orEmpty().map {
            listOf(it.major, it.middle).filter(String::isNotBlank).joinToString(" / ")
        }.filter(String::isNotBlank).distinct()
        genres.removeAllViews()
        for (label in labels) {
            genres.addView(Chip(context).apply {
                text = label
                isClickable = false
                isCheckable = false
            })
        }
        genres.isVisible = labels.isNotEmpty()
        next.show(channel?.program_following?.let {
            listOfNotNull("NEXT · ${it.title}", programTime(it, includeDuration = false)).joinToString("\n")
        })
        stats.show(listOfNotNull(
            channel?.jikkyo_force?.takeIf { it >= 0 }?.let { "実況の勢い · $it コメ/分" },
            channel?.viewer_count?.takeIf { it >= 0 }?.let { "視聴数 · $it" },
        ).joinToString(" · "))
    }

    fun showRecording(label: String?, enabled: Boolean) {
        record.text = label
        record.isVisible = label != null
        record.isEnabled = enabled
    }

    private fun line(size: Float, top: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        body.addView(this, rowParams(top))
    }

    private fun rowParams(top: Int) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = context.dp(top)
    }

    private fun TextView.show(value: String?) {
        text = value
        isVisible = !value.isNullOrBlank()
    }
}

internal fun programTime(
    program: LiveProgram,
    includeDuration: Boolean,
    extended: Boolean = false,
): String? {
    val start = parseInstant(program.start_time)?.atZone(broadcastZone) ?: return null
    val end = parseInstant(program.end_time)?.atZone(broadcastZone) ?: return null
    if (end <= start) return null
    val startDate = if (extended && start.hour < 4) start.toLocalDate().minusDays(1) else start.toLocalDate()
    val endDate = if (extended && end.hour < 4) end.toLocalDate().minusDays(1) else end.toLocalDate()
    val startLabel = "${startDate.format(programDate)} ${broadcastTime(program.start_time, extended)}"
    val endClock = broadcastTime(program.end_time, extended)
    val endLabel = if (startDate == endDate) endClock else "${endDate.format(programDate)} $endClock"
    val range = "$startLabel 〜 $endLabel"
    if (!includeDuration) return range
    val seconds = program.duration?.takeIf { it.isFinite() && it > 0 }
        ?: Duration.between(start, end).seconds.toDouble()
    return "$range (${(seconds / 60).roundToLong()}分)"
}

private val programDate = DateTimeFormatter.ofPattern("yyyy/MM/dd (E)", Locale.JAPAN)
