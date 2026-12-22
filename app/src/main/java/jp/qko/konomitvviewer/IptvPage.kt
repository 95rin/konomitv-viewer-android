package jp.qko.konomitvviewer

import android.content.Context
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.isVisible
import coil.load
import com.google.android.material.card.MaterialCardView
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class IptvPage(
    context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
) : LinearLayout(context) {
    private val tabs = TabLayout(context).apply { tabMode = TabLayout.MODE_SCROLLABLE }
    private val message = TextView(context).apply { gravity = Gravity.CENTER }
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = ScrollView(context).apply { addView(rows) }
    private var groups = emptyMap<String, List<IptvChannel>>()
    private var source: String? = null
    private var loading: Job? = null

    private val notice = TextView(context).apply { gravity = Gravity.CENTER }
    private val direct = android.widget.Button(context).apply { text = "番組表を直接取得（約13 MB）" }
    private var server = "" to ""
    private var guide: IptvGuide? = null
    private val updates = mutableListOf<() -> Unit>()
    private lateinit var stop: android.widget.Button
    private val routes = android.widget.RadioGroup(context).apply { orientation = HORIZONTAL }
    private val routeButtons = IptvRoute.entries.associateWith { route ->
        android.widget.RadioButton(context).apply {
            id = android.view.View.generateViewId()
            text = if (route == IptvRoute.DIRECT) "直" else "中継"
            setOnClickListener {
                settings.iptvRoute = route
                if (settings.iptvPlayback == IptvRoutePolicy.Playback.UNCONFIGURED) {
                    android.widget.Toast.makeText(context, "サーバー未設定", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            routes.addView(this)
        }
    }
    private val dialogs = IptvDialogs(context, scope)

    init {
        orientation = VERTICAL
        val header = LinearLayout(context)
        header.addView(tabs, LayoutParams(0, -2, 1f))
        header.compactAction("更新") { reload(settings.iptvUrl) }
        addView(header, LayoutParams(-1, -2))
        val actions = LinearLayout(context)
        actions.addView(routes)
        actions.compactAction("IPTV録画") { dialogs.files() }
        actions.compactAction("録画予約") { dialogs.reservations() }
        stop = actions.compactAction("録画中") { dialogs.stop() }
        scope.launch {
            IptvRecordingService.active.collect {
                stop.isVisible = settings.iptvRecTarget == "local" && it.isNotEmpty()
                stop.text = "● 録画中 ${it.size} · 停止"
            }
        }
        addView(context.compactActionScroll(actions))
        addView(notice)
        addView(direct)
        direct.isVisible = false
        addView(message, LayoutParams(-1, 0, 1f))
        addView(scroll, LayoutParams(-1, 0, 1f))
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                showChannels(groups.getValue(tab.tag as String))
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    fun open() {
        routes.check(routeButtons.getValue(settings.iptvRoute).id)
        stop.isVisible = settings.iptvRecTarget == "local" && IptvRecordingService.active.value.isNotEmpty()
        val url = settings.iptvUrl
        if (server != (settings.iptvServerUrl to settings.iptvServerToken) || url != source || (groups.isEmpty() && loading?.isActive != true)) reload(url)
    }

    private fun reload(url: String) {
        loading?.cancel()
        server = settings.iptvServerUrl to settings.iptvServerToken
        notice.text = ""
        direct.isVisible = false
        guide = null
        updates.clear()
        source = url
        groups = emptyMap()
        tabs.removeAllTabs()
        rows.removeAllViews()
        scroll.isVisible = false
        message.isVisible = true
        if (url.isBlank()) {
            message.text = "マイページで M3U プレイリスト URL を設定してください。"
            return
        }
        message.text = "読み込み中…"
        loading = scope.launch {
            val playlist = try {
                withContext(Dispatchers.IO) { IptvPlaylist.fetch(url) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message.text = "プレイリストを読み込めませんでした。URL と接続を確認してください。"
                return@launch
            }
            groups = playlist.groups
            if (groups.isEmpty()) {
                message.text = "表示できるチャンネルがありません。"
                return@launch
            }
            message.isVisible = false
            scroll.isVisible = true
            groups.keys.forEach { group ->
                tabs.addTab(tabs.newTab().setTag(group).setText(group.substringBefore(" | ")))
            }
            val feed = playlist.guide ?: return@launch
            val cache = GuideCache(context.cacheDir, feed)
            guide = withContext(Dispatchers.IO) { cache.read() }
            val (base, token) = server
            val configured = base.isNotBlank() && token.isNotBlank()
            var busy = false
            fun status(error: String = "") {
                val date = if (configured && guide != null)
                    "最終更新 " + java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.JAPAN)
                        .format(java.util.Date(cache.updated)) else ""
                notice.text = listOf(error, if (cache.stale) "古い番組表です" else "", date)
                    .filter { it.isNotEmpty() }.joinToString("  ")
                direct.isVisible = configured && guide == null && error.isNotEmpty()
            }
            suspend fun fetch(manual: Boolean) {
                if (busy) return
                busy = true
                direct.isVisible = false
                if (guide == null) notice.text = "番組表を取得中…"
                val result = withContext(Dispatchers.IO) {
                    runCatching { cache.refresh(base, token, manual) }
                }
                result.getOrNull()?.let { guide = it }
                status(if (configured && result.isFailure) result.exceptionOrNull()?.message
                    ?.takeIf { it in listOf(401, 404, 503).map(::guideError) } ?: guideError(0) else "")
                busy = false
                updates.forEach { it() }
            }
            direct.setOnClickListener { launch { fetch(true) } }
            status()
            var retryAfter = 0L
            while (true) {
                updates.forEach { it() }
                val now = System.currentTimeMillis()
                if (!busy && now >= retryAfter &&
                    now - maxOf(cache.checked, guide?.fetched ?: 0L) !in 0L until IptvGuide.TTL) {
                    fetch(false)
                    retryAfter = System.currentTimeMillis() + if (configured) 300_000 else 900_000
                }
                delay(60_000 - System.currentTimeMillis() % 60_000)
            }
        }
    }

    private fun showChannels(channels: List<IptvChannel>) {
        rows.removeAllViews()
        updates.clear()
        scroll.scrollTo(0, 0)
        for (channel in channels) {
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(16), 0, context.dp(16), 0)
                channel.logo?.let { addView(ImageView(context).apply { load(it) }, context.dp(64), context.dp(40)) }
                val info = LinearLayout(context).apply { orientation = VERTICAL }
                info.setPadding(context.dp(12), context.dp(6), 0, context.dp(6))
                info.addView(TextView(context).apply {
                    text = channel.name
                    textSize = 16f
                    maxLines = 2
                })
                val summary = TextView(context).apply { textSize = 13f }
                info.addView(summary)
                addView(info, LayoutParams(0, -2, 1f))
                val button = compactAction("番組表") {
                    dialogs.guide(channel, guide?.programmes?.get(channel.id).orEmpty())
                }
                updates.add {
                    val list = guide?.programmes?.get(channel.id).orEmpty()
                    val now = System.currentTimeMillis()
                    val current = list.firstOrNull { now in it.start until it.end }
                    val next = list.firstOrNull { it.start > now }
                    button.isVisible = list.isNotEmpty()
                    summary.text = listOfNotNull(
                        current?.let { "${it.range()}  ${it.title}" },
                        next?.let { "次  ${it.title}" }
                    ).joinToString("\n")
                    summary.isVisible = summary.text.isNotEmpty()
                }
                updates.last().invoke()
            }
            val card = MaterialCardView(context).apply {
                isFocusable = true
                isClickable = true
                row.minimumHeight = context.dp(64)
                addView(row, -1, -2)
                setOnClickListener {
                    val now = System.currentTimeMillis()
                    val list = guide?.programmes?.get(channel.id).orEmpty()
                    dialogs.play(channel, list.firstOrNull { now in it.start until it.end },
                        list.firstOrNull { it.start > now })
                }
            }
            rows.addView(card, LayoutParams(-1, -2).apply {
                setMargins(context.dp(12), context.dp(4), context.dp(12), context.dp(4))
            })
        }
    }
}
