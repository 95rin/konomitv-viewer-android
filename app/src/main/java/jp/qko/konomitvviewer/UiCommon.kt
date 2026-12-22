package jp.qko.konomitvviewer

import android.content.Context
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.google.android.material.R as MaterialR

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

internal const val NOT_CONFIGURED = "設定タブで接続先 URL を設定してください。"

internal fun loadFailure(error: Exception): String =
    "読み込めませんでした。\n接続先とネットワークを確認してください。\n(${error.localizedMessage ?: error.javaClass.simpleName})"

internal fun LinearLayout.compactAction(label: String, click: () -> Unit) =
    com.google.android.material.button.MaterialButton(context, null,
        MaterialR.attr.materialButtonOutlinedStyle).apply {
        text = label
        textSize = 13f
        isSingleLine = true
        minimumWidth = context.dp(40)
        minWidth = context.dp(40)
        insetTop = context.dp(4)
        insetBottom = context.dp(4)
        setPadding(context.dp(8), 0, context.dp(8), 0)
        setOnClickListener { click() }
        this@compactAction.addView(this, LinearLayout.LayoutParams(-2, context.dp(48)).apply {
            marginEnd = context.dp(8)
        })
    }

internal fun Context.compactActionScroll(row: LinearLayout) = android.widget.HorizontalScrollView(this).apply {
    isHorizontalScrollBarEnabled = false
    addView(row, FrameLayout.LayoutParams(-2, -2))
}
