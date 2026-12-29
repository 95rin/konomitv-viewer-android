package jp.qko.konomitvviewer

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.content.DialogInterface
import android.view.View
import android.view.Window
import com.google.android.material.shape.Shapeable

/** Adds a focus ring without replacing the control's background or touch ripple. */
internal fun Window.showRemoteFocus() {
    val root = decorView
    var marked: View? = null
    var original: android.graphics.drawable.Drawable? = null

    fun update() {
        val focused = root.findFocus()?.takeUnless { root.isInTouchMode || it === root }
        if (focused === marked) return
        marked?.foreground = original
        marked = focused
        original = focused?.foreground
        if (focused != null) {
            val ring = GradientDrawable().apply {
                val radius = (focused as? Shapeable)?.shapeAppearanceModel?.topLeftCornerSize
                cornerRadius = radius?.getCornerSize(android.graphics.RectF(
                    0f, 0f, focused.width.toFloat(), focused.height.toFloat()
                )) ?: focused.context.dp(if (focused is android.widget.LinearLayout) Radius.DENSE else Radius.CONTROL).toFloat()
                setColor(0x256F35C5)
                setStroke(focused.context.dp(if (focused.height in 1 until focused.context.dp(40)) 2 else 3), 0xFF8349E1.toInt())
            }
            val overlay = if (focused is com.google.android.material.button.MaterialButton) {
                android.graphics.drawable.InsetDrawable(ring, 0, focused.insetTop, 0, focused.insetBottom)
            } else ring
            focused.foreground = original?.let { LayerDrawable(arrayOf(it, overlay)) } ?: overlay
        }
    }
    root.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ -> update() }
    root.viewTreeObserver.addOnTouchModeChangeListener { update() }
    update()
}

internal fun androidx.appcompat.app.AlertDialog.Builder.showWithRemoteFocus() =
    show().also { dialog ->
        val cancel = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
        val confirm = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        val custom = dialog.findViewById<View>(androidx.appcompat.R.id.customPanel)
        if (cancel?.visibility == View.VISIBLE && confirm?.visibility == View.VISIBLE &&
            dialog.listView == null && custom?.visibility != View.VISIBLE
        ) {
            // Plain confirmations use the buttons’ native focus indication.
            cancel.isFocusableInTouchMode = true
            cancel.requestFocus()
        } else {
            dialog.window?.showRemoteFocus()
        }
    }
