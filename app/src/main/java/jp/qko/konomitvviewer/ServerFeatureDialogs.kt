package jp.qko.konomitvviewer

import com.google.android.material.R as MaterialR

import android.app.Dialog
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

internal class ServerFeatureDialogs(
    private val activity: AppCompatActivity,
    private val viewer: ViewerApplication,
    private val playback: (PlaybackTarget) -> Unit,
    private val recordingsChanged: () -> Unit,
    private val reservationsChanged: () -> Unit,
    private val displaySettingsChanged: () -> Unit,
) {
    private val api get() = viewer.api
    private val settings get() = viewer.settings
    private val sync get() = viewer.sync
    private val scope get() = activity.lifecycleScope
    val recordingActions = RecordingActions(activity, api, FolderClient(settings, api), recordingsChanged)
    private val syncRequired = "ログインして「設定をデバイス間で同期する」を有効にしてください。"

    fun program(item: EpgProgram, channel: ChannelInfo?, channels: List<LiveChannel>) {
        val id = item.reservation?.id
        if (id != null) {
            reservation(id)
            return
        }
        screen(item.title) {
            val live = channels.find { it.id == (channel?.id ?: item.channel_id) }
            val station = channel?.displayName ?: live?.displayName
            programText(item, station)
            val now = Instant.now()
            val start = parseInstant(item.start_time)
            val end = parseInstant(item.end_time)
            if (live != null && live.is_watchable != false && start != null && end != null && now >= start && now < end) {
                action("視聴") { close(); playback(PlaybackTarget.Live(live.display_channel_id, live.displayName, item.title, item.start_time)) }
            }
            if (end != null && end > now && backendIsEdcb()) {
                action("録画予約を追加") {
                    showRecordingPresetDialog(activity, viewer, "録画予約を追加", listOfNotNull(item.title, station).joinToString("\n"), "予約する") { preset ->
                        runOperation("録画予約の追加") {
                            api.addReservation(item.id, preset.record_settings)
                            reservationsChanged()
                            notice("録画予約を追加しました。")
                            close()
                        }
                    }
                }
                action("シリーズ予約") {
                    series(item.title, null, item.network_id ?: live?.network_id,
                        item.service_id ?: live?.service_id, channel?.transport_stream_id ?: live?.transport_stream_id) { close() }
                }
            }
        }
    }

    fun search(channels: List<LiveChannel>) {
        val input = EditText(activity).apply {
            hint = "キーワード"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val form = column().apply { addView(input) }
        MaterialAlertDialogBuilder(activity).setTitle("番組検索").setView(form)
            .setNegativeButton("キャンセル", null)
            .setPositiveButton("検索") { _, _ ->
                val keyword = input.text.toString().trim()
                if (keyword.isEmpty()) return@setPositiveButton
                screen("検索結果") {
                    val results = api.searchPrograms(ProgramSearch(keyword))
                    if (results.isEmpty()) line("該当する番組はありません。")
                    results.forEach { item ->
                        val channel = channels.find { it.id == item.channel_id }
                        action("${item.title}\n${times(item)}${channel?.let { " / ${it.displayName}" }.orEmpty()}") {
                            program(item, channel?.let { ChannelInfo(it.id, it.display_channel_id, it.name,
                                transport_stream_id = it.transport_stream_id) }, channels)
                        }
                    }
                }
            }.showWithRemoteFocus()
    }

    fun recordingMenu() = screen("録画予約") {
        if (!backendIsEdcb()) {
            line("録画予約機能は EDCB バックエンド選択時のみ利用できます。")
            return@screen
        }
        action("予約一覧", ::reservations)
        action("キーワード自動予約条件", ::conditions)
        action("録画設定プリセット", ::presets)
    }

    private fun reservations() = screen("予約一覧") {
        val items = api.fetchReservations().sortedBy { parseInstant(it.program.start_time) }
        if (items.isEmpty()) line("録画予約はありません。")
        items.forEach { item ->
            action("${item.program.title}\n${times(item.program)} / ${item.channel.displayName}\n${item.status}") {
                reservation(item.id) { reload() }
            }
        }
    }

    private fun reservation(id: Int, changed: () -> Unit = {}) = screen("録画予約の詳細") {
        val item = api.fetchReservation(id)
        programText(item.program, item.channel.displayName)
        line(item.status)
        line(item.record_settings.summary())
        val now = Instant.now()
        val start = parseInstant(item.program.start_time)
        val end = parseInstant(item.program.end_time)
        if (start != null && end != null && now >= start && now < end) {
            action("視聴") {
                close()
                playback(PlaybackTarget.Live(item.channel.display_channel_id, item.channel.displayName, item.program.title, item.program.start_time))
            }
        }
        if (item.scheduled_recording_file_name.isNotBlank()) line(item.scheduled_recording_file_name)
        if (item.comment.isNotBlank()) line(item.comment)
        if (!item.is_recording_in_progress) {
            if (item.comment.contains("EPG自動予約")) {
                action(if (item.record_settings.is_enabled) "予約を無効にする" else "予約を有効にする") {
                    runOperation("録画予約の更新") {
                        api.updateReservation(id, item.record_settings.copy(is_enabled = !item.record_settings.is_enabled))
                        reservationsChanged()
                        changed()
                        reload()
                    }
                }
            }
            action("シリーズ予約") {
                series(item.program.title, null, item.program.network_id, item.program.service_id,
                    item.channel.transport_stream_id) {}
            }
        }
        action("予約を削除") {
            confirm("録画予約を削除しますか？", item.program.title, "削除") {
                runOperation("録画予約の削除") {
                    api.deleteReservation(id)
                    reservationsChanged()
                    close()
                    changed()
                }
            }
        }
    }

    private fun presets() = screen("録画設定プリセット") {
        val items = api.fetchPresets()
        if (items.isEmpty()) line("プリセットはありません。")
        items.forEach {
            line("${it.name}${if (it.id == 0) "（既定）" else ""}\n${it.record_settings.summary()}")
        }
    }

    private fun conditions() = screen("キーワード自動予約条件") conditionsList@{
        val items = api.fetchConditions()
        if (items.isEmpty()) line("キーワード自動予約条件はありません。")
        items.forEach { item ->
            val search = item.program_search_condition
            action("${search.keyword}\n${item.reservation_count} 件の予約 / ${if (search.is_enabled) "有効" else "無効"}") {
                screen("キーワード自動予約条件の詳細") {
                    line(search.keyword)
                    line(item.record_settings.summary())
                    action("条件を削除") {
                        confirm("自動予約条件を削除しますか？", "この条件で作成済みの予約は残ります。", "削除") {
                            runOperation("キーワード自動予約条件の削除") {
                                api.deleteCondition(item.id)
                                close()
                                this@conditionsList.reload()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun choosePreset(title: String, description: String, submit: suspend (RecordSettings) -> Unit) =
        screen(title) {
            line(description)
            val presets = optionalRequest { api.fetchPresets() }.orEmpty()
            val default = presets.firstOrNull { it.id == 0 } ?: Preset(0, "既定", RecordSettings())
            (listOf(default) + presets.filter { it.id != 0 }).forEach { preset ->
                action("${preset.name}\n${preset.record_settings.summary()}") {
                    confirm(title, "$description\n\n${preset.record_settings.summary()}", "予約する") {
                        runOperation(title) {
                            submit(preset.record_settings)
                            close()
                        }
                    }
                }
            }
        }

    private fun series(title: String, seriesTitle: String?, nid: Int?, sid: Int?, tsid: Int?, done: () -> Unit) {
        val keyword = seriesTitle?.takeIf { it.isNotBlank() }.orEmpty().ifEmpty { title }
            .replace(Regex("\\[[^\\]]*\\]|#\\s*\\d+|第\\s*\\d+\\s*[話回]"), "")
            .replace(Regex("\\s+"), " ").trim().ifEmpty { title }
        val service = if (nid != null && sid != null) ServiceRange(nid, tsid ?: 0, sid) else null
        choosePreset("シリーズ予約", "キーワード「$keyword」") { preset ->
            val duplicates = optionalRequest { api.fetchConditions() }.orEmpty()
            if (duplicates.any {
                    val search = it.program_search_condition
                    val old = search.service_ranges?.firstOrNull()
                    search.keyword == keyword && old?.network_id == service?.network_id && old?.service_id == service?.service_id
                }) throw ApiError.Message("同じキーワードとチャンネルの条件が既にあります。")
            api.addCondition(ProgramSearch(keyword, service?.let(::listOf)), preset)
            reservationsChanged()
            done()
            notice("シリーズ予約を追加しました。")
        }
    }

    fun recording(target: PlaybackTarget.Recording, favoriteChanged: () -> Unit = {}) = screen(target.title) {
        // Preserve access to playback even when a supplemental request fails.
        var playbackTarget = target
        action("再生") { close(); playback(playbackTarget) }
        val item = optionalRequest { api.fetchVideo(target.programId) }
        item?.channel?.displayName?.let { playbackTarget = target.copy(channelName = it) }
        if (item != null) {
            line("${broadcastTime(item.start_time, sync.extendedClock, true)} 〜 ${broadcastTime(item.end_time, sync.extendedClock)}")
            item.channel?.displayName?.let(::line)
            item.description?.takeIf { it.isNotBlank() }?.let(::line)
            item.detail.orEmpty().forEach { (label, text) -> line("$label\n$text") }
        }
        val id = target.programId
        if (sync.enabled) {
            val current = optionalRequest { sync.refresh() } ?: sync.local
            val favorite = id in sync.mylistIds(current)
            action(if (favorite) "マイリストから削除" else "マイリストに追加") {
                runOperation("マイリストの更新") {
                    sync.setFavorite(id, !favorite)
                    favoriteChanged()
                    reload()
                }
            }
        }
        if (item == null) return@screen
        if (item.recorded_video.status != "Recording") {
            action("CM 検出・カット") { commercials(item) }
        }
        action("削除") { recordingActions.delete(listOf(item), ::close) }
        val move = action("フォルダへ移動") {}.apply { isEnabled = false }
        val folder = line("フォルダを確認中…")
        cmFolderLookup(item, move, folder)
        if (item.recorded_video.status != "Recording" && optionalRequest { api.fetchBackend() } == "EDCB") {
            action("シリーズ予約") {
                series(item.title, item.series_title, item.network_id, item.service_id, item.channel?.transport_stream_id) {}
            }
        }
        if ((!settings.protectionEnabled && !settings.trashEnabled) || !isAdmin()) return@screen
        val state = if (settings.protectionEnabled) optionalRequest { api.protection(id) } else null
        if (state != null && state.enabled != false) {
            val protected = state.is_protected == true
            action(if (protected) "保護を解除" else "録画を保護") {
                runOperation("保護状態の変更") { api.setProtection(id, state, !protected); reload() }
            }
        }
        if (settings.trashEnabled && state?.is_protected != true &&
            item.is_protected != true && item.recorded_video.status != "Recording") {
            action("ゴミ箱に移動") {
                confirm("ゴミ箱に移動しますか？", item.title, "移動") {
                    runOperation("ゴミ箱への移動") { api.moveToTrash(id); recordingsChanged(); close() }
                }
            }
        }
    }

    fun mylist() = collection("マイリスト", false)
    fun history() = collection("視聴履歴", true)

    private enum class MylistOrder(val label: String, val api: String) {
        AddedDesc("追加が新しい順", "ids"),
        AddedAsc("追加が古い順", "ids"),
        RecordedDesc("録画が新しい順", "desc"),
        RecordedAsc("録画が古い順", "asc"),
    }

    private fun collection(title: String, history: Boolean) {
        var order = MylistOrder.AddedDesc
        screen(title) {
            if (!sync.enabled) {
                line(syncRequired)
                return@screen
            }
            if (!history) {
                action(order.label) {
                    val options = MylistOrder.entries
                    MaterialAlertDialogBuilder(activity).setTitle("マイリストの並び順")
                        .setSingleChoiceItems(options.map { it.label }.toTypedArray(), order.ordinal) { dialog, index ->
                            order = options[index]
                            dialog.dismiss()
                            reload()
                        }.showWithRemoteFocus()
                }
            }
            val remote = sync.refresh()
            val ids = if (history) sync.historyIds(remote) else sync.mylistIds(remote).let {
                if (order == MylistOrder.AddedAsc) it.reversed() else it
            }
            if (ids.isEmpty()) {
                line("$title は空です。")
                return@screen
            }
            suspend fun appendPage(page: Int) {
                val result = api.fetchVideos(page, order.api, ids)
                result.recorded_programs.forEach { item ->
                    action(item.title) {
                        val target = PlaybackTarget.Recording(item.id, item.title, item.channel?.displayName)
                        if (history) {
                            MaterialAlertDialogBuilder(activity).setTitle(item.title)
                                .setItems(arrayOf("録画の詳細", "視聴履歴から削除")) { _, index ->
                                    if (index == 0) recording(target)
                                    else confirm("視聴履歴から削除しますか？", item.title, "削除") {
                                        runOperation("視聴履歴の削除") { sync.removeHistory(item.id); reload() }
                                    }
                                }.showWithRemoteFocus()
                        } else recording(target) { reload() }
                    }
                }
                if (result.recorded_programs.isEmpty()) line("表示できる録画がありません。")
                if (result.recorded_programs.isNotEmpty() && page * 30L < result.total) {
                    lateinit var more: MaterialButton
                    more = action("さらに表示") {
                        runOperation(title + "の取得") {
                            appendPage(page + 1)
                            body.removeView(more)
                        }
                    }
                }
            }
            appendPage(1)
        }
    }

    fun trash() = screen("ゴミ箱") {
        if (!settings.trashEnabled || !settings.isLoggedIn) {
            line("ゴミ箱を使用するには機能を有効にしてログインしてください。")
            return@screen
        }
        val response = api.fetchTrash()
        val admin = isAdmin()
        line("保存期間 ${response.retention_days} 日")
        if (response.items.isEmpty()) line("ゴミ箱は空です。")
        response.items.forEach { item ->
            val description = "${item.program.title}\n完全削除予定 ${broadcastTime(item.purge_at, date = true)}"
            if (admin) action(description) { trashActions(item) { reload() } } else line(description)
        }
    }

    private fun trashActions(item: TrashItem, changed: () -> Unit) = screen(item.program.title) {
        line("完全削除予定 ${broadcastTime(item.purge_at, date = true)}")
        val id = item.program.id
        action("復元") {
            confirm("録画を復元しますか？", item.program.title, "復元") {
                runOperation("ゴミ箱からの復元") {
                    api.restoreTrash(id)
                    recordingsChanged()
                    close()
                    changed()
                }
            }
        }
        action("完全に削除") {
            runOperation("削除対象の確認") {
                val preview = optionalRequest { api.deletePreview(id) }
                    ?: throw ApiError.Message("管理元と削除対象を確認できないため、削除を中止しました。")
                val plan = preview.plan?.takeIf { preview.enabled }
                if (plan != null && plan.video_id != id) throw ApiError.InvalidResponse
                val source = plan?.let { "\n管理元 EPGStation / 録画 ID ${it.epgstation_id}\n${it.title}" }.orEmpty()
                confirm("本当に完全に削除しますか？",
                    "${item.program.title}$source\n元に戻すことはできません。", "完全に削除") {
                    runOperation("録画の完全削除") {
                        val pending = api.deleteVideo(id, preview.confirmation_token)
                        recordingsChanged()
                        close()
                        changed()
                        if (pending) notice("完全に削除しました。Jellyfin の一覧更新はバックグラウンドで再試行しています。")
                    }
                }
            }
        }
    }

    fun syncedSettings() = screen("同期する設定", requiresServer = false) {
        val data = optionalRequest { sync.refresh() } ?: sync.local
        val extended = data.flag("use_28hour_clock")
        action("28 時間表記  ${if (extended) "オン" else "オフ"}") {
            runOperation("時刻表示設定の更新") {
                sync.change("use_28hour_clock", JsonPrimitive(!extended))
                displaySettingsChanged()
                recordingsChanged()
                reload()
            }
        }
        val original = data.flag("show_original_broadcast_time_during_playback")
        action("再生中に放送時刻を表示  ${if (original) "オン" else "オフ"}") {
            runOperation("放送時刻設定の更新") {
                sync.change("show_original_broadcast_time_during_playback", JsonPrimitive(!original))
                reload()
            }
        }
        val max = data.id("video_watched_history_max_count") ?: 50
        action("視聴履歴の保持件数  $max 件") {
            val options = listOf(10, 20, 30, 50, 100, 200)
            MaterialAlertDialogBuilder(activity).setTitle("視聴履歴の保持件数")
                .setItems(options.map { "$it 件" }.toTypedArray()) { _, index ->
                    runOperation("視聴履歴設定の更新") {
                        sync.change("video_watched_history_max_count", JsonPrimitive(options[index]))
                        reload()
                    }
                }.showWithRemoteFocus()
        }
    }

    fun timetableSettings() = screen("番組表の表示設定", requiresServer = false) {
        val data = optionalRequest { sync.refresh() } ?: sync.local
        fun size(title: String, key: String) {
            val names = linkedMapOf("Narrow" to "狭め", "Normal" to "標準", "Wide" to "広め")
            action("$title  ${names[data.string(key)] ?: "標準"}") {
                MaterialAlertDialogBuilder(activity).setTitle(title)
                    .setItems(names.values.toTypedArray()) { _, index ->
                        runOperation("番組表の表示設定の更新") {
                            sync.change(key, JsonPrimitive(names.keys.elementAt(index)))
                            displaySettingsChanged()
                            reload()
                        }
                    }.showWithRemoteFocus()
            }
        }
        size("チャンネル幅", "timetable_channel_width")
        size("時間軸の高さ", "timetable_hour_height")
        val dim = data["timetable_dim_shopping_programs"] == null || data.flag("timetable_dim_shopping_programs")
        action("通販番組を控えめに表示  ${if (dim) "オン" else "オフ"}") {
            runOperation("番組表の表示設定の更新") {
                sync.change("timetable_dim_shopping_programs", JsonPrimitive(!dim))
                displaySettingsChanged()
                reload()
            }
        }
        action("ジャンル色", ::genreSettings)
    }

    private fun genreSettings() = screen("ジャンル色", requiresServer = false) {
        val data = optionalRequest { sync.refresh() } ?: sync.local
        timetableGenreDefaults.keys.forEach { genre ->
            val color = timetableGenreColors.getValue(timetableGenreColor(genre, data))
            action("$genre  ${color.label}") {
                val options = timetableGenreColors.entries.toList()
                MaterialAlertDialogBuilder(activity).setTitle(genre)
                    .setItems(options.map { it.value.label }.toTypedArray()) { _, index ->
                        runOperation("番組表のジャンル色の更新") {
                            sync.changeGenreColor(genre, options[index].key)
                            displaySettingsChanged()
                            reload()
                        }
                    }.showWithRemoteFocus()
            }
        }
    }

    private suspend fun backendIsEdcb() = api.fetchBackend() == "EDCB"
    private suspend fun isAdmin() = settings.isLoggedIn && optionalRequest { api.fetchCurrentUser() }?.is_admin == true

    private fun times(item: EpgProgram): String {
        val extended = sync.extendedClock
        return "${broadcastTime(item.start_time, extended, true)} 〜 ${broadcastTime(item.end_time, extended)}"
    }

    private fun Screen.programText(item: EpgProgram, channel: String?) {
        line(item.title)
        line(listOfNotNull(channel, times(item)).joinToString("\n"))
        item.description?.takeIf { it.isNotBlank() }?.let(::line)
        item.detail.orEmpty().forEach { (heading, text) -> line("$heading\n$text") }
    }

    private fun column() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(24), activity.dp(8), activity.dp(24), activity.dp(8))
    }

    private fun commercials(item: RecordedProgram) = screen("CM・${item.title}") {
        val cm = api.cm
        val status = line("CM 情報を確認中…")
        lateinit var detect: MaterialButton
        lateinit var cut: MaterialButton
        fun refresh(requestCut: Boolean?) {
            detect.isEnabled = false
            cut.isEnabled = false
            cmWork = scope.launch {
                try {
                    val info = cm.info(item)
                    var job = info.active_job
                    if (job == null && requestCut != null) {
                        if (requestCut && !info.has_chapters) {
                            status.text = "先に CM 検出を実行してください。"
                            return@launch
                        }
                        if (if (requestCut) !info.has_cmcut else !info.has_chapters)
                            job = cm.submit(item, requestCut)
                    }
                    if (job == null) {
                        status.text = (if (info.has_chapters) "CM 検出済み（${info.cm_count} 区間）" else "CM 未検出") +
                            (if (info.has_cmcut) "・カット版あり" else "")
                        return@launch
                    }
                    while (job != null && job.state in listOf("queued", "running")) {
                        val name = if (job.kind == "cut") "カット版作成" else "CM 検出"
                        val phase = if (job.state == "queued") "待機中" else "処理中"
                        status.text = "$name $phase " + job.detail.orEmpty()
                        kotlinx.coroutines.delay(3000)
                        job = cm.status(job.job_id)
                    }
                    val finished = requireNotNull(job)
                    status.text = when {
                        finished.state != "done" -> "処理失敗：${finished.error ?: finished.detail.orEmpty()}"
                        finished.kind == "cut" -> {
                            val name = finished.result?.output ?: "${item.title}_cmcut"
                            "カット版が KonomiTV の録画一覧に『$name』として追加されます。"
                        }
                        else -> "CM 検出済み（${finished.result?.cm_count ?: cm.info(item).cm_count} 区間）"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ApiError.BadStatus) {
                    status.text = if (e.code == 409) "先に CM 検出を実行してください。" else "CM ヘルパーのエラー（HTTP ${e.code}）"
                } catch (e: Exception) {
                    status.text = "CM ヘルパーに接続できません。"
                } finally {
                    detect.isEnabled = true
                    cut.isEnabled = true
                }
            }
        }
        detect = action("CM 検出") { refresh(false) }
        cut = action("CM カット版を作成") { refresh(true) }
        refresh(null)
    }

    private fun screen(title: String, requiresServer: Boolean = true, populate: suspend Screen.() -> Unit) {
        if (requiresServer && settings.baseURL == null) {
            notice(NOT_CONFIGURED)
            return
        }
        Screen(title, populate).show()
    }

    private inner class Screen(private val title: String, private val populate: suspend Screen.() -> Unit) {
        val body = column()
        private lateinit var dialog: Dialog
        private val connection = Triple(settings.baseURL, settings.cfAccessHeaders, settings.accessToken)
        private var busy = false
        var cmWork: Job? = null
        private var loadingJob: Job? = null

        fun show() {
            val scroll = ScrollView(activity).apply { addView(body) }
            dialog = MaterialAlertDialogBuilder(activity).setTitle(title).setView(scroll)
                .setNegativeButton("閉じる", null).create()
            dialog.setOnDismissListener { loadingJob?.cancel(); cmWork?.cancel() }
            dialog.show()
            dialog.window?.showRemoteFocus()
            reload()
        }

        fun cmFolderLookup(item: RecordedProgram, move: MaterialButton, label: TextView) {
            scope.launch(loadingJob ?: return) {
                try {
                    val files = recordingActions.client.load()
                    val file = files.match(item)
                    label.text = file?.folder?.ifEmpty { "未分類" } ?: "未分類　$NO_MATCH"
                    if (file != null) {
                        move.isEnabled = true
                        move.setOnClickListener {
                            if (!busy && validConnection()) recordingActions.move(files, listOf(file.file), ::close)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    label.text = "$HELPER_ERROR　${e.recordingReason()}"
                }
            }
        }

        fun close() = dialog.dismiss()

        fun reload() {
            if (!dialog.isShowing) return
            loadingJob?.cancel()
            body.removeAllViews()
            val loading = line("読み込み中…")
            loadingJob = scope.launch {
                try {
                    populate()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    line(failure(title, error))
                    action("再試行", ::reload)
                } finally {
                    body.removeView(loading)
                }
            }
        }

        fun line(value: String) = TextView(activity).apply {
            text = value
            setTextAppearance(R.style.TextAppearance_Viewer_Body)
            setPadding(0, activity.dp(4), 0, activity.dp(8))
            body.addView(this)
        }

        fun action(label: String, click: () -> Unit) = MaterialButton(activity, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            val first = label.indexOf('\n')
            text = if (first <= 0) label else android.text.SpannableString(label).apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    0, first, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            textAlignment = android.view.View.TEXT_ALIGNMENT_VIEW_START
            setPaddingRelative(paddingStart, activity.dp(12), paddingEnd, activity.dp(12))
            isAllCaps = false
            setOnClickListener { if (!busy && validConnection()) click() }
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(8) })
        }

        fun runOperation(label: String, work: suspend () -> Unit) {
            if (busy || !validConnection()) return
            busy = true
            val progress = MaterialAlertDialogBuilder(activity).setMessage("$label 中…").setCancelable(false).showWithRemoteFocus()
            scope.launch {
                try {
                    work()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    progress.dismiss()
                    notice(failure(label, error))
                } finally {
                    busy = false
                    progress.dismiss()
                }
            }
        }

        private fun validConnection(): Boolean {
            if (connection == Triple(settings.baseURL, settings.cfAccessHeaders, settings.accessToken)) return true
            close()
            notice("接続先またはログイン状態が変更されました。画面を開き直してください。")
            return false
        }
    }

    private fun confirm(title: String, text: String, positive: String, action: () -> Unit) {
        MaterialAlertDialogBuilder(activity).setTitle(title).setMessage(text)
            .setNegativeButton("キャンセル", null).setPositiveButton(positive) { _, _ -> action() }.showWithRemoteFocus()
    }

    private fun notice(text: String) {
        MaterialAlertDialogBuilder(activity).setMessage(text).setPositiveButton("閉じる", null).showWithRemoteFocus()
    }

    private fun failure(operation: String, error: Exception): String {
        if (error is ApiError.Message || error is ApiError.NotConfigured || error is ApiError.ProtectionUnavailable) return error.message.orEmpty()
        val status = error as? ApiError.BadStatus
        return when (status?.detail) {
            "This API is only available when the backend is EDCB" -> "この機能は EDCB バックエンドで利用できます。"
            "Specified program was not found" -> "指定された番組が見つかりませんでした。"
            "Specified channel was not found" -> "指定されたチャンネルが見つかりませんでした。"
            "Specified program duration is unknown" -> "放送時間が未定のため、録画予約できません。"
            "Program payload does not match channel" -> "番組情報とチャンネル情報が一致しません。"
            "Specified channel does not have transport_stream_id" -> "チャンネル情報に TSID がありません。"
            "Specified program has already ended" -> "放送が終了したため、録画予約できません。"
            "The same program_id is already reserved" -> "この番組は既に録画予約されています。"
            "Specified reservation_id was not found" -> "指定された録画予約が見つかりませんでした。"
            else -> when (status?.code) {
                401 -> "ログインが必要です。"
                403 -> "この操作を実行する権限がありません。"
                404 -> "$operation の対象またはサーバー機能が見つかりませんでした。"
                409 -> "$operation に失敗しました。予約または録画の状態が競合しています。"
                422 -> "$operation に失敗しました。最新の状態を読み込んでから再度お試しください。"
                else -> "$operation に失敗しました。接続先とサーバーの状態を確認してください。\n(${error.localizedMessage})"
            }
        }
    }
}
