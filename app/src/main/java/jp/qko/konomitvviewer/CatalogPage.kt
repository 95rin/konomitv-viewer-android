package jp.qko.konomitvviewer

import com.google.android.material.R as MaterialR

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.use
import androidx.core.view.isVisible
import androidx.core.view.doOnNextLayout
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.ensureActive
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import coil.ImageLoader
import coil.dispose
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

internal data class CatalogRow(
    val title: String,
    val subtitle: String?,
    val image: HttpUrl,
    val playback: PlaybackTarget,
    val channel: LiveChannel? = null,
    val program: RecordedProgram? = null,
    val recording: RecordingSortKey? = null,
)

internal class CatalogPage(
    context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    imageLoader: ImageLoader,
    private val api: ApiClient,
    private val paginated: Boolean,
    private val onClick: (PlaybackTarget) -> Unit,
    selectedChannelTab: String? = null,
    extendedClock: () -> Boolean = { false },
    actions: RecordingActions? = null,
    private val fetchRecordings: (suspend (Int, String) -> Result)? = null,
    private val fetch: (suspend (Int) -> Result)? = null,
) : LinearLayout(context) {
    data class Result(val rows: List<CatalogRow>, val hasMore: Boolean, val total: Int = rows.size)

    private val layout = GridLayoutManager(context, 1)
    private val toolbar = actions?.let { RecordingToolbar(context, scope, it, { restartRecordings() }, ::rebindSelection) }
    private fun rebindSelection() = adapter.notifyItemRangeChanged(0, adapter.itemCount)
    private val adapter: CatalogAdapter = CatalogAdapter(api, imageLoader, { target ->
        onClick(if (target is PlaybackTarget.Live) target.copy(channelOrder = adapterChannelOrder()) else target)
    }, ::togglePin, extendedClock, ::moveGridFocus, ::prepareVisibleChannel, toolbar)
    private fun prepareVisibleChannel(index: Int) {
        if (!paginated && index >= 0) api.prepareAdjacentLive(adapterChannelOrder(), index)
    }

    private fun adapterChannelOrder(): List<String> = adapter.currentList.mapNotNull {
        (it.row.playback as? PlaybackTarget.Live)?.channelId
    }

    var selectedChannelTab: String? = selectedChannelTab
        private set
    private var pendingFirstRow = false
    private var updatingTabs = false
    private val channelTabs = TabLayout(context).apply {
        setPadding(context.dp(8), 0, context.dp(8), 0)
        tabMode = TabLayout.MODE_SCROLLABLE
        isFocusable = false
        addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                if (updatingTabs) return
                this@CatalogPage.selectedChannelTab = tab.tag as String
                updateChannelList(resetScroll = true, focusFirst = tab.view.hasFocus() && !isInTouchMode)
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }
    private val rows = mutableListOf<CatalogRow>()
    var bottomNavigationFocus: (() -> View?)? = null
    private var pendingGridPosition = RecyclerView.NO_POSITION
    private val list = RecyclerView(context).apply {
        layoutManager = layout
        adapter = this@CatalogPage.adapter
        addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            updateColumns(right - left - paddingLeft - paddingRight)
        }
    }
    private val refresh = SwipeRefreshLayout(context).apply {
        addView(list, ViewGroup.LayoutParams(-1, -1))
        setOnRefreshListener {
            if (paginated) {
                restartRecordings(clearCache = true)
            } else if (!loading) {
                nextPage = 1
                load()
            }
        }
    }
    private val status = TextView(context).apply {
        setTextAppearance(R.style.TextAppearance_Viewer_Body)
        setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
        gravity = Gravity.CENTER
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val retry = MaterialButton(context).apply {
        text = "再試行"
        setOnClickListener { load() }
    }
    private var job: Job? = null
    private var loading = false
    private var started = false
    private var failed = false
    private var hasMore = false
    private var nextPage = 1
    private var sort = if (paginated) settings.recordingSort else RecordingSort.NEWEST
    private var query = ""
    private val localResults get() = toolbar?.needsAll == true || sort.order == null || query.isNotEmpty()
    private var recordingCache: Result? = null
    private var tiles = paginated && settings.recordingTiles

    private fun recordingControls() = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(12), 0, context.dp(12), 0)
        addView(MaterialButton(context, null, MaterialR.attr.borderlessButtonStyle).apply {
            text = sort.label
            contentDescription = "並べ替え: ${sort.label}"
            setOnClickListener {
                PopupMenu(context, this).apply {
                    RecordingSort.entries.forEach { menu.add(0, it.ordinal, it.ordinal, it.label) }
                    setOnMenuItemClickListener { item ->
                        val selected = RecordingSort.entries[item.itemId]
                        if (selected != sort) {
                            sort = selected
                            settings.recordingSort = sort
                            text = sort.label
                            contentDescription = "並べ替え: ${sort.label}"
                            if (!fetchingAll || !localResults) restartRecordings()
                        }
                        true
                    }
                    show()
                }
            }
        })
        addView(MaterialButton(context, null, MaterialR.attr.borderlessButtonStyle).apply {
            fun updateLabel() {
                text = if (tiles) "タイル" else "リスト"
                contentDescription = "表示切替: $text"
            }
            updateLabel()
            setOnClickListener {
                val first = this@CatalogPage.layout.findFirstVisibleItemPosition()
                tiles = !tiles
                settings.recordingTiles = tiles
                updateLabel()
                adapter.setTiles(tiles)
                updateColumns(list.width)
                if (first >= 0) this@CatalogPage.layout.scrollToPositionWithOffset(first, 0)
            }
        })
        addView(EditText(context).apply {
            hint = "録画を検索"
            textSize = 14f
            setSingleLine()
            allowRemoteExitFromEditor()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            doAfterTextChanged {
                val updated = recordingText(it.toString().trim())
                if (query != updated) {
                    query = updated
                    if (!fetchingAll || !localResults) restartRecordings()
                }
            }
        }, LayoutParams(0, -2, 1f))
    }

    private var fetchingAll = false

    private fun restartRecordings(clearCache: Boolean = false) {
        val cached = if (clearCache) null else recordingCache
        reset(clearCache)
        recordingCache = cached
        load()
    }

    private fun showLocalRecordings(result: Result) {
        val matching = result.rows.filter { row ->
            val data = checkNotNull(row.recording)
            val inFolder = toolbar?.matches(checkNotNull(row.program)) != false
            inFolder && (query.isEmpty() ||
                listOfNotNull(data.title, data.station, data.series, data.serverStation).any { query in recordingText(it) })
        }
        val ordered = sortRecordings(matching, sort) { checkNotNull(it.recording) }
        toolbar?.loaded(ordered.mapNotNull { it.program }, result.total, result.rows.mapNotNull { it.program })
        submitRows(ordered, resetScroll = true)
        val empty = if (ordered.isEmpty()) "該当する録画番組がありません。" else ""
        showStatus(empty)
    }


    init {
        orientation = LinearLayout.VERTICAL
        if (!paginated) {
            list.addOnItemTouchListener(ChannelSwipe(channelTabs))
            addView(channelTabs, LayoutParams(-1, -2))
            updateChannelTabs(preserveSelection = true)
        }
        if (paginated) {
            adapter.setTiles(tiles)
            addView(toolbar, LayoutParams(-1, -2))
            addView(recordingControls(), LayoutParams(-1, -2))
            addView(refresh, LayoutParams(-1, 0, 1f))
        }
        addView(status, LayoutParams(-1, -2))
        addView(retry, LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
        if (!paginated) addView(refresh, LayoutParams(-1, 0, 1f))
        showStatus()
        if (paginated) {
            list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    loadNextIfNearEnd()
                }
            })
        }
        if (!paginated) list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE && isInTouchMode) {
                    prepareVisibleChannel(layout.findFirstVisibleItemPosition())
                }
            }
        })
    }

    fun loadIfNeeded() {
        if (!started) load()
    }

    fun reset(clearFolders: Boolean = true) {
        if (clearFolders) toolbar?.reset() else toolbar?.clearRows()
        job?.cancel()
        job = null
        recordingCache = null
        fetchingAll = false
        loading = false
        started = false
        failed = false
        hasMore = false
        nextPage = 1
        refresh.isRefreshing = false
        refresh.isEnabled = true
        rows.clear()
        if (!paginated) updateChannelTabs(preserveSelection = true)
        submitRows(emptyList())
        showStatus()
    }

    private fun updateColumns(widthPx: Int) {
        if (widthPx <= 0) return
        val widthDp = (widthPx / resources.displayMetrics.density).toInt()
        val columns = when {
            tiles -> recordingTileColumns(widthDp)
            paginated -> recordingColumns(widthDp)
            else -> channelColumns(widthDp)
        }
        if (columns == layout.spanCount) return

        val first = layout.findFirstVisibleItemPosition()
        val offset = layout.findViewByPosition(first)?.let { layout.getDecoratedTop(it) - list.paddingTop }
        layout.spanCount = columns
        adapter.setCompact(columns > 1)
        if (offset != null) layout.scrollToPositionWithOffset(first, offset)
    }

    private fun loadNextIfNearEnd() {
        val last = layout.findLastVisibleItemPosition()
        if (hasMore && !loading && !failed && last >= 0 && last >= adapter.itemCount - 4 * layout.spanCount) {
            load()
        }
    }

    private fun load() {
        if (loading) return
        started = true
        failed = false
        if (settings.baseURL == null) {
            refresh.isRefreshing = false
            showStatus(NOT_CONFIGURED)
            return
        }
        toolbar?.load()
        if (paginated && localResults) {
            val cached = recordingCache
            if (cached != null) {
                showLocalRecordings(cached)
            } else {
                loadAllRecordings()
            }
            return
        }
        loading = true
        refresh.isEnabled = false
        val page = nextPage
        if (page == 1) refresh.isRefreshing = true
        showStatus(if (page > 1) "読み込み中…" else "")
        job = scope.launch {
            try {
                val result = if (paginated) checkNotNull(fetchRecordings)(page, checkNotNull(sort.order))
                    else checkNotNull(fetch)(page)
                ensureActive()
                if (page == 1) {
                    rows.clear()
                }
                rows.addAll(result.rows)
                nextPage++
                hasMore = paginated && result.hasMore
                if (paginated) {
                    toolbar?.loaded(rows.mapNotNull { it.program }, result.total, null)
                    submitRows(rows, resetScroll = page == 1)
                    showStatus(if (rows.isEmpty()) "録画番組がありません。" else "")
                } else {
                    updateChannelTabs()
                    updateChannelList(resetScroll = true)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failed = true
                showStatus(loadFailure(error), canRetry = true)
            } finally {
                if (isActive) {
                    loading = false
                    refresh.isRefreshing = false
                    refresh.isEnabled = true
                }
            }
        }
    }

    private fun loadAllRecordings() {
        loading = true
        fetchingAll = true
        refresh.isRefreshing = true
        showStatus("録画一覧を取得中…")
        job = scope.launch {
            try {
                val fetchPage = checkNotNull(fetchRecordings)
                val collected = linkedMapOf<Int, CatalogRow>()
                var page = 1
                var result: Result
                do {
                    val before = collected.size
                    result = fetchPage(page++, "desc")
                    ensureActive()
                    result.rows.forEach { collected[checkNotNull(it.recording).id] = it }
                    if (result.hasMore && collected.size == before) throw ApiError.InvalidResponse
                    showStatus("録画一覧を取得中… ${collected.size} / ${result.total} 件")
                } while (result.hasMore)
                if (collected.size < result.total) throw ApiError.InvalidResponse
                val cached = Result(collected.values.toList(), false, result.total)
                recordingCache = cached
                showLocalRecordings(cached)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failed = true
                showStatus(loadFailure(error), canRetry = true)
            } finally {
                if (isActive) {
                    loading = false
                    fetchingAll = false
                    refresh.isRefreshing = false
                }
            }
        }
    }

    private fun togglePin(id: String) {
        val pins = settings.pinnedChannelIds
        settings.pinnedChannelIds = if (id in pins) pins - id else pins + id
        updateChannelList()
    }

    private fun updateChannelTabs(preserveSelection: Boolean = false) {
        val types = rows.filter { it.channel?.is_display != false }
            .mapNotNull { it.channel?.type }.toSet()
        val available = channelTabLabels.keys.filter { it == PINNED || it in types }
        val selected = selectedChannelTab?.takeIf { it in available }
            ?: available.firstOrNull { it != PINNED } ?: PINNED
        if (!preserveSelection) selectedChannelTab = selected
        if ((0 until channelTabs.tabCount).map { channelTabs.getTabAt(it)?.tag } == available) return

        updatingTabs = true
        channelTabs.removeAllTabs()
        for (type in available) {
            channelTabs.addTab(channelTabs.newTab().setText(channelTabLabels.getValue(type)).setTag(type), type == selected)
        }
        updatingTabs = false
    }

    private fun updateChannelList(resetScroll: Boolean = false, focusFirst: Boolean = false) {
        val pins = settings.pinnedChannelIds
        val pinnedTab = selectedChannelTab == PINNED
        val selected = rows.filter { row ->
            val channel = row.channel ?: return@filter false
            if (pinnedTab) channel.id in pins
            else channel.is_display != false && channel.type == selectedChannelTab
        }
        submitRows(selected, resetScroll, focusFirst)
        if (!failed && nextPage > 1) {
            showStatus(when {
                selected.isNotEmpty() -> ""
                pinnedTab -> "ピン留めされたチャンネルがありません。"
                else -> "チャンネルがありません。"
            })
        }
    }

    private fun submitRows(selected: List<CatalogRow>, resetScroll: Boolean = false, focusFirst: Boolean = false) {
        val pins = settings.pinnedChannelIds
        adapter.submitList(selected.map { CatalogEntry(it, it.channel?.id in pins) }) {
            if (!paginated && selected.isNotEmpty()) {
                startup("channels_shown")
                (list.context.applicationContext as ViewerApplication).warmCast()
            }
            if (resetScroll) list.scrollToPosition(0)
            if (!paginated) prepareVisibleChannel(layout.findFirstVisibleItemPosition().coerceAtLeast(0))
            if ((focusFirst || pendingFirstRow) && selected.isNotEmpty()) {
                list.doOnNextLayout {
                    val focused = rootView.findFocus()
                    if (focused == null || focused === list || focused.parent === channelTabs.getChildAt(0) ||
                        pendingFirstRow) focusFirstRow()
                }
            }
            if (paginated) list.post { loadNextIfNearEnd() }
        }
    }

    fun focusedRow(): CatalogRow? {
        val focused = list.findFocus() ?: return null
        val holder = list.findContainingViewHolder(focused) ?: return null
        return adapter.currentList.getOrNull(holder.bindingAdapterPosition)?.row
    }

    fun handleRecordingBack(): Boolean = toolbar?.handleBack() == true

    fun showFocusedRecording() {
        val target = focusedRow()?.playback as? PlaybackTarget.Recording ?: return
        onClick(target)
    }

    fun channelById(id: String) = rows.firstOrNull { it.channel?.display_channel_id == id }?.channel

    fun focusFirstRow(): Boolean {
        if (isInTouchMode || !isShown) {
            pendingFirstRow = false
            return false
        }
        val first = list.findViewHolderForAdapterPosition(0)?.itemView
        pendingFirstRow = first == null && (loading || adapter.itemCount > 0)
        if (first == null && adapter.itemCount > 0) {
            list.doOnNextLayout {
                if (pendingFirstRow && !isInTouchMode && isShown) {
                    pendingFirstRow = false
                    list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                }
            }
        }
        return first?.requestFocus() == true
    }

    private fun moveGridFocus(position: Int, key: Int): Boolean {
        if (position == RecyclerView.NO_POSITION) return false
        val current = pendingGridPosition.takeIf { it != RecyclerView.NO_POSITION } ?: position
        val columns = layout.spanCount
        val count = adapter.itemCount
        val destination = when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (current % columns > 0) current - 1 else return true
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (current % columns < columns - 1 && current + 1 < count) {
                current + 1
            } else return true
            KeyEvent.KEYCODE_DPAD_UP -> if (current >= columns) current - columns else return false
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (current / columns < (count - 1) / columns) (current + columns).coerceAtMost(count - 1)
                else {
                    if (hasMore && !failed) loadNextIfNearEnd()
                    else bottomNavigationFocus?.invoke()?.requestFocus()
                    return true
                }
            }
            else -> return false
        }
        if (list.findViewHolderForAdapterPosition(destination)?.itemView?.requestFocus() == true) {
            pendingGridPosition = RecyclerView.NO_POSITION
            return true
        }
        pendingGridPosition = destination
        list.scrollToPosition(destination)
        list.doOnNextLayout {
            if (pendingGridPosition == destination) {
                pendingGridPosition = RecyclerView.NO_POSITION
                if (!isInTouchMode && isShown) {
                    list.findViewHolderForAdapterPosition(destination)?.itemView?.requestFocus()
                }
            }
        }
        return true
    }

    private fun showStatus(message: String = "", canRetry: Boolean = false) {
        status.text = message
        status.isVisible = message.isNotEmpty()
        retry.isVisible = canRetry
    }
}

