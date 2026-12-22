package jp.qko.konomitvviewer

import android.view.View
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import kotlinx.coroutines.launch

internal fun showRecordingPresetDialog(
    activity: AppCompatActivity,
    viewer: ViewerApplication,
    title: String,
    programTitle: String,
    confirmLabel: String,
    submit: (Preset) -> Unit,
): AlertDialog {
    val settings = viewer.settings
    val connection = Triple(settings.baseURL, settings.cfAccessHeaders, settings.accessToken)
    val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(24), activity.dp(8), activity.dp(24), activity.dp(8))
    }
    body.addView(TextView(activity).apply { text = programTitle })
    val status = TextView(activity).apply { text = "録画プリセットを読み込み中…" }
    body.addView(status)
    val choices = RadioGroup(activity)
    body.addView(choices)
    val presetsByViewId = mutableMapOf<Int, Preset>()
    var serverPresets = emptyList<Preset>()
    val dialog = MaterialAlertDialogBuilder(activity)
        .setTitle(title)
        .setView(ScrollView(activity).apply { addView(body) })
        .setNegativeButton("キャンセル", null)
        .setPositiveButton(confirmLabel, null)
        .show()
    dialog.window?.showRemoteFocus()
    val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    confirm.isEnabled = false
    confirm.setOnClickListener {
        val preset = presetsByViewId[choices.checkedRadioButtonId] ?: return@setOnClickListener
        dialog.dismiss()
        if (connection != Triple(settings.baseURL, settings.cfAccessHeaders, settings.accessToken)) {
            MaterialAlertDialogBuilder(activity)
                .setMessage("接続先またはログイン状態が変更されました。画面を開き直してください。")
                .setPositiveButton("閉じる", null).show()
            return@setOnClickListener
        }
        if (preset in serverPresets) settings.recordingPresetId = preset.id
        submit(preset)
    }

    val loading = activity.lifecycleScope.launch {
        serverPresets = optionalRequest { viewer.api.fetchPresets() }.orEmpty()
        val default = serverPresets.firstOrNull { it.id == 0 } ?: Preset(0, "既定", RecordSettings())
        val initial = serverPresets.firstOrNull { it.id == settings.recordingPresetId } ?: default
        status.text = if (serverPresets.isEmpty()) {
            "録画プリセットを取得できませんでした。既定の録画設定を使用します。"
        } else {
            "録画プリセット"
        }
        for (preset in listOf(default) + serverPresets.filter { it.id != 0 }) {
            val choice = MaterialRadioButton(activity).apply {
                id = View.generateViewId()
                text = preset.name
                minHeight = activity.dp(48)
            }
            presetsByViewId[choice.id] = preset
            choices.addView(choice)
            if (preset == initial) choices.check(choice.id)
        }
        confirm.isEnabled = true
    }
    dialog.setOnDismissListener { loading.cancel() }
    return dialog
}
