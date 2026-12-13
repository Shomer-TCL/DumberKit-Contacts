package com.shomer.contacts.dpad

import android.app.Activity
import android.app.Dialog
import android.view.KeyEvent
import android.view.WindowManager
import com.shomer.contacts.extensions.config

/** App-owned dialogs don't depend on hidden window-manager APIs for their Back key or touch policy. */
internal fun installOwnedDpadDialog(
    dialog: Dialog,
    activity: Activity,
    onOtherKey: (Int, KeyEvent) -> Boolean = { _, _ -> false }
) {
    if (activity.config.dpadTouchEnabled) dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
    else dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
    val back = ReleaseKeyPress()
    dialog.setOnKeyListener { _, keyCode, event ->
        if (keyCode == KeyEvent.KEYCODE_SOFT_RIGHT) {
            if (back.handle(event, dialog.isShowing && dialog.window?.decorView?.hasWindowFocus() == true)) dialog.cancel()
            true
        } else onOtherKey(keyCode, event)
    }
}
