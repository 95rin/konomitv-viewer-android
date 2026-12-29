package jp.qko.konomitvviewer

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.lang.ref.WeakReference
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

class MainActivity : AppCompatActivity() {
    private lateinit var content: FrameLayout
    private lateinit var navigation: BottomNavigationView
    private lateinit var settingsPage: SettingsPage
    private lateinit var iptv: IptvPage
    private lateinit var channels: CatalogPage
    private lateinit var recordings: CatalogPage
    private lateinit var timetable: TimetablePage
    private lateinit var updates: AppUpdate
    private data class TabVisit(val tab: Int, val focus: WeakReference<View>? = null)
    private val history = mutableListOf<TabVisit>()
    private var lastContentFocus: WeakReference<View>? = null
    private var currentTab = TV
    private lateinit var miniPlayer: MiniPlayer
    private var miniShown = false
    private val miniListener: () -> Unit = { updateMiniPlayer() }

    private var firstBackAt: Long? = null
    private var exitHint: Toast? = null

    private fun resetExitHint() {
        firstBackAt = null
        exitHint?.cancel()
        exitHint = null
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) resetExitHint()
    }

    private fun handleRootBack() {
        if (currentTab == RECORDINGS && recordings.handleRecordingBack()) {
            resetExitHint()
            return
        }
        if (history.isNotEmpty()) {
            val previous = history.removeAt(history.lastIndex)
            // Checking the menu item bypasses the forward navigation listener.
            navigation.menu.findItem(previous.tab).isChecked = true
            showTab(previous.tab, previous.focus?.get())
            return
        }
        val now = SystemClock.elapsedRealtime()
        val first = firstBackAt
        resetExitHint()
        if (first == null || now - first > 2_000L) {
            firstBackAt = now
            exitHint = Toast.makeText(this, "もう一度戻るを押すと終了確認を表示します", Toast.LENGTH_SHORT)
            exitHint?.show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("終了しますか？")
            .setMessage("KonomiTV Viewerを終了します")
            .setPositiveButton("終了する") { _, _ -> finishAndRemoveTask() }
            .setNegativeButton("キャンセル", null)
            .showWithRemoteFocus()
            .setCanceledOnTouchOutside(true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) { handleRootBack() }
        startup("oncreate")
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT))

        val viewer = application as ViewerApplication
        val settings = viewer.settings
        val api = viewer.api
        updates = AppUpdate(this, api.httpClient, savedInstanceState?.getBoolean("updatePermissionPending") == true)
        val images = viewer.catalogImages
        channels = CatalogPage(this, lifecycleScope, settings, images, api, false, ::openPlayback,
            selectedChannelTab = savedInstanceState?.getString("channelTab"),
            extendedClock = { viewer.sync.extendedClock },
        ) {
            val rows = viewer.fetchCatalog().sortedWith(
                compareBy(
                    { it.channel_number?.substringBefore('-')?.toIntOrNull() ?: Int.MAX_VALUE },
                    { it.channel_number?.substringAfter('-', "0")?.toIntOrNull() ?: Int.MAX_VALUE },
                )
            ).map { channel ->
                val current = channel.program_present
                CatalogRow(
                    channel = channel,
                    title = channel.displayName,
                    subtitle = null,
                    image = api.channelLogoUrl(channel.display_channel_id),
                    playback = PlaybackTarget.Live(channel.display_channel_id, channel.displayName, current?.title, current?.start_time),
                )
            }
            CatalogPage.Result(rows, false)
        }
        val features = ServerFeatureDialogs(this, viewer, ::openPlayback, {
            recordings.reset()
            if (currentTab == RECORDINGS) recordings.loadIfNeeded()
        }, { timetable.reservationsChanged() }, { timetable.displaySettingsChanged() })
        timetable = TimetablePage(this, viewer, features, ::openPlayback)
        recordings = CatalogPage(this, lifecycleScope, settings, images, api, true, { target ->
            if (target is PlaybackTarget.Recording) features.recording(target)
        }, actions = features.recordingActions, fetchRecordings = { page, order ->
            val result = api.fetchVideos(page, order)
            val rows = result.recorded_programs.map {
                CatalogRow(it.title, recordingMetadata(it), api.thumbnailUrl(it.id),
                    PlaybackTarget.Recording(it.id, it.title, it.channel?.displayName),
                    program = it, recording = RecordingSortKey(it.id, it.title, it.channel?.displayName,
                        recordingStart(it.start_time), it.duration, it.series_title, it.channel?.name))
            }
            CatalogPage.Result(rows, rows.isNotEmpty() && page.toLong() * PAGE_SIZE < result.total, result.total)
        })
        settingsPage = SettingsPage(this, lifecycleScope, settings, api, viewer.sync, features, { updates.check(manual = true) }) {
            viewer.clearChannels()
            PlaybackSessions.stop()
            PlaybackSessions.cancelPreviewTransfer()
            api.resetConnections()
            timetable.reset()
            channels.reset()
            recordings.reset()
            when (currentTab) {
                TIMETABLE -> timetable.open()
                TV -> channels.loadIfNeeded()
                RECORDINGS -> recordings.loadIfNeeded()
            }
        }
        iptv = IptvPage(this, lifecycleScope, settings)
        content = FrameLayout(this)
        navigation = BottomNavigationView(this).apply {
            menu.add(0, TV, 0, "テレビ").setIcon(R.drawable.ic_nav_tv)
            menu.add(0, TIMETABLE, 1, "番組表").setIcon(R.drawable.ic_nav_calendar)
            menu.add(0, RECORDINGS, 2, "録画").setIcon(R.drawable.ic_nav_library)
            menu.add(0, MY_PAGE, 4, "マイページ").setIcon(R.drawable.ic_nav_person)
            menu.add(0, IPTV, 3, "IPTV").setIcon(R.drawable.ic_nav_iptv)
            setOnItemSelectedListener {
                if (it.itemId != currentTab) {
                    history.add(TabVisit(currentTab, lastContentFocus))
                    showTab(it.itemId)
                }
                true
            }
        }
        channels.bottomNavigationFocus = { navigation.findViewById(TV) }
        recordings.bottomNavigationFocus = { navigation.findViewById(RECORDINGS) }
        timetable.focusBottomNavigation = { navigation.findViewById<View>(TIMETABLE)?.requestFocus() == true }
        miniPlayer = MiniPlayer(this, ::expandPlayback) { PlaybackSessions.stop() }.apply { isVisible = false }
        // The mini player floats over the page area only, so it never covers the bottom tabs.
        val contentHost = FrameLayout(this).apply {
            addView(content, FrameLayout.LayoutParams(-1, -1))
            addView(miniPlayer, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.END).apply {
                setMargins(dp(12), dp(12), dp(12), dp(12))
            })
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(contentHost, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(navigation, LinearLayout.LayoutParams(-1, -2))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val padding = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(padding.left, padding.top, padding.right, padding.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        window.showRemoteFocus()
        root.viewTreeObserver.addOnTouchModeChangeListener { inTouchMode ->
            if (!inTouchMode && hasWindowFocus() && !miniShown) {
                when (currentTab) {
                    TV -> channels.focusFirstRow()
                    TIMETABLE -> timetable.focusCurrentProgram()
                }
            }
        }
        val restoredTab = savedInstanceState?.getInt("tab", TV)
            ?: if (intent.getBooleanExtra(SHOW_RECORDINGS, false)) RECORDINGS else TV
        // Remember the page control even when the user moves down to the navigation bar.
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, focused ->
            if (focused != null && content.findFocus() === focused) {
                lastContentFocus = WeakReference(focused)
            }
        }
        savedInstanceState?.getIntArray("tabHistory")?.forEach { history.add(TabVisit(it)) }
        navigation.menu.findItem(restoredTab).isChecked = true
        showTab(restoredTab)
        if (savedInstanceState == null) updates.check(manual = false)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        if (key != KeyEvent.KEYCODE_GUIDE && key != KeyEvent.KEYCODE_TV_INPUT &&
            !(key == KeyEvent.KEYCODE_INFO && (currentTab == TV || currentTab == RECORDINGS))
        ) return super.dispatchKeyEvent(event)

        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (key) {
                KeyEvent.KEYCODE_GUIDE -> navigation.selectedItemId = TIMETABLE
                KeyEvent.KEYCODE_TV_INPUT -> navigation.selectedItemId = IPTV
                KeyEvent.KEYCODE_INFO -> if (currentTab == TV) showLiveInfo()
                    else recordings.showFocusedRecording()
            }
        }
        return true
    }

    private fun showLiveInfo() {
        val live = (PlaybackSessions.target as? PlaybackTarget.Live)?.takeIf { PlaybackSessions.active }
            ?: (channels.focusedRow()?.playback as? PlaybackTarget.Live) ?: return
        val recent = (application as ViewerApplication).recentChannels(live.channelId)
        val channel = recent?.firstOrNull { it.display_channel_id == live.channelId }
            ?: channels.channelById(live.channelId)
        val panel = LiveProgramPanel(this, live) {}.apply { bind(channel) }
        AlertDialog.Builder(this)
            .setView(panel)
            .setPositiveButton("閉じる", null)
            .setOnKeyListener { dialog, key, event ->
                if (key != KeyEvent.KEYCODE_INFO) return@setOnKeyListener false
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) dialog.dismiss()
                true
            }
            .showWithRemoteFocus()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(SHOW_RECORDINGS, false) && currentTab != RECORDINGS) {
            navigation.selectedItemId = RECORDINGS
        }
    }

    override fun onStart() {
        super.onStart()
        if (PlaybackSessions.reservationsChanged) {
            PlaybackSessions.reservationsChanged = false
            timetable.reservationsChanged()
        }
        PlaybackSessions.addListener(miniListener)
        updateMiniPlayer()
    }

    override fun onStop() {
        timetable.stopPreview()
        PlaybackSessions.removeListener(miniListener)
        miniShown = false
        miniPlayer.unbind()
        super.onStop()
    }

    private fun updateMiniPlayer() {
        val sessions = PlaybackSessions
        // The full player and the PiP window own the video surface while they are visible.
        val show = sessions.active && !sessions.inPictureInPicture && !sessions.hostStarted
        if (show) {
            miniPlayer.bind(sessions.player, sessions.failure, retake = !miniShown)
        } else if (miniShown) {
            miniPlayer.unbind()
        }
        val appeared = show && !miniShown
        miniShown = show
        miniPlayer.isVisible = show
        if (appeared && !miniPlayer.isInTouchMode) miniPlayer.requestFocus()
    }

    private fun expandPlayback() {
        PlaybackSessions.expandIntent(this)?.let(::startActivity)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", currentTab)
        outState.putIntArray("tabHistory", history.map { it.tab }.toIntArray())
        outState.putString("channelTab", channels.selectedChannelTab)
        outState.putBoolean("updatePermissionPending", updates.permissionPending)
        super.onSaveInstanceState(outState)
    }

    private fun showTab(tab: Int, restore: View? = null) {
        if (tab != currentTab) resetExitHint()
        if (currentTab != tab && (currentTab == MY_PAGE || currentTab == RECORDINGS)) {
            currentFocus?.let {
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
                it.clearFocus()
            }
        }
        if (currentTab == RECORDINGS && tab != RECORDINGS) recordings.reset()
        currentTab = tab
        val page = when (tab) {
            MY_PAGE -> settingsPage
            IPTV -> iptv.also { it.open() }
            TIMETABLE -> timetable.also { it.open() }
            RECORDINGS -> recordings.also { it.loadIfNeeded() }
            else -> channels.also { it.loadIfNeeded() }
        }
        lastContentFocus = null
        display(page)
        page.post {
            if (page.isInTouchMode || page.parent != content) return@post
            // Recording rows are recycled after reset and may now represent another item.
            if (page !== recordings && restore != null && restore.isShown &&
                restore.isAttachedToWindow && restore.requestFocus()) return@post
            when (page) {
                channels -> channels.focusFirstRow()
                recordings -> recordings.focusFirstRow()
                timetable -> timetable.focusCurrentProgram()
                else -> page.requestFocus()
            }
        }
    }

    private fun openPlayback(target: PlaybackTarget) {
        val launch = PlaybackActivity.intent(this, target)
        val preview = (target as? PlaybackTarget.Live)?.let(timetable::takePreview)
        timetable.stopPreview()
        if (PlaybackSessions.active && target.sameContent(PlaybackSessions.target)) {
            preview?.release()
            expandPlayback()
        } else {
            if (preview != null) PlaybackSessions.offerPreview(launch, preview)
            startActivity(launch)
        }
    }

    private fun display(view: View) {
        if (view.parent == content) return
        content.removeAllViews()
        content.addView(view, FrameLayout.LayoutParams(-1, -1))
    }

    private fun recordingMetadata(program: RecordedProgram): String {
        val video = program.recorded_video
        val extended = (application as ViewerApplication).sync.extendedClock
        val start = if (extended) broadcastTime(video.recording_start_time ?: program.start_time, true, true)
            else formatDate(video.recording_start_time) ?: formatDate(program.start_time)
        val end = if (extended) broadcastTime(video.recording_end_time ?: program.end_time, true)
            else formatDate(video.recording_end_time, timeFormat) ?: formatDate(program.end_time, timeFormat)
        val date = if (start != null && end != null) "$start 〜 $end" else start ?: program.start_time
        val minutes = (video.duration / 60 * 100).roundToLong() / 100.0
        return "$date (${minutes.toBigDecimal().stripTrailingZeros().toPlainString()}分)"
    }

    private fun formatDate(value: String?, format: DateTimeFormatter = dateFormat): String? =
        value?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).format(format) }.getOrNull() }

    companion object {
        internal const val SHOW_RECORDINGS = "show_recordings"
        private const val TV = 1
        private const val RECORDINGS = 2
        private const val MY_PAGE = 3
        private const val TIMETABLE = 4
        private const val IPTV = 5
        private const val PAGE_SIZE = 30
        private val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd (E) HH:mm", Locale.JAPAN)
        private val timeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.JAPAN)
    }
}
