package jp.qko.konomitvviewer

import com.google.android.material.R as MaterialR

import android.app.DatePickerDialog
import android.view.KeyEvent
import android.view.View
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.TextUtils
import android.view.Gravity
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

internal class TimetablePage(
    private val activity: AppCompatActivity,
    private val viewer: ViewerApplication,
    private val features: ServerFeatureDialogs,
    private val openPlayback: (PlaybackTarget) -> Unit,
) : LinearLayout(activity) {
    private var day = broadcastDay()
    private var selectedType = "GR"
    private var types = emptyList<String>()
    private var channels = emptyList<LiveChannel>()
    private var range: EpgRange? = null
    private var job: Job? = null
    private var visibleKey: EpgKey? = null
    private var shownResponse: EpgResponse? = null
    private var channelsFromCache = false
    private val status = TextView(context)
    private val grid = FrameLayout(context)
    private lateinit var dateButton: MaterialButton
    private lateinit var typeButton: MaterialButton
    private val headers = mutableListOf<Pair<ChannelInfo, LinearLayout>>()
    private val preview = TimetablePreview(context, viewer, ::playInFull,
        { program, channel -> features.program(program, channel, channels) }, ::updateHeaders)
    private val updateNow = object : Runnable {
        override fun run() {
            val channel = preview.channel ?: return
            preview.updateProgram(onAir(channel))
            postDelayed(this, 15_000)
        }
    }
    private data class RemoteCell(val programId: String, val interval: ProgramInterval, val view: View)
    private val remoteColumns = mutableListOf<MutableList<RemoteCell>>()
    private var horizontalAnchor: Int? = null
    private var movingAcrossChannels = false
    private var pendingRemoteEntry = false
    var focusBottomNavigation: (() -> Boolean)? = null
    private var vertical: ScrollView? = null
    private var horizontal: HorizontalScrollView? = null
    private var hourHeight = context.dp(144)
    private var columnWidth = context.dp(148)
    private val hourColumn = context.dp(54)
    private val api get() = viewer.api
    private val cache get() = viewer.epgCache

    init {
        orientation = VERTICAL
        val actions = LinearLayout(context).apply {
            setPadding(context.dp(12), 0, context.dp(12), 0)
        }
        dateButton = actions.compactAction("日付", ::pickDate)
        typeButton = actions.compactAction("地デジ", ::pickType)
        (typeButton.layoutParams as LinearLayout.LayoutParams).marginEnd = context.dp(12)
        actions.compactAction("現在", ::jumpToNow)
        actions.compactAction("番組検索") { features.search(channels) }
        actions.compactAction("録画予約", features::recordingMenu)
        actions.compactAction("更新") { load(force = true) }
        for (index in 0 until actions.childCount) {
            actions.getChildAt(index).setOnKeyListener { _, key, event ->
                key == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN &&
                    focusCurrentProgram()
            }
        }
        addView(context.compactActionScroll(actions))
        addView(preview, LayoutParams(-1, 0))
        addView(status)
        addView(grid, LayoutParams(-1, 0, 1f))
    }

    fun open() {
        if (job?.isActive != true) load(scrollNow = visibleKey == null)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val show = MeasureSpec.getSize(widthMeasureSpec) >= context.dp(700)
        if (preview.isVisible != show) {
            preview.isVisible = show
            if (!show) stopPreview()
            updateHeaders()
        }
        if (show) preview.layoutParams.height = preview.fit(MeasureSpec.getSize(heightMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onDetachedFromWindow() {
        stopPreview()
        super.onDetachedFromWindow()
    }

    fun takePreview(target: PlaybackTarget.Live) = preview.takeFor(target)

    fun stopPreview() {
        removeCallbacks(updateNow)
        preview.stop()
    }

    fun reset() {
        stopPreview()
        headers.clear()
        job?.cancel()
        // The connection (server, access headers or login) changed: nothing cached may be reused.
        cache.clear()
        types = emptyList()
        channels = emptyList()
        channelsFromCache = false
        range = null
        visibleKey = null
        shownResponse = null
        grid.removeAllViews()
        vertical = null
        horizontal = null
    }

    fun displaySettingsChanged() {
        visibleKey = null
        if (isAttachedToWindow) load()
    }

    fun reservationsChanged() {
        cache.clearTimetables()
        visibleKey = null
        if (isAttachedToWindow) load(force = true)
    }

    private fun load(force: Boolean = false, scrollNow: Boolean = false) {
        epgLog("open")
        job?.cancel()
        val base = viewer.settings.baseURL
        if (base == null) {
            status.text = NOT_CONFIGURED
            return
        }
        val server = base.toString()
        job = activity.lifecycleScope.launch {
            var shown = false
            try {
                if (types.isEmpty() && !force) {
                    withContext(Dispatchers.IO) { cache.readChannels(server) }?.let {
                        useChannels(it)
                        channelsFromCache = true
                    }
                }
                if (types.isEmpty() || force) {
                    showLoading()
                    refreshChannels(server)
                }
                val key = currentKey()
                loadWithCache(cache, server, key, force,
                    fetch = {
                        if (!shown) showLoading()
                        if (!shown) epgLog("miss")
                        coroutineScope {
                            val update = if (channelsFromCache) async { refreshChannels(server) } else null
                            val timetable = async {
                                try {
                                    Result.success(api.fetchTimetable(key.day, key.type.takeUnless { it == PINNED }, key.pinned))
                                        .also { epgLog("response") }
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (failure: Exception) {
                                    Result.failure(failure)
                                }
                            }
                            update?.await()
                            timetable.await().getOrThrow()
                        }
                    },
                    show = { response, cached ->
                        if (cached) epgLog("cache_hit")
                        display(key, response, scrollNow && !shown)
                        epgLog("show")
                        shown = true
                    },
                    readCache = { read -> withContext(Dispatchers.IO) { read() } },
                    writeCache = { write -> withContext(Dispatchers.IO) { write() } },
                )
                // A fresh timetable needed no request; still bring a cached channel list up to date.
                if (channelsFromCache) optionalRequest { refreshChannels(server) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                status.text = if (shown) "最新の番組表を取得できませんでした。保存済みの番組表を表示しています。"
                else loadFailure(error)
                status.isVisible = true
            }
        }
    }

    private fun showLoading() {
        status.text = "読み込み中…"
        status.isVisible = true
    }

    private suspend fun refreshChannels(server: String) {
        val fetched = coroutineScope {
            val sync = async { optionalRequest { viewer.sync.refresh() } }
            val request = async { api.fetchChannels().channels }
            sync.await()
            request.await()
        }
        useChannels(fetched)
        channelsFromCache = false
        withContext(Dispatchers.IO) { cache.writeChannels(server, fetched) }
    }

    private fun useChannels(list: List<LiveChannel>) {
        channels = list
        types = list.map { it.type }.distinct()
    }

    private fun currentKey(): EpgKey {
        val pinned = viewer.sync.pinned.filter { id -> channels.any { it.id == id } }
        val available = if (pinned.isEmpty()) types else listOf(PINNED) + types
        if (selectedType !in available) {
            val fallback = available.firstOrNull() ?: "GR"
            if (selectedType != fallback) stopPreview()
            selectedType = fallback
        }
        dateButton.text = "${day.toLocalDate()} ▾"
        typeButton.text = "${label(selectedType)} ▾"
        return EpgKey(day, selectedType, if (selectedType == PINNED) pinned else emptyList())
    }

    private suspend fun display(key: EpgKey, response: EpgResponse, scrollNow: Boolean) {
        range = response.date_range
        if (visibleKey != key || shownResponse != response) {
            val preStart = android.os.SystemClock.uptimeMillis()
            val prepared = prepare(response)
            epgLog("prepare_ms=${android.os.SystemClock.uptimeMillis() - preStart}")
            val oldScroll = (vertical?.scrollY ?: 0).toFloat() / hourHeight
            val oldColumn = (horizontal?.scrollX ?: 0).toFloat() / columnWidth
            val sameType = visibleKey?.type == key.type
            val focusedId = if (!isInTouchMode) remoteColumns.asSequence().flatten()
                .firstOrNull { it.view.isFocused }?.programId else null
            val started = android.os.SystemClock.uptimeMillis()
            android.os.Trace.beginSection("KonomiEpg.render")
            try { render(response, prepared) } finally { android.os.Trace.endSection() }
            epgLog("render_ms=${android.os.SystemClock.uptimeMillis() - started} cells=${remoteColumns.sumOf { it.size }}")
            visibleKey = key
            shownResponse = response
            preview.channel?.let { selected ->
                if (headers.none { it.first.id == selected.id }) stopPreview()
                else preview.updateProgram(onAir(selected))
            }
            vertical?.post {
                if (focusedId != null && !isInTouchMode) {
                    val restored = remoteColumns.asSequence().flatten().firstOrNull { it.programId == focusedId }
                    if (restored?.view?.requestFocus() == true || focusCurrentProgram()) return@post
                }
                if (pendingRemoteEntry && focusCurrentProgram()) return@post
                if (scrollNow) scrollToNow()
                else vertical?.scrollTo(0, (oldScroll * hourHeight).toInt())
                if (sameType) horizontal?.scrollTo((oldColumn * columnWidth).toInt(), 0)
            }
        } else if (scrollNow) scrollToNow()
        status.text = "番組表がありません。"
        status.isVisible = response.channels.isEmpty()
    }

    private fun render(response: EpgResponse, prepared: Prepared) {
        grid.removeAllViews()
        remoteColumns.clear()
        horizontalAnchor = null
        hourHeight = prepared.pixels
        columnWidth = prepared.cellWidth
        val columns = response.channels.flatMap { listOf(it) + it.subchannels.orEmpty() }
        val width = hourColumn + columnWidth * columns.size
        val logoWidth = minOf(context.dp(TIMETABLE_LOGO_WIDTH), columnWidth - context.dp(56))
        val headerHeight = context.dp(86) +
            (context.dp(40) * (resources.configuration.fontScale - 1f).coerceAtLeast(0f)).toInt()
        val ruleWidth = context.dp(1)
        val ruleColor = MaterialColors.getColor(this,
            MaterialR.attr.colorOutline, 0xff79747e.toInt())
        val extended = viewer.sync.extendedClock
        val horizontal = HorizontalScrollView(context).apply { isFillViewport = false }
        val table = LinearLayout(context).apply { orientation = VERTICAL }
        headers.clear()
        val logos = mutableListOf<ImageView>()
        val header = object : LinearLayout(context) {
            private val rule = Paint().apply { color = ruleColor }

            override fun dispatchDraw(canvas: Canvas) {
                super.dispatchDraw(canvas)
                for (i in 0 until childCount) {
                    val right = getChildAt(i).right.toFloat()
                    canvas.drawRect(right - ruleWidth, 0f, right, height.toFloat(), rule)
                }
                canvas.drawRect(0f, (height - ruleWidth).toFloat(), width.toFloat(), height.toFloat(), rule)
            }
        }.apply {
            addView(cell("時刻").apply { textSize = 12f }, LayoutParams(hourColumn, headerHeight))
            columns.forEach { column ->
                val channel = column.channel
                val logo = timetableLogo(context)
                logos += logo
                val label = channelHeader(channel, logo, logoWidth).apply {
                    isFocusable = true
                    setOnClickListener { selectPreview(channel, onAir(channel)) }
                    setOnKeyListener { _, key, event ->
                        event.action == KeyEvent.ACTION_DOWN && when (key) {
                            KeyEvent.KEYCODE_DPAD_UP -> dateButton.requestFocus()
                            KeyEvent.KEYCODE_DPAD_DOWN -> focusColumnAt(columns.indexOf(column), offset(Instant.now()))
                            else -> false
                        }
                    }
                }
                headers += channel to label
                addView(label, LayoutParams(columnWidth, headerHeight))
            }
        }
        // The table creates every column up front. Only request logos that enter the viewport.
        val requested = BooleanArray(logos.size)
        var preparedColumn = -1
        fun loadVisibleLogos() {
            if (horizontal.width == 0 || logos.isEmpty()) return
            val first = ((horizontal.scrollX - hourColumn) / columnWidth).coerceAtLeast(0)
            val last = ((horizontal.scrollX + horizontal.width - 1 - hourColumn) / columnWidth)
                .coerceAtMost(logos.lastIndex)
            if (first != preparedColumn) {
                preparedColumn = first
                prepareVisibleChannel(first)
            }
            for (i in first..last) {
                if (requested[i]) continue
                requested[i] = true
                logos[i].loadTimetableLogo(viewer, columns[i].channel, logoWidth)
            }
        }
        horizontal.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> loadVisibleLogos() }
        horizontal.setOnScrollChangeListener { _, _, _, _, _ -> loadVisibleLogos() }
        updateHeaders()
        val dayHeight = 24 * hourHeight
        val axis = FrameLayout(context)
        val programsWidth = width - hourColumn
        val boundaries = Path()
        val now = offset(Instant.now())
        val programs = object : FrameLayout(context) {
            private val rule = Paint().apply { color = ruleColor }

            override fun dispatchDraw(canvas: Canvas) {
                super.dispatchDraw(canvas)
                rule.color = ruleColor
                canvas.drawPath(boundaries, rule)
                if (now in 0 until dayHeight) {
                    rule.color = 0xCCEF3434.toInt()
                    canvas.drawRect(0f, now.toFloat(), width.toFloat(), (now + context.dp(2)).toFloat(), rule)
                }
            }
        }
        for (hour in 0 until 24) {
            val time = day.plusHours(hour.toLong())
            val label = cell(broadcastTime(time.toOffsetDateTime().toString(), extended)).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setPadding(0, context.dp(4), 0, 0)
            }
            axis.place(label, hourColumn, hourHeight, 0, hour * hourHeight)
            val line = android.view.View(context).apply { setBackgroundColor(0x33777777) }
            programs.place(line, programsWidth, context.dp(1), 0, hour * hourHeight)
        }
        columns.forEachIndexed { index, column ->
            val left = (index * columnWidth).toFloat()
            val right = left + columnWidth
            boundaries.addRect(right - ruleWidth, 0f, right, dayHeight.toFloat(), Path.Direction.CW)
            val entries = prepared.entries[index]
            val remoteCells = mutableListOf<RemoteCell>()
            remoteColumns.add(remoteCells)
            entries.forEachIndexed { position, (program, top, bottom) ->
                val nextTop = entries.getOrNull(position + 1)?.top ?: dayHeight
                // Enforce a minimum only where there is room before the next program.
                val height = maxOf(bottom - top, context.dp(32)).coerceAtMost(nextTop - top)
                if (height > 0) {
                    val cell = programCell(entries[position], column.channel, height)
                    val remoteIndex = remoteCells.size
                    remoteCells.add(RemoteCell(program.id, ProgramInterval(top, bottom), cell))
                    cell.setOnFocusChangeListener { _, focused ->
                        if (focused) {
                            if (!movingAcrossChannels) horizontalAnchor = null
                            revealCell(cell, top, index)
                            prepareVisibleChannel(index)
                        }
                    }
                    cell.setOnKeyListener { _, key, event ->
                        if (key.isRemoteConfirm()) {
                            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                                activateRemoteProgram(program, column.channel)
                            }
                            true
                        } else if (event.action == KeyEvent.ACTION_DOWN) {
                            moveCell(key, index, remoteIndex)
                        } else false
                    }
                    programs.place(cell, columnWidth - context.dp(2), height, index * columnWidth, top)
                    boundaries.addRect(left, top.toFloat(), right - ruleWidth,
                        (top + 1).coerceAtMost(top + height).toFloat(), Path.Direction.CW)
                    if (nextTop > top + height) {
                        boundaries.addRect(left, (top + height - 1).coerceAtLeast(top).toFloat(),
                            right - ruleWidth, (top + height).toFloat(), Path.Direction.CW)
                    }
                }
            }
        }
        boundaries.addRect(0f, 0f, ruleWidth.toFloat(), dayHeight.toFloat(), Path.Direction.CW)
        vertical = ScrollView(context).apply {
            addView(LinearLayout(context).apply {
                addView(axis, LayoutParams(hourColumn, dayHeight))
                addView(programs, LayoutParams(programsWidth, dayHeight))
            }, FrameLayout.LayoutParams(width, dayHeight))
        }
        table.addView(header, LayoutParams(width, headerHeight))
        table.addView(vertical, LayoutParams(width, 0, 1f))
        horizontal.addView(table, FrameLayout.LayoutParams(width, -1))
        grid.addView(horizontal, FrameLayout.LayoutParams(-1, -1))
        this.horizontal = horizontal
    }

    fun focusCurrentProgram(): Boolean {
        if (isInTouchMode || !isShown) return false
        val first = remoteColumns.indexOfFirst { it.isNotEmpty() }
        pendingRemoteEntry = first < 0
        val now = offset(Instant.now())
        if (first < 0 || !focusColumnAt(first, now)) return false
        horizontalAnchor = now
        return true
    }

    private fun focusColumnAt(column: Int, time: Int): Boolean {
        val entries = remoteColumns.getOrNull(column) ?: return false
        val index = closestProgram(entries.map { it.interval }, time) ?: return false
        return entries[index].view.requestFocus()
    }

    private fun moveCell(key: Int, column: Int, index: Int): Boolean {
        val entries = remoteColumns[column]
        return when (key) {
            KeyEvent.KEYCODE_MENU -> dateButton.requestFocus()
            KeyEvent.KEYCODE_DPAD_UP -> entries.getOrNull(index - 1)?.view?.requestFocus()
                ?: headers[column].second.requestFocus()
            KeyEvent.KEYCODE_DPAD_DOWN -> entries.getOrNull(index + 1)?.view?.requestFocus()
                ?: (focusBottomNavigation?.invoke() == true)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val step = if (key == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                val anchor = horizontalAnchor ?: entries[index].interval.let { (it.start + it.end) / 2 }
                movingAcrossChannels = true
                try {
                    val destination = generateSequence(column + step) { it + step }
                        .takeWhile { it in remoteColumns.indices }
                        .firstOrNull { remoteColumns[it].isNotEmpty() }
                    if (destination != null && focusColumnAt(destination, anchor)) horizontalAnchor = anchor
                } finally {
                    movingAcrossChannels = false
                }
                true
            }
            else -> false
        }
    }

    private fun revealCell(cell: View, top: Int, column: Int) {
        val gap = context.dp(4)
        vertical?.let { scroll ->
            val bottom = top + cell.height.coerceAtMost((scroll.height - gap * 2).coerceAtLeast(0))
            when {
                top < scroll.scrollY -> scroll.scrollTo(0, top - gap)
                bottom > scroll.scrollY + scroll.height -> scroll.scrollTo(0, bottom - scroll.height + gap)
            }
        }
        horizontal?.let { scroll ->
            val left = hourColumn + column * columnWidth
            when {
                left < scroll.scrollX -> scroll.scrollTo(left - gap, 0)
                left + columnWidth > scroll.scrollX + scroll.width ->
                    scroll.scrollTo(left + columnWidth - scroll.width + gap, 0)
            }
        }
    }

    private fun playInFull(target: PlaybackTarget) {
        openPlayback(if (target is PlaybackTarget.Live) {
            target.copy(channelOrder = headers.map { it.first.display_channel_id })
        } else target)
    }

    private fun activateRemoteProgram(program: EpgProgram, channel: ChannelInfo) {
        if (day == broadcastDay() && program.isOnAir(Instant.now()) && canPreview()) {
            if (preview.channel?.id == channel.id && preview.hasPlayer) {
                playInFull(PlaybackTarget.Live(channel.display_channel_id, channel.displayName, program.title, program.start_time))
            } else selectPreview(channel, program)
        } else features.program(program, channel, channels)
    }

    private data class ProgramSlot(
        val program: EpgProgram, val top: Int, val bottom: Int, val times: String,
        val background: Int, val dim: Boolean, val description: String,
    )

    private data class Prepared(
        val pixels: Int, val cellWidth: Int, val entries: List<List<ProgramSlot>>,
    )

    private suspend fun prepare(response: EpgResponse): Prepared {
        val settings = viewer.sync.local
        val pixels = context.dp(when (settings.string("timetable_hour_height")) {
            "Wide" -> 180
            "Narrow" -> 120
            else -> 144
        })
        val cellWidth = context.dp(when (settings.string("timetable_channel_width")) {
            "Wide" -> 176
            "Narrow" -> 132
            else -> 148
        })
        val dimShopping = settings["timetable_dim_shopping_programs"] == null || settings.flag("timetable_dim_shopping_programs")
        val columns = response.channels.flatMap { listOf(it) + it.subchannels.orEmpty() }
        val origin = day.toInstant()
        val extended = viewer.sync.extendedClock
        val surface = MaterialColors.getColor(this,
            MaterialR.attr.colorSurfaceVariant, 0xffeeeeee.toInt())
        val reserved = MaterialColors.getColor(this,
            MaterialR.attr.colorSecondaryContainer, surface)
        return withContext(Dispatchers.Default) {
            fun position(at: Instant) = (Duration.between(origin, at).seconds * pixels / 3600)
                .toInt().coerceIn(0, pixels * 24)
            val entries = columns.map { column ->
                column.programs.mapNotNull { program ->
                    val start = parseInstant(program.start_time) ?: return@mapNotNull null
                    val end = parseInstant(program.end_time) ?: return@mapNotNull null
                    val top = position(start)
                    val bottom = position(end)
                    if (bottom <= top) return@mapNotNull null
                    val times = "${broadcastTime(start, extended)}〜${broadcastTime(end, extended)}"
                    val genre = timetableGenreColor(program.genres?.firstOrNull()?.major.orEmpty(), settings)
                    val background = when {
                        program.reservation != null -> reserved
                        genre != "White" -> ColorUtils.blendARGB(surface, timetableGenreColors.getValue(genre).tint, 0.24f)
                        else -> surface
                    }
                    val dim = dimShopping && program.genres.orEmpty().any { it.middle == "ショッピング・通販" }
                    ProgramSlot(program, top, bottom, times, background, dim,
                        "${column.channel.displayName} $times ${program.title}")
                }.sortedBy { it.top }
            }
            Prepared(pixels, cellWidth, entries)
        }
    }

    private fun programCell(slot: ProgramSlot, channel: ChannelInfo, height: Int): LinearLayout {
        val program = slot.program
        val times = slot.times
        val time = programText(times, 10f).apply { maxLines = 1 }
        val title = programText(program.title, 13f)
        return LinearLayout(context).apply {
            orientation = VERTICAL
            clipChildren = true
            val inset = context.dp(2)
            setPadding(context.dp(6), inset, context.dp(6), inset)
            val available = height - paddingTop - paddingBottom
            val textWidth = columnWidth - context.dp(2) - paddingLeft - paddingRight
            val widthSpec = MeasureSpec.makeMeasureSpec(textWidth, MeasureSpec.EXACTLY)
            val heightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            time.measure(widthSpec, heightSpec)
            title.measure(widthSpec, heightSpec)
            // Fallback fonts (including Japanese) can make lines taller than TextView.lineHeight.
            val titleLayout = title.layout
            val firstLineHeight = titleLayout.getLineBottom(0)
            val timeHeight = time.measuredHeight
            val showTime = timeHeight <= available &&
                (timeHeight + firstLineHeight <= available || firstLineHeight > available)
            if (showTime) addView(time, LayoutParams(-1, -2))
            val titleHeight = available - if (showTime) timeHeight else 0
            val titleLines = (0 until titleLayout.lineCount)
                .takeWhile { titleLayout.getLineBottom(it) <= titleHeight }.size
            if (titleLines > 0) {
                title.maxLines = titleLines
                addView(title, LayoutParams(-1, -2))
            }
            setBackgroundColor(slot.background)
            if (slot.dim) alpha = 0.65f
            isFocusable = true
            contentDescription = slot.description
            setOnClickListener {
                if (day == broadcastDay() && program.isOnAir(Instant.now()) && canPreview()) {
                    selectPreview(channel, program)
                } else {
                    features.program(program, channel, channels)
                }
            }
        }
    }

    private fun programText(value: String, size: Float) = TextView(context).apply {
        text = value
        textSize = size
        gravity = Gravity.TOP or Gravity.START
        includeFontPadding = false
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun offset(at: Instant): Int =
        (Duration.between(day.toInstant(), at).seconds * hourHeight / 3600).toInt()

    private fun jumpToNow() {
        val today = broadcastDay()
        if (day == today && visibleKey?.day == today) {
            scrollToNow()
        } else {
            stopPreview()
            day = today
            load(scrollNow = true)
        }
    }

    private fun scrollToNow() {
        vertical?.smoothScrollTo(0, (offset(Instant.now()) - context.dp(32)).coerceAtLeast(0))
    }

    private fun pickDate() {
        val date = day.toLocalDate()
        val earliest = range?.earliest?.let(::parseInstant)?.let(::broadcastDay)
        val latest = range?.latest?.let(::parseInstant)?.let(::broadcastDay)
        val hasRange = earliest != null && latest != null && earliest <= latest
        if (!isInTouchMode) {
            val first = if (hasRange) checkNotNull(earliest).toLocalDate() else date.minusDays(7)
            val last = if (hasRange) checkNotNull(latest).toLocalDate() else date.plusDays(7)
            val dates = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.toList()
            MaterialAlertDialogBuilder(context).setTitle("日付")
                .setSingleChoiceItems(dates.map { it.toString() }.toTypedArray(), dates.indexOf(date)) { dialog, index ->
                    dialog.dismiss()
                    selectDate(dates[index])
                }
                .setNegativeButton("キャンセル", null)
                .show().window?.showRemoteFocus()
            return
        }
        DatePickerDialog(context, { _, year, month, dayOfMonth ->
            selectDate(LocalDate.of(year, month + 1, dayOfMonth))
        }, date.year, date.monthValue - 1, date.dayOfMonth).apply {
            if (hasRange) {
                val systemZone = java.time.ZoneId.systemDefault()
                datePicker.minDate = checkNotNull(earliest).toLocalDate().atStartOfDay(systemZone).toInstant().toEpochMilli()
                datePicker.maxDate = checkNotNull(latest).toLocalDate().atStartOfDay(systemZone).toInstant().toEpochMilli()
            }
        }.show()
    }

    private fun selectDate(date: LocalDate) {
        val picked = date.atTime(4, 0).atZone(broadcastZone)
        if (picked != day) stopPreview()
        day = picked
        load(scrollNow = day == broadcastDay())
    }

    private fun pickType() {
        val options = if (viewer.sync.pinned.any { id -> channels.any { it.id == id } }) listOf(PINNED) + types else types
        if (options.isEmpty()) return
        MaterialAlertDialogBuilder(context).setTitle("放送種別")
            .setItems(options.map(::label).toTypedArray()) { _, index ->
                if (selectedType != options[index]) stopPreview()
                selectedType = options[index]
                load(scrollNow = day == broadcastDay())
            }.show().window?.showRemoteFocus()
    }

    private fun label(type: String) = when (type) {
        PINNED -> "ピン留め"
        "GR" -> "地デジ"
        else -> type
    }

    private fun canPreview() = preview.isVisible && visibleKey?.day == day && visibleKey?.type == selectedType

    private fun prepareVisibleChannel(index: Int) =
        viewer.api.prepareAdjacentLive(headers.map { it.first.display_channel_id }, index)

    private fun selectPreview(channel: ChannelInfo, program: EpgProgram?) {
        if (!canPreview()) return
        prepareVisibleChannel(headers.indexOfFirst { it.first.id == channel.id })
        preview.start(channel, program)
        removeCallbacks(updateNow)
        postDelayed(updateNow, 15_000)
    }

    private fun updateHeaders() {
        if (preview.channel == null) removeCallbacks(updateNow)
        headers.forEach { (channel, label) ->
            label.isClickable = preview.isVisible
            label.isFocusable = preview.isVisible
            label.isSelected = preview.channel?.id == channel.id
            label.setBackgroundColor(if (label.isSelected) MaterialColors.getColor(label,
                MaterialR.attr.colorPrimaryContainer, 0)
                else android.graphics.Color.TRANSPARENT)
        }
    }

    private fun onAir(channel: ChannelInfo): EpgProgram? {
        val now = Instant.now()
        val columns = shownResponse?.channels.orEmpty().flatMap { listOf(it) + it.subchannels.orEmpty() }
        val scheduled = columns.firstOrNull { it.channel.id == channel.id }?.programs
            ?.firstOrNull { it.isOnAir(now) }
        if (scheduled != null) return scheduled
        val live = channels.firstOrNull { it.id == channel.id } ?: return null
        return sequenceOf(live.program_present, live.program_following).filterNotNull().map {
            EpgProgram(it.id.orEmpty(), it.title, it.start_time, it.end_time, it.channel_id,
                it.description, genres = it.genres, network_id = it.network_id, service_id = it.service_id)
        }.firstOrNull { it.isOnAir(now) }
    }

    private fun EpgProgram.isOnAir(now: Instant): Boolean {
        val start = parseInstant(start_time) ?: return false
        val end = parseInstant(end_time) ?: return false
        return now >= start && now < end
    }

    private fun channelHeader(channel: ChannelInfo, logo: ImageView, logoWidth: Int) = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.START or Gravity.TOP
        setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(4))
        contentDescription = listOfNotNull(channel.channelNumberLabel(), channel.displayName).joinToString(" ")
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        addView(LinearLayout(context).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(logo, LayoutParams(logoWidth, context.dp(TIMETABLE_LOGO_HEIGHT)))
            channel.channelNumberLabel()?.let { number ->
                addView(TextView(context).apply {
                    text = number
                    textSize = 14f
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    maxLines = 1
                    androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                        this, 8, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                }, LayoutParams(0, context.dp(TIMETABLE_LOGO_HEIGHT), 1f).apply { marginStart = context.dp(4) })
            }
        }, LayoutParams(-1, -2))
        addView(cell(channel.displayName).apply {
            textSize = 13f
            gravity = Gravity.START
            maxLines = 2
            setPadding(0, 0, 0, 0)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(-1, -2).apply { topMargin = context.dp(2) })
    }

    private fun cell(value: String) = TextView(context).apply {
        text = value
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(context.dp(4), 0, context.dp(4), 0)
    }

    private fun FrameLayout.place(view: android.view.View, width: Int, height: Int, x: Int, y: Int) {
        addView(view, FrameLayout.LayoutParams(width, height).apply {
            leftMargin = x
            topMargin = y
        })
    }

    private companion object { const val PINNED = "Pinned" }
}
