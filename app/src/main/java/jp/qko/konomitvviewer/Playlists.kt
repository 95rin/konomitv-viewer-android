package jp.qko.konomitvviewer

import android.content.Context
import android.widget.EditText
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class PlaylistItem(val id: Int, val title: String) {
    fun target() = PlaybackTarget.Recording(id, title)
}

@Serializable
internal data class Playlist(val id: String, val name: String, val items: List<PlaylistItem>) {
    fun append(new: List<PlaylistItem>) = copy(items = (items + new).distinctBy { it.id })
}

internal data class PlaylistQueue(val items: List<PlaylistItem>, val index: Int = 0) {
    val current get() = items[index]
    fun next() = if (index < items.lastIndex) copy(index = index + 1) else null
    fun afterLookup(available: Boolean) = if (available) this else next()
    fun shouldReturn(enabled: Boolean) = enabled && next() == null
}

internal const val PLAYLIST_ID = "playlist_id"

internal class Playlists(private val context: Context) {
    private val prefs = context.getSharedPreferences("playlists", Context.MODE_PRIVATE)
    private fun lists() = Json.decodeFromString<List<Playlist>>(prefs.getString("lists", null) ?: "[]")
    fun find(id: String) = lists().find { it.id == id }
    private fun save(list: Playlist, delete: Boolean = false) {
        val all = lists().associateBy { it.id }.toMutableMap()
        if (delete) all.remove(list.id) else all[list.id] = list
        prefs.edit().putString("lists", Json.encodeToString(all.values.toList())).apply()
    }

    private fun dialog(title: String) = MaterialAlertDialogBuilder(context).setTitle(title)
        .setNegativeButton("キャンセル", null)

    private fun name(old: String, done: (String) -> Unit) {
        val input = EditText(context).apply { setSingleLine(); setText(old); hint = "リスト名" }
        val dialog = dialog("プレイリスト名").setView(input).setPositiveButton("保存", null).showWithRemoteFocus()
        dialog.getButton(-1).setOnClickListener {
            val value = input.text.toString().trim()
            if (value.isEmpty()) input.error = "名前を入力してください"
            else {
                dialog.dismiss()
                done(value)
            }
        }
    }

    private fun Playlist.label() = "$name（${items.size}件）"

    fun add(programs: List<RecordedProgram>, done: () -> Unit) {
        val all = lists()
        fun append(list: Playlist) {
            val result = list.append(programs.map { PlaylistItem(it.id, it.title) })
            save(result)
            Toast.makeText(context, "重複を除き${result.items.size - list.items.size}件追加", Toast.LENGTH_SHORT).show()
            done()
        }
        dialog("プレイリストに追加").setItems((listOf("新規リストを作成") + all.map { it.label() }).toTypedArray()) { _, i ->
            if (i == 0) name("") { append(Playlist(UUID.randomUUID().toString(), it, emptyList())) }
            else append(all[i - 1])
        }.showWithRemoteFocus()
    }

    fun browse() {
        val all = lists()
        val dialog = dialog("プレイリスト")
        if (all.isEmpty()) dialog.setMessage("録画一覧で「選択」から録画を選び、プレイリストに追加してください。")
        else dialog.setItems(all.map { it.label() }.toTypedArray()) { _, i -> detail(all[i]) }
        dialog.showWithRemoteFocus()
    }

    private fun detail(list: Playlist) {
        fun update(value: Playlist) {
            save(value)
            detail(value)
        }
        val dialog = dialog(list.label()).setNegativeButton("戻る") { _, _ -> browse() }
            .setNeutralButton("管理") { _, _ ->
                dialog(list.name).setItems(arrayOf("名前を変更", "リストを削除")) { _, i ->
                    if (i == 0) name(list.name) { update(list.copy(name = it)) }
                    else dialog("「${list.name}」を削除しますか？").setMessage("録画ファイルは残ります。")
                        .setPositiveButton("削除") { _, _ -> save(list, delete = true); browse() }.showWithRemoteFocus()
                }.showWithRemoteFocus()
            }
        if (list.items.isEmpty()) dialog.setMessage("録画がありません")
        else dialog.setPositiveButton("再生") { _, _ ->
            context.startActivity(PlaybackActivity.intent(context, list.items.first().target()).putExtra(PLAYLIST_ID, list.id))
        }.setItems(list.items.map { it.title }.toTypedArray()) { _, i ->
            val options = buildList {
                if (i > 0) add("上へ")
                if (i < list.items.lastIndex) add("下へ")
                add("リストから外す")
            }
            dialog(list.items[i].title).setItems(options.toTypedArray()) { _, choice ->
                val items = list.items.toMutableList()
                val item = items.removeAt(i)
                when (options[choice]) {
                    "上へ" -> items.add(i - 1, item)
                    "下へ" -> items.add(i + 1, item)
                }
                update(list.copy(items = items))
            }.showWithRemoteFocus()
        }
        dialog.showWithRemoteFocus()
    }
}
