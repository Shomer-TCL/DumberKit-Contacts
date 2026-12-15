package com.shomer.contacts.dialogs

import com.shomer.contacts.dpad.installOwnedDpadDialog
import android.content.ContentUris
import android.content.ContentValues
import android.provider.ContactsContract
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.contacts.Group
import com.shomer.contacts.R
import com.shomer.contacts.databinding.DialogRenameGroupBinding
import com.shomer.contacts.helpers.moveFocusOnUpDown

class RenameGroupDialog(val activity: BaseSimpleActivity, val group: Group, val callback: () -> Unit) {
    init {
        val binding = DialogRenameGroupBinding.inflate(activity.layoutInflater).apply {
            renameGroupTitle.setText(group.title)
        }

        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, org.fossify.commons.R.string.rename) { alertDialog ->
                    installOwnedDpadDialog(alertDialog, activity, cancelOnSoftBack = { alertDialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled })
                    binding.renameGroupTitle.moveFocusOnUpDown()
                    alertDialog.showKeyboard(binding.renameGroupTitle)
                    alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val newTitle = binding.renameGroupTitle.value.trim()
                        if (newTitle.isEmpty()) {
                            activity.toast(org.fossify.commons.R.string.empty_name)
                            binding.renameGroupTitle.requestFocus()
                            return@setOnClickListener
                        }

                        if (!newTitle.isAValidFilename()) {
                            activity.toast(org.fossify.commons.R.string.invalid_name)
                            binding.renameGroupTitle.requestFocus()
                            return@setOnClickListener
                        }

                        val id = group.id ?: return@setOnClickListener
                        val positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        val negative = alertDialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                        positive.isEnabled = false
                        negative.isEnabled = false
                        alertDialog.setCancelable(false)
                        ensureBackgroundThread {
                            val saved = runCatching {
                                if (group.isPrivateSecretGroup()) {
                                    activity.groupsDB.insertOrUpdate(group.copy(title = newTitle)) != -1L
                                } else {
                                    val uri = ContentUris.withAppendedId(ContactsContract.Groups.CONTENT_URI, id)
                                    val values = ContentValues().apply { put(ContactsContract.Groups.TITLE, newTitle) }
                                    activity.contentResolver.update(uri, values, null, null) > 0
                                }
                            }.getOrDefault(false)
                            activity.runOnUiThread {
                                if (activity.isFinishing || activity.isDestroyed || !alertDialog.isShowing) return@runOnUiThread
                                positive.isEnabled = true
                                negative.isEnabled = true
                                alertDialog.setCancelable(true)
                                if (saved) {
                                    callback()
                                    alertDialog.dismiss()
                                } else {
                                    activity.toast(R.string.group_rename_failed)
                                }
                            }
                        }
                    }
                }
            }
    }
}