private const val PINNED = "PINNED"
private val channelTabLabels = linkedMapOf(
    PINNED to "ピン留め", "GR" to "地デジ", "BS" to "BS", "CS" to "CS", "SKY" to "SKY",
    "CATV" to "CATV", "BS4K" to "BS4K",
)

private data class CatalogEntry(val row: CatalogRow, val pinned: Boolean)

private class CatalogAdapter(
    private val api: ApiClient,
    private val imageLoader: ImageLoader,
    private val onClick: (PlaybackTarget) -> Unit,
    private val onTogglePin: (String) -> Unit,
    private val extendedClock: () -> Boolean,
    private val onMoveFocus: (Int, Int) -> Boolean,
    private val onFocusChannel: (Int) -> Unit,
    private val toolbar: RecordingToolbar?,
) : ListAdapter<CatalogEntry, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<CatalogEntry>() {
    override fun areItemsTheSame(old: CatalogEntry, new: CatalogEntry) = old.row.image == new.row.image

    override fun areContentsTheSame(old: CatalogEntry, new: CatalogEntry) = old == new
}) {
    private var compact = false
    private var tiles = false

    fun setTiles(enabled: Boolean) {
        if (tiles == enabled) return
        tiles = enabled
        notifyItemRangeChanged(0, itemCount)
    }

    fun setCompact(enabled: Boolean) {
        if (compact == enabled) return
        compact = enabled
        notifyItemRangeChanged(0, itemCount)
    }

    override fun getItemViewType(position: Int): Int {
        val type = if (getItem(position).row.channel != null) CHANNEL else RECORDING
        return when {
            tiles -> TILE
            compact -> type or COMPACT
            else -> type
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        if (viewType and CHANNEL != 0) ChannelHolder(parent.context, viewType and COMPACT != 0)
        else Holder(parent.context, viewType and COMPACT != 0, viewType == TILE)

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val entry = getItem(position)
        val row = entry.row
        val image = when (holder) {
            is ChannelHolder -> {
                val channel = checkNotNull(row.channel)
                holder.card.bind(channel, entry.pinned, extendedClock()) { onTogglePin(channel.id) }
                holder.card.setOnLongClickListener {
                    onTogglePin(channel.id)
                    true
                }
                holder.card.logo
            }
            is Holder -> {
                row.program?.let { item ->
                    val checked = toolbar?.checked(item)
                    holder.check.isVisible = checked != null
                    holder.check.isChecked = checked == true
                    holder.itemView.setOnLongClickListener { toolbar?.longClick(item); true }
                }
                holder.title.text = row.title
                val channelName = (row.playback as? PlaybackTarget.Recording)?.channelName
                val subtitle = if (!channelName.isNullOrBlank()) {
                    listOfNotNull(channelName, row.subtitle).joinToString(" · ")
                } else {
                    row.subtitle
                }
                holder.subtitle.text = subtitle
                holder.subtitle.isVisible = subtitle != null
                holder.image
            }
            else -> error("Unknown catalog holder")
        }
        image.loadCatalogImage(row.image, api, imageLoader)
        holder.itemView.isFocusable = true
        holder.itemView.setOnClickListener {
            if (toolbar?.selecting == true && row.program != null) toolbar.toggle(row.program)
            else onClick(row.playback)
        }
        holder.itemView.setOnFocusChangeListener { _, focused ->
            if (focused && row.playback is PlaybackTarget.Live) onFocusChannel(holder.bindingAdapterPosition)
        }
        holder.itemView.setOnKeyListener { view, key, event ->
            if (key == KeyEvent.KEYCODE_MENU && view.isLongClickable) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) view.performLongClick()
                true
            } else event.action == KeyEvent.ACTION_DOWN && onMoveFocus(holder.bindingAdapterPosition, key)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        when (holder) {
            is ChannelHolder -> holder.card.logo.dispose()
            is Holder -> holder.image.dispose()
        }
        super.onViewRecycled(holder)
    }

    class ChannelHolder(context: Context, compact: Boolean) : RecyclerView.ViewHolder(ChannelCard(context, compact)) {
        val card = itemView as ChannelCard
    }

    class Holder(context: Context, compact: Boolean, tile: Boolean) : RecyclerView.ViewHolder(LinearLayout(context)) {
        val check = android.widget.CheckBox(context).apply {
            isClickable = false
            isFocusable = false
            isVisible = false
        }
        val image = (if (tile) TileThumbnail(context) else ImageView(context)).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val title = TextView(context).apply { textSize = 16f }
        val subtitle = TextView(context).apply { textSize = 14f }

        init {
            subtitle.setPadding(0, context.dp(2), 0, 0)
            image.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, context.dp(Radius.CONTROL).toFloat())
                }
            }
            image.clipToOutline = true
            val container = itemView as LinearLayout
            if (compact || tile) {
                title.textSize = 14f
                title.setLines(2)
                title.ellipsize = TextUtils.TruncateAt.END
                subtitle.textSize = 12f
                subtitle.maxLines = 2
                subtitle.ellipsize = TextUtils.TruncateAt.END
            }
            container.gravity = Gravity.CENTER_VERTICAL
            val horizontalPadding = context.dp(if (compact) 12 else 16)
            container.setPadding(horizontalPadding, context.dp(12), horizontalPadding, context.dp(12))
            container.isFocusable = true
            context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).use {
                container.setBackgroundResource(it.getResourceId(0, 0))
            }
            container.addView(check)
            if (tile) {
                container.orientation = LinearLayout.VERTICAL
                container.gravity = Gravity.TOP
                container.addView(image, LinearLayout.LayoutParams(-1, -2))
                title.setPadding(0, context.dp(4), 0, 0)
                subtitle.setLines(2)
                container.addView(title, LinearLayout.LayoutParams(-1, -2))
                container.addView(subtitle, LinearLayout.LayoutParams(-1, -2))
            } else {
                container.addView(image, LinearLayout.LayoutParams(context.dp(88), context.dp(50)).apply {
                    marginEnd = context.dp(12)
                })
                container.addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(title)
                    addView(subtitle)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
    }
    private class TileThumbnail(context: Context) : ImageView(context) {
        init {
            context.obtainStyledAttributes(intArrayOf(MaterialR.attr.colorSurfaceVariant)).use {
                setBackgroundColor(it.getColor(0, android.graphics.Color.TRANSPARENT))
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(width, width * 9 / 16)
        }
    }

    private companion object {
        const val RECORDING = 0
        const val CHANNEL = 1
        const val COMPACT = 2
        const val TILE = 4
    }
}

