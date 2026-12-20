package com.shomer.contacts.dialogs

import android.app.Activity
import android.view.ViewGroup
import android.view.View
import android.graphics.Rect
import android.widget.RadioButton
import android.widget.RadioGroup
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.databinding.DialogRadioGroupBinding
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.onGlobalLayout
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.models.RadioItem
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.dpad.installOwnedDpadDialog
import com.shomer.contacts.dpad.ContactPress
import com.shomer.contacts.dpad.FocusedContactPress
import com.shomer.contacts.dpad.isOk

/**
 * Same as Commons' RadioGroupDialog, but usable with keys: every option is one full-width D-pad stop with a clear
 * highlight, and the selected option (or the first one) has the focus when the dialog opens.
 */
class DpadRadioGroupDialog(
    val activity: Activity,
    val items: ArrayList<RadioItem>,
    val checkedItemId: Int = -1,
    val titleId: Int = 0,
    showOKButton: Boolean = false,
    val cancelCallback: (() -> Unit)? = null,
    val callback: (newValue: Any) -> Unit
) {
    private var dialog: AlertDialog? = null
    private var selectedItemId = -1
    private var initialFocusPlaced = false

    init {
        val view = DialogRadioGroupBinding.inflate(activity.layoutInflater, null, false)
        val buttons = ArrayList<RadioButton>()
        view.dialogRadioGroup.apply {
            for (i in 0 until items.size) {
                val radioButton = (activity.layoutInflater.inflate(org.fossify.commons.R.layout.radio_button, null) as RadioButton).apply {
                    text = items[i].title
                    isChecked = items[i].id == checkedItemId
                    id = i
                    isFocusable = true
                    applyDpadFocusHighlight()
                    setOnClickListener { itemSelected(i) }
                }

                if (items[i].id == checkedItemId) {
                    selectedItemId = i
                }

                buttons.add(radioButton)
                addView(radioButton, RadioGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }

        val builder = activity.getAlertDialogBuilder()
            .setOnCancelListener { cancelCallback?.invoke() }

        if (selectedItemId != -1 && showOKButton) {
            builder.setPositiveButton(org.fossify.commons.R.string.ok) { _, _ -> itemSelected(selectedItemId) }
        }

        activity.setupDialogStuff(view.root, builder, titleId) { alertDialog ->
            dialog = alertDialog
            val confirm = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val activation = FocusedContactPress<View>()
            alertDialog.window?.decorView?.viewTreeObserver?.apply {
                addOnGlobalFocusChangeListener { before, after -> if (before !== after) activation.disarm() }
                addOnWindowFocusChangeListener { if (!it) activation.disarm() }
            }
            alertDialog.setOnDismissListener {
                activation.cancel()
                if (dialog === alertDialog) dialog = null
            }
            installOwnedDpadDialog(alertDialog, activity) { key, event ->
                if (!isOk(key)) false else {
                    val target = alertDialog.currentFocus?.takeIf {
                        alertDialog.isShowing && it.isShown && it.isEnabled && it.hasWindowFocus() &&
                            (it in buttons || it === confirm)
                    }
                    val identity = ContactPress.Identity(key, event.downTime, event.deviceId)
                    if (activation.handle(identity, event.action, event.repeatCount, event.isCanceled, target) ==
                        FocusedContactPress.Result.CLICK) target?.performClick()
                    true
                }
            }
        }

        view.dialogRadioHolder.onGlobalLayout {
            val showing = dialog ?: return@onGlobalLayout
            if (!showing.isShowing || !view.root.isAttachedToWindow || initialFocusPlaced) return@onGlobalLayout
            val chosen = buttons.getOrNull(selectedItemId) ?: buttons.firstOrNull() ?: return@onGlobalLayout
            initialFocusPlaced = true
            chosen.requestFocusFromTouch()
            chosen.requestRectangleOnScreen(Rect(0, 0, chosen.width, chosen.height), true)
        }
    }

    private fun itemSelected(checkedId: Int) {
        val showing = dialog?.takeIf { it.isShowing } ?: return
        val choice = items.getOrNull(checkedId) ?: return
        dialog = null
        showing.dismiss()
        if (!activity.isFinishing && !activity.isDestroyed) callback(choice.value)
    }
}
