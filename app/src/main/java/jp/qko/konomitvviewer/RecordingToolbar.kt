package jp.qko.konomitvviewer

import android.content.Context
import android.os.SystemClock
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class RecordingToolbar(
    context: Context,
    private val scope: CoroutineScope,
    private val actions: RecordingActions,
    private val reload: () -> Unit,
    private val rebind: () -> Unit,
) : LinearLayout(context) {
    private var lookup: Job? = null
    private var files: RecordingFiles? = null
    private var warning = ""
    private var total = 0
    private var visibleItems = emptyList<RecordedProgram>()
    private val selected = linkedMapOf<Int, RecordedProgram>()
    private var folder: String? = null
    var selecting = false
        private set
    val needsAll get() = selecting || folder != null
    private val buttons = LinearLayout(context)
    private val notice = TextView(context).apply { setPadding(context.dp(12), 0, context.dp(12), 0) }

    private fun button(label: String, click: () -> Unit) =
        MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = label
            minWidth = 0
            setOnClickListener { click() }
            buttons.addView(this)
        }

    private val filter = button("すべて") {
        val options = options()
        MaterialAlertDialogBuilder(context).setTitle("フォルダを選択")
            .setItems(options.values.toTypedArray()) { _, index ->
                folder = options.keys.elementAt(index)
                reload()
            }.showWithRemoteFocus()
    }
    private val manage = button("フォルダ管理") { files?.let(actions::manage) }
    private val start = button("選択") { begin(null) }
    private val playlists = Playlists(context)
    private val browse = button("プレイリスト", playlists::browse)
    private val cancel = button("終了") { endSelection() }

    private fun endSelection() {
        selecting = false
        selected.clear()
        reload()
    }
    private val all = button("全選択") {
        if (selected.size == visibleItems.size) selected.clear()
        else visibleItems.associateByTo(selected) { it.id }
        changed()
    }
    private val add = button("プレイリストに追加") { playlists.add(selected.values.toList()) { cancel.performClick() } }
    private val delete = button("削除") { actions.delete(selected.values.toList()) }
    private val move = button("フォルダへ移動") { files?.let { actions.move(it, names()) } }

    init {
        orientation = VERTICAL
        addView(HorizontalScrollView(context).apply { addView(buttons) })
        addView(notice)
        update()
    }

    private fun options(): Map<String?, String> {
        val labels = linkedMapOf<String?, String>(null to "すべて ($total)")
        val index = files
        if (index == null) {
            labels[""] = "未分類 ($total)"
            labels["CMカット済み"] = "CMカット済み (—)"
        } else {
            val counts = folderCounts
            for (f in index.folders) {
                val count = if (counts == null) f.file_count else counts[f.name] ?: 0
                labels[f.name] = "${f.label} ($count)"
            }
        }
        return labels
    }

    private var complete: List<RecordedProgram>? = null
    private var folderCounts: Map<String, Int>? = null
    private fun countFolders() {
        val index = files ?: return
        folderCounts = complete?.groupingBy { index.match(it)?.folder.orEmpty() }?.eachCount()
    }

    fun loaded(items: List<RecordedProgram>, totalCount: Int, full: List<RecordedProgram>?) {
        total = totalCount
        visibleItems = items
        complete = full
        countFolders()
        selected.keys.retainAll(items.map { it.id }.toSet())
        update()
    }

    fun reset() {
        lookup?.cancel()
        lookup = null
        files = null
        folder = null
        warning = ""
        total = 0
        selecting = false
        selected.clear()
        clearRows()
    }

    fun clearRows() {
        visibleItems = emptyList()
        complete = null
        folderCounts = null
        update()
    }

    fun load() {
        if (lookup != null) return
        lookup = scope.launch {
            try {
                files = actions.client.load()
                countFolders()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warning = "$HELPER_ERROR　${e.recordingReason()}"
            }
            update()
        }
    }

    fun matches(item: RecordedProgram) = folder == null || folder == files?.match(item)?.folder.orEmpty()
    fun checked(item: RecordedProgram): Boolean? = if (selecting) item.id in selected else null

    fun handleBack(): Boolean {
        when {
            selecting -> endSelection()
            folder != null -> {
                folder = null
                reload()
            }
            else -> return false
        }
        return true
    }

    fun longClick(item: RecordedProgram) {
        if (selecting) return toggle(item)
        val options = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = context.dp(16)
            setPadding(padding, padding, padding, padding)
        }
        val dialog = MaterialAlertDialogBuilder(context).setTitle(item.title).setView(options).create()
        fun option(label: String, action: () -> Unit) = MaterialButton(context).apply {
            text = label
            setOnClickListener {
                dialog.dismiss()
                action()
            }
            options.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val first = option("複数選択") { begin(item) }
        option("削除") { actions.delete(listOf(item)) }
        // Ignore the repeats and release of the key that opened the menu.
        val openedAt = SystemClock.uptimeMillis()
        dialog.setOnKeyListener { _, _, event -> event.downTime < openedAt }
        first.isFocusableInTouchMode = true
        dialog.show()
        first.requestFocus()
        dialog.window?.showRemoteFocus()
    }

    private fun begin(item: RecordedProgram?) {
        selecting = true
        if (item != null) selected[item.id] = item
        reload()
    }

    fun toggle(item: RecordedProgram) {
        if (selected.remove(item.id) == null) selected[item.id] = item
        changed()
    }

    private fun changed() {
        update()
        rebind()
    }

    private fun names() = selected.values.mapNotNull { files?.match(it)?.file }.distinct()

    private fun update() {
        filter.isVisible = !selecting
        filter.text = if (warning.isNotEmpty()) "未分類 ($total)" else options()[folder]
        filter.isEnabled = files != null
        manage.isVisible = !selecting
        manage.isEnabled = files != null
        start.isVisible = !selecting
        browse.isVisible = !selecting
        add.isVisible = selecting
        add.isEnabled = selected.isNotEmpty()
        listOf(cancel, all, delete, move).forEach { it.isVisible = selecting }
        all.isEnabled = visibleItems.isNotEmpty()
        all.text = if (visibleItems.isNotEmpty() && selected.size == visibleItems.size) "全解除" else "全選択"
        delete.isEnabled = selected.isNotEmpty() && visibleItems.isNotEmpty()
        move.isEnabled = delete.isEnabled && names().size == selected.size
        notice.text = listOfNotNull(
            if (selecting) "${selected.size} 件選択中" else null,
            warning.takeIf { it.isNotEmpty() } ?: if (delete.isEnabled && !move.isEnabled && files != null) NO_MATCH else null
        ).joinToString("　")
        notice.isVisible = notice.text.isNotEmpty()
    }
}