internal fun isCategorySwipe(dx: Float, dy: Float, threshold: Int) =
    abs(dx) >= threshold && abs(dx) > 2 * abs(dy)

internal fun swipeCategory(index: Int, count: Int, dx: Float, dy: Float, threshold: Int): Int? {
    if (index !in 0 until count || !isCategorySwipe(dx, dy, threshold)) return null
    return (index + if (dx < 0) 1 else -1).takeIf { it in 0 until count }
}

internal enum class SwipePhase(val disallowIntercept: Boolean) {
    STOPPED(false), TRACKING(false), LOCKED(true), CONFIRMED(true);

    fun move(dx: Float, dy: Float, slop: Int, threshold: Int, elapsedMs: Long, timeoutMs: Int): SwipePhase {
        if (this == STOPPED || this == CONFIRMED) return this
        if (elapsedMs >= timeoutMs) return STOPPED
        val horizontal = abs(dx)
        val vertical = abs(dy)
        if (vertical >= horizontal && (this == LOCKED || vertical > slop)) return STOPPED
        if (horizontal > slop && horizontal > 2 * vertical) {
            return if (isCategorySwipe(dx, dy, threshold)) CONFIRMED else LOCKED
        }
        return this
    }
}

private class ChannelSwipe(private val tabs: TabLayout) : RecyclerView.SimpleOnItemTouchListener() {
    private var x = 0f
    private var y = 0f
    private var phase = SwipePhase.STOPPED
    private var destination: Int? = null

    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                phase = if (rv.scrollState == RecyclerView.SCROLL_STATE_IDLE) {
                    SwipePhase.TRACKING
                } else SwipePhase.STOPPED
                x = e.x
                y = e.y
                destination = null
            }
            MotionEvent.ACTION_MOVE -> {
                if (phase == SwipePhase.STOPPED) return false
                val dx = e.x - x
                val dy = e.y - y
                val threshold = rv.context.dp(56)
                val next = phase.move(
                    dx, dy, ViewConfiguration.get(rv.context).scaledTouchSlop, threshold,
                    e.eventTime - e.downTime, ViewConfiguration.getLongPressTimeout()
                )
                // Keep SwipeRefreshLayout from taking over before the 56dp threshold.
                if (next.disallowIntercept != phase.disallowIntercept) {
                    rv.parent?.requestDisallowInterceptTouchEvent(next.disallowIntercept)
                }
                phase = next
                if (phase == SwipePhase.CONFIRMED) {
                    // Cancel the card click even when there is no adjacent tab.
                    destination = swipeCategory(tabs.selectedTabPosition, tabs.tabCount, dx, dy, threshold)
                    return true
                }
            }
            else -> {
                if (phase.disallowIntercept) rv.parent?.requestDisallowInterceptTouchEvent(false)
                phase = SwipePhase.STOPPED
            }
        }
        return false
    }

    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> destination = null
            MotionEvent.ACTION_UP -> destination?.let { tabs.getTabAt(it)?.select() }
        }
    }
}
