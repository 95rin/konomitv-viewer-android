package jp.qko.konomitvviewer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.ArrayAdapter
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val clock = DateTimeFormatter.ofPattern("HH:mm")
private val date = DateTimeFormatter.ofPattern("M/d HH:mm")
private fun Long.local() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
internal fun IptvProgramme.range(withDate: Boolean = false) =
    "${start.local().format(if (withDate) date else clock)}–${end.local().format(clock)}"

internal class IptvDialogs(private val context: Context, private val scope: CoroutineScope) {
    private val settings = SettingsStore(context)
    private val store = IptvReservations(context)
    private fun dialog(title: String) = MaterialAlertDialogBuilder(context).setTitle(title)
        .setNegativeButton("閉じる", null)

    private fun choices(title: String, labels: List<String>, initial: Int = 0, select: (Int) -> Unit) {
        if (labels.isEmpty()) {
            dialog(title).setMessage("表示する項目がありません。").showWithRemoteFocus()
            return
        }
        val adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, labels)
        val list = dialog(title).setAdapter(adapter) { _, index -> select(index) }.showWithRemoteFocus().listView
        list.requestFocus()
        list.setSelection(initial.coerceAtLeast(0))
    }

    fun play(channel: IptvChannel, current: IptvProgramme?, next: IptvProgramme? = null) {
        context.startActivity(Intent(context, IptvPlaybackActivity::class.java)
            .putExtra("programme", current?.title).putExtra("until", current?.end ?: 0L)
            .putExtra("start", current?.start ?: 0L).putExtra("desc", current?.description)
            .putExtra("next_title", next?.title)
            .putExtra("next_start", next?.start ?: 0L).putExtra("next_until", next?.end ?: 0L)
            .putExtra("stream", channel.stream).putExtra("channel", channel.name).putExtra("id", channel.id))
    }

    fun guide(channel: IptvChannel, programmes: List<IptvProgramme>) {
        val day = LocalDate.now()
        fun midnight(days: Long) = day.plusDays(days).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val from = midnight(0)
        val until = midnight(2)
        val rows = programmes.filter { it.end > from && it.start < until }
        val now = System.currentTimeMillis()
        choices("${channel.name} · 番組表", rows.map {
            "${it.range(true)}  ${it.title}"
        }, rows.indexOfFirst { it.end > now }) { detail(channel, rows[it]) }
    }

    private fun detail(channel: IptvChannel, p: IptvProgramme) {
        if (settings.iptvRecTarget == "server") return serverDetail(channel, p)
        val detail = dialog(p.title).setMessage(listOf(p.range(true), p.description).joinToString("\n\n").trim())
        val item = IptvRecording(channel.id, channel.name, channel.stream, p.title, p.start, p.end)
        val reserved = store.list().find { it.channelId == channel.id && it.start == p.start }
        val now = System.currentTimeMillis()
        val airing = now in p.start until p.end
        if (airing) detail.setPositiveButton("今すぐ見る") { _, _ -> play(channel, p) }
        val running = IptvRecordingService.active.value.find { it.stream == channel.stream }
        when {
            reserved != null -> detail.setNeutralButton("予約を取り消す") { _, _ -> store.cancel(reserved) }
            airing && running != null -> detail.setNeutralButton("録画停止") { _, _ ->
                IptvRecordingService.stop(context, running)
            }
            airing || p.start > now -> detail.setNeutralButton(if (airing) "録画する" else "録画予約") { _, _ ->
                context.requestRecordingNotifications()
                val time = System.currentTimeMillis()
                if (time < p.start) store.reserve(item) else if (time < p.end) item.launch(context)
            }
        }
        detail.showWithRemoteFocus()
    }

    fun reservations() {
        if (settings.iptvRecTarget == "server") return serverFiles(true)
        val rows = store.list()
        choices("録画予約", rows.map {
            "${it.start.local().format(date)}–${it.end.local().format(clock)}  ${it.channel}\n${it.title}"
        }) {
            val item = rows[it]
            dialog(item.title).setPositiveButton("予約を取り消す") { _, _ -> store.cancel(item) }.showWithRemoteFocus()
        }
    }

    fun stop() {
        val rows = IptvRecordingService.active.value
        choices("停止する録画", rows.map { "${it.channel}  ${it.title}" }) {
            IptvRecordingService.stop(context, rows[it])
        }
    }

    fun files() {
        if (settings.iptvRecTarget == "server") return serverFiles(false)
        scope.launch {
            val rows = withContext(Dispatchers.IO) {
                context.recordingDirectory()?.listFiles()?.filter { it.extension == "ts" }
                    .orEmpty().sortedByDescending(File::lastModified).map {
                        val filename = it.nameWithoutExtension
                        val name = filename.drop(16).substringBeforeLast('_').replace('_', ' ')
                        val start = runCatching {
                            LocalDateTime.parse(filename.take(15), DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                                .format(date)
                        }.getOrDefault(filename.take(15))
                        val end = it.lastModified().local().format(date)
                        it to "$name\n$start–$end · ${Formatter.formatFileSize(context, it.length())}"
                    }
            }
            choices("IPTV録画", rows.map { it.second }) { index ->
                val (file, label) = rows[index]
                dialog("IPTV録画").setMessage(label).setPositiveButton("再生") { _, _ ->
                    context.startActivity(Intent(context, IptvPlaybackActivity::class.java)
                        .putExtra("stream", Uri.fromFile(file).toString()))
                }.setNeutralButton("削除") { _, _ ->
                    dialog("録画を削除しますか？").setMessage(label).setPositiveButton("削除") { _, _ ->
                        if (!file.delete()) Toast.makeText(context, "削除できませんでした", Toast.LENGTH_SHORT).show()
                        files()
                    }.showWithRemoteFocus()
                }.showWithRemoteFocus()
            }
        }
    }
    private var cachedServer: IptvServer? = null
    private var cachedJobs = emptyList<IptvServer.Job>()
    private var expires = 0L

    private fun remote(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                choices("IPTV録画", listOf(e.recorderMessage())) {}
            }
        }
    }

    private fun change(server: IptvServer, refresh: Boolean? = null, action: suspend IptvServer.() -> Unit) {
        remote {
            expires = 0L
            server.action()
            expires = 0L
            if (refresh != null) serverFiles(refresh)
            else Toast.makeText(context, "録画状態を更新しました", Toast.LENGTH_SHORT).show()
        }
    }

    private fun serverDetail(channel: IptvChannel, p: IptvProgramme) = remote {
        val server = cachedServer?.takeIf { it.configuredFor(settings) } ?: IptvServer(settings)
        if (server !== cachedServer || android.os.SystemClock.elapsedRealtime() >= expires) {
            cachedJobs = try {
                server.list()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = dialog(p.title).setMessage(
                    listOf(p.range(true), p.description, e.recorderMessage()).joinToString("\n\n")
                )
                if (System.currentTimeMillis() in p.start until p.end) {
                    detail.setPositiveButton("今すぐ見る") { _, _ -> play(channel, p) }
                }
                detail.showWithRemoteFocus()
                return@remote
            }
            cachedServer = server
            expires = android.os.SystemClock.elapsedRealtime() + 3000
        }
        val reserved = cachedJobs.find { it.matches(channel.name, p.title, p.start) }
        val running = cachedJobs.find { it.channel == channel.name && it.state == "recording" }
        val now = System.currentTimeMillis()
        val airing = now in p.start until p.end
        val detail = dialog(p.title).setMessage(listOfNotNull(
            if (reserved != null) "予約済み" else null, p.range(true), p.description
        ).joinToString("\n\n").trim())
        if (airing) detail.setPositiveButton("今すぐ見る") { _, _ -> play(channel, p) }
        when {
            reserved != null -> detail.setNeutralButton("予約を取り消す") { _, _ ->
                change(server) { delete(reserved.id) }
            }
            airing && running != null -> detail.setNeutralButton("録画停止") { _, _ ->
                change(server) { stop(running.id) }
            }
            now < p.end -> detail.setNeutralButton(if (airing) "録画する" else "録画予約") { _, _ ->
                change(server) { create(channel.stream, channel.name, p.title, p.start, p.end) }
            }
        }
        detail.showWithRemoteFocus()
    }

    private fun serverFiles(scheduledOnly: Boolean) = remote {
        val server = IptvServer(settings)
        val rows = server.list().filter { !scheduledOnly || it.state == "scheduled" }
        val labels = rows.map {
            val time = it.start.local().format(date)
            val status = when (it.state) {
                "recording" -> "●録画中"
                "scheduled" -> "予約"
                else -> Formatter.formatFileSize(context, it.size)
            }
            "$status  ${it.title}\n${it.channel} · $time"
        }
        choices(if (scheduledOnly) "録画予約" else "IPTV録画", labels) { index ->
            val job = rows[index]
            fun confirm(prompt: String, action: String) {
                dialog(prompt).setMessage(labels[index]).setPositiveButton(action) { _, _ ->
                    change(server, scheduledOnly) {
                        if (job.state == "recording") stop(job.id) else delete(job.id)
                    }
                }.showWithRemoteFocus()
            }
            when (job.state) {
                "recording" -> confirm("録画を停止しますか？", "停止")
                "scheduled" -> confirm("予約を取り消しますか？", "取り消す")
                "done" -> dialog("IPTV録画").setMessage(labels[index]).setPositiveButton("再生") { _, _ ->
                    remote {
                        context.startActivity(Intent(context, IptvPlaybackActivity::class.java)
                            .putExtra("stream", server.fileUrl(job.id)).putExtra("serverFile", true)
                            .putExtra("programme", job.title))
                    }
                }.setNeutralButton("削除") { _, _ -> confirm("録画を削除しますか？", "削除") }
                    .showWithRemoteFocus()
            }
        }
    }
}
