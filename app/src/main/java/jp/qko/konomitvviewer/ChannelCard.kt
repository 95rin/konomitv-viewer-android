package jp.qko.konomitvviewer

import com.google.android.material.R as MaterialR

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.text.Normalizer
import java.time.Instant

internal class ChannelCard(context: Context, private val compact: Boolean = false) : MaterialCardView(context) {
    private val primary = MaterialColors.getColor(this, MaterialR.attr.colorPrimary)
    private val badgeColor = MaterialColors.getColor(this, MaterialR.attr.colorPrimaryContainer)
    private val badgeTextColor = MaterialColors.getColor(this, MaterialR.attr.colorOnPrimaryContainer)

    val logo = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val station = label(16f, 2)
    private val pin = MaterialButton(context, null, MaterialR.attr.borderlessButtonStyle).apply {
        minimumWidth = 0
        minWidth = 0
        iconSize = context.dp(20)
        insetTop = 0
        insetBottom = 0
        iconPadding = 0
        gravity = Gravity.CENTER
        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        setPadding(0, 0, 0, 0)
    }
    private val force = stat(R.drawable.ic_chat)
    private val viewers = stat(R.drawable.ic_visibility)
    private val stats = LinearLayout(context).apply {
        addView(force)
        addView(viewers, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(12) })
    }
    private val title = label(if (compact) 15f else 18f, if (compact) 2 else 3, bold = true)
    private val time = label(if (compact) 12f else 13f)
    private val description = label(if (compact) 12f else 14f, if (compact) 2 else 3)
    private val next = label(14f, 3)
    private val nextTime = label(if (compact) 12f else 13f)
    private val progress = LinearProgressIndicator(context).apply {
        max = 1000
        trackThickness = context.dp(3)
        trackCornerRadius = context.dp(2)
        setIndicatorColor(primary)
        contentDescription = "現在の番組の進行状況"
    }
    private var start: Instant? = null
    private var end: Instant? = null
    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
            postDelayed(this, 15_000)
        }
    }

    init {
        if (compact) {
            title.minLines = 2
            description.minLines = 2
        }
        layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
            val horizontal = context.dp(if (compact) 6 else 12)
            val vertical = context.dp(6)
            setMargins(horizontal, vertical, horizontal, vertical)
        }
        radius = context.dp(12).toFloat()
        cardElevation = 0f
        strokeWidth = context.dp(1)
        strokeColor = MaterialColors.getColor(this, MaterialR.attr.colorOutlineVariant)
        isFocusable = true
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val horizontal = context.dp(if (compact) 12 else 16)
            setPadding(horizontal, context.dp(if (compact) 8 else 12), horizontal,
                context.dp(if (compact) 12 else 16))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(logo, LinearLayout.LayoutParams(context.dp(if (compact) 48 else 64), context.dp(if (compact) 27 else 36)).apply {
                    marginEnd = context.dp(if (compact) 6 else 10)
                })
                addView(station, LinearLayout.LayoutParams(0, -2, 1f))
                addView(pin, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
            })
            addView(stats)
            addLine(title, if (compact) 4 else 8)
            addLine(time, if (compact) 2 else 4)
            addLine(description, if (compact) 4 else 8)
            addLine(next, if (compact) 8 else 12)
            addLine(nextTime, if (compact) 2 else 4)
            addLine(progress, if (compact) 8 else 12)
        }
        addView(body)
    }

    fun bind(channel: LiveChannel, pinned: Boolean, extendedClock: Boolean, onPin: () -> Unit) {
        val stationName = listOfNotNull(channelNumberLabel(channel.channel_number), channel.displayName)
        station.text = stationName.joinToString("  ")
        pin.setIconResource(if (pinned) R.drawable.ic_pin_filled else R.drawable.ic_pin_outline)
        pin.contentDescription = if (pinned) "${channel.displayName}のピン留めを解除" else "${channel.displayName}をピン留め"
        pin.setOnClickListener { onPin() }
        pin.isFocusable = false

        force.show(channel.jikkyo_force?.takeIf { it >= 0 }?.let { "$it コメ/分" })
        viewers.show(channel.viewer_count?.takeIf { it >= 0 }?.let { "視聴 $it" })
        stats.isVisible = force.isVisible || viewers.isVisible
        (viewers.layoutParams as LinearLayout.LayoutParams).marginStart = if (force.isVisible) context.dp(12) else 0

        val current = channel.program_present
        val following = channel.program_following
        title.text = decoratedTitle(current?.title ?: "放送中の番組情報なし")
        time.show(current?.let { programTime(it, includeDuration = true, extended = extendedClock) })
        description.show(current?.description, reserveSpace = compact)
        next.show(following?.let { android.text.SpannableStringBuilder("NEXT\n").apply {
            setSpan(android.text.style.AbsoluteSizeSpan(12, true), 0, 4, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }.append(decoratedTitle(it.title)) })
        nextTime.show(following?.let { programTime(it, includeDuration = false, extended = extendedClock) })
        start = current?.let { parseInstant(it.start_time) }
        end = current?.let { parseInstant(it.end_time) }
        progress.isVisible = time.isVisible
        updateProgress()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    private fun updateProgress() {
        val startMillis = start?.toEpochMilli() ?: return
        val endMillis = end?.toEpochMilli() ?: return
        if (endMillis <= startMillis) return
        val fraction = (System.currentTimeMillis() - startMillis).toDouble() / (endMillis - startMillis)
        progress.progress = (fraction.coerceIn(0.0, 1.0) * progress.max).toInt()
    }

    private fun decoratedTitle(value: String): CharSequence {
        val title = SpannableStringBuilder()
        var position = 0
        for (match in broadcastMark.findAll(value)) {
            val token = match.value
            val label = when (token.first()) {
                '[', '［', '【', '(', '（' -> token.substring(1, token.length - 1)
                else -> Normalizer.normalize(token, Normalizer.Form.NFKC).trim('(', ')', '〔', '〕')
            }
            if (label !in marks) continue
            title.append(value, position, match.range.first)
            val badgeStart = title.length
            title.append(" ").append(label).append(" ")
            title.setSpan(BackgroundColorSpan(badgeColor), badgeStart, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            title.setSpan(ForegroundColorSpan(badgeTextColor), badgeStart, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            position = match.range.last + 1
        }
        return title.append(value, position, value.length)
    }

    private fun label(size: Float, lines: Int = Int.MAX_VALUE, bold: Boolean = false) = TextView(context).apply {
        textSize = size
        if (compact) includeFontPadding = false
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun stat(icon: Int) = label(12f).apply {
        compoundDrawablePadding = context.dp(4)
        val drawable = checkNotNull(context.getDrawable(icon)).mutate()
        drawable.setTint(primary)
        drawable.setBounds(0, 0, context.dp(14), context.dp(14))
        setCompoundDrawablesRelative(drawable, null, null, null)
    }

    private fun TextView.show(value: CharSequence?, reserveSpace: Boolean = false) {
        text = value
        visibility = when {
            !value.isNullOrBlank() -> View.VISIBLE
            reserveSpace -> View.INVISIBLE
            else -> View.GONE
        }
    }

    private fun LinearLayout.addLine(view: View, top: Int) {
        addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(top) })
    }

    private companion object {
        val marks = ("新 終 再 交 映 手 声 多 副 字 文 CC OP 二 S B SS 無 無料 " +
            "C S1 S2 S3 MV 双 デ D N W P H HV SD 天 解 料 前 後初 生 販 吹 PPV " +
            "演 移 他 収 ・ 英 韓 中 字/日 字/日英 3D 2ndScr 2K 4K 8K 5.1 7.1 22.2 " +
            "60P 120P d HC HDR Hi-Res Lossless SHV UHD VOD 配 初").split(' ').toSet()
        val broadcastMark = Regex("""\[[^\[\]\s]{1,8}]|［[^［］\s]{1,8}］|【[^【】\s]{1,8}】|\((?:二|字|再)\)|（(?:二|字|再)）|[\x{1F200}-\x{1F251}]""")
    }
}
