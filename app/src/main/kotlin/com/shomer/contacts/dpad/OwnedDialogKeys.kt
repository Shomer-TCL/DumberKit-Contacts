package com.shomer.contacts.dpad

import android.app.Activity
import android.app.Dialog
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import com.shomer.contacts.R
import com.shomer.contacts.extensions.config
import com.shomer.contacts.helpers.colorFocusedDialogButtons
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import org.fossify.commons.extensions.getAlertDialogBuilder

/** App-owned dialogs don't depend on hidden window-manager APIs for their Back key or touch policy. */
internal fun installOwnedDpadDialog(
    dialog: Dialog,
    activity: Activity,
    cancelOnSoftBack: () -> Boolean = { true },
    onOtherKey: (Int, KeyEvent) -> Boolean = { _, _ -> false }
) {
    dialog.window?.let { window ->
        val decor = window.decorView
        decor.setTag(R.id.dpad_touch_blocker, true) // Don't let the reflective popup fallback touch this window.
        colorFocusedDialogButtons(decor)
        if (activity.config.dpadTouchEnabled) window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        else {
            // A tap outside this window should not dismiss a keypad-only dialog.
            dialog.setCanceledOnTouchOutside(false)
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
            window.clearFlags(WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
        }
    }
    val back = ReleaseKeyPress()
    dialog.window?.decorView?.viewTreeObserver?.addOnWindowFocusChangeListener { if (!it) back.cancel() }
    dialog.setOnKeyListener { _, keyCode, event ->
        if (keyCode == KeyEvent.KEYCODE_SOFT_RIGHT) {
            val enabled = cancelOnSoftBack() && dialog.isShowing && dialog.window?.decorView?.hasWindowFocus() == true
            if (back.handle(event, enabled)) dialog.cancel()
            true
        } else onOtherKey(keyCode, event)
    }
}


/** A destructive confirmation opens on Cancel and consumes orphaned and held activation keys. */
internal fun showOwnedDpadConfirmation(activity: Activity, message: String, onConfirm: () -> Unit): AlertDialog? {
    if (activity.isFinishing || activity.isDestroyed) return null
    val dialog = activity.getAlertDialogBuilder()
        .setMessage(message)
        .setNegativeButton(org.fossify.commons.R.string.cancel, null)
        .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ ->
            if (!activity.isFinishing && !activity.isDestroyed) onConfirm()
        }
        .show()
    installOwnedDialogButtons(dialog, activity, AlertDialog.BUTTON_NEGATIVE)
    return dialog
}

internal fun installOwnedDialogButtons(dialog: AlertDialog, activity: Activity, initialFocus: Int) {
    val buttons = listOf(AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL)
        .mapNotNull(dialog::getButton).filter { it.visibility == View.VISIBLE }
    buttons.forEach { it.applyDpadFocusHighlight() }
    dialog.getButton(initialFocus)?.requestFocusFromTouch()

    val activation = FocusedContactPress<View>()
    dialog.window?.decorView?.viewTreeObserver?.apply {
        addOnGlobalFocusChangeListener { before, after -> if (before !== after) activation.cancel() }
        addOnWindowFocusChangeListener { if (!it) activation.cancel() }
    }
    installOwnedDpadDialog(dialog, activity) { keyCode, event ->
        if (!isOk(keyCode)) false else {
            val target = dialog.currentFocus?.takeIf {
                it in buttons && dialog.isShowing && it.hasWindowFocus() && it.isEnabled && it.isShown
            }
            val key = ContactPress.Identity(keyCode, event.downTime, event.deviceId)
            if (activation.handle(key, event.action, event.repeatCount, event.isCanceled, target) ==
                FocusedContactPress.Result.CLICK) target?.performClick()
            true
        }
    }
}
