package com.shomer.contacts.dialogs

import com.shomer.contacts.dpad.installOwnedDpadDialog
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.*
import com.shomer.contacts.databinding.DialogCustomLabelBinding
import com.shomer.contacts.helpers.moveFocusOnUpDown

class CustomLabelDialog(val activity: BaseSimpleActivity, val callback: (label: String) -> Unit) {
    init {
        val binding = DialogCustomLabelBinding.inflate(activity.layoutInflater)

        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, org.fossify.commons.R.string.label) { alertDialog ->
                    installOwnedDpadDialog(alertDialog, activity)
                    binding.customLabelEdittext.moveFocusOnUpDown()
                    alertDialog.showKeyboard(binding.customLabelEdittext)
                    alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        if (!alertDialog.isShowing || activity.isFinishing || activity.isDestroyed) return@setOnClickListener
                        val label = binding.customLabelEdittext.value
                        if (label.isBlank()) {
                            binding.customLabelEdittext.requestFocus()
                            activity.toast(org.fossify.commons.R.string.empty_name)
                            return@setOnClickListener
                        }

                        alertDialog.dismiss()
                        callback(label)
                    }
                }
            }
    }
}
