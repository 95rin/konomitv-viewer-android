package jp.qko.konomitvviewer

import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal const val NO_MATCH = "録画ファイルを特定できないため移動できません。"
internal const val HELPER_ERROR = "フォルダを取得できません。未分類として表示します。"

internal class RecordingActions(
    private val activity: AppCompatActivity,
    private val api: ApiClient,
    val client: FolderClient,
    private val refresh: () -> Unit,
) {
    private fun dialog(title: String) = MaterialAlertDialogBuilder(activity).setTitle(title)
        .setNegativeButton("キャンセル", null)

    private fun execute(label: String, done: () -> Unit = {}, operation: suspend () -> String) {
        val progress = MaterialAlertDialogBuilder(activity).setMessage("$label 中…").setCancelable(false).showWithRemoteFocus()
        activity.lifecycleScope.launch {
            val message = try {
                val result = operation()
                done()
                refresh()
                result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "$label に失敗しました。\n${e.recordingReason()}"
            } finally {
                progress.dismiss()
            }
            MaterialAlertDialogBuilder(activity).setMessage(message).setPositiveButton("閉じる", null).showWithRemoteFocus()
        }
    }

    fun delete(items: List<RecordedProgram>, done: () -> Unit = {}) {
        if (items.isEmpty()) return
        val titles = items.take(5).joinToString("\n") { it.title }
        val rest = if (items.size > 5) "\nほか ${items.size - 5} 件" else ""
        dialog("録画 ${items.size} 件を削除しますか？")
            .setMessage("${sizeSummary(items)}\n元に戻すことはできません。\n\n$titles$rest")
            .setPositiveButton("削除") { _, _ ->
                execute("削除", done) { deleteRecordings(items, api::deleteRecording).summary("削除") }
            }.showWithRemoteFocus()
    }

    fun move(files: RecordingFiles, names: List<String>, done: () -> Unit = {}) {
        if (names.isEmpty() || names.distinct().size != names.size) return
        dialog("移動先を選択（${names.size} 件）")
            .setItems(files.folders.map { it.label }.toTypedArray()) { _, index ->
                execute("移動", done) {
                    client.move(names, files.folders[index].name).summary("移動") +
                        "\n一覧に再表示されるまで少し時間がかかる場合があります（最大約1分）。"
                }
            }.showWithRemoteFocus()
    }

    fun manage(files: RecordingFiles) {
        val editable = files.folders.filter { it.editable }
        dialog("フォルダ管理").setItems((listOf("新規作成") + editable.map { it.name }).toTypedArray()) { _, i ->
            if (i == 0) inputName(null)
            else {
                val name = editable[i - 1].name
                dialog(name).setItems(arrayOf("名前変更", "削除")) { _, j ->
                    if (j == 0) inputName(name)
                    else dialog("フォルダ「$name」を削除しますか？").setPositiveButton("削除") { _, _ ->
                        execute("フォルダ削除") {
                            client.delete(name)
                            "フォルダを削除しました。"
                        }
                    }.showWithRemoteFocus()
                }.showWithRemoteFocus()
            }
        }.showWithRemoteFocus()
    }

    private fun inputName(old: String?) {
        val field = EditText(activity).apply {
            hint = "フォルダ名"
            setSingleLine()
            setText(old)
            selectAll()
        }
        val label = if (old == null) "新規作成" else "名前変更"
        val prompt = dialog(label).setView(field).setPositiveButton("保存", null).showWithRemoteFocus()
        prompt.getButton(-1).setOnClickListener {
            val name = field.text.toString().trim()
            if (name.isEmpty()) field.error = "フォルダ名を入力してください"
            else {
                prompt.dismiss()
                execute(label) {
                    if (old == null) client.create(name) else client.rename(old, name)
                    "フォルダを保存しました。"
                }
            }
        }
    }
}
