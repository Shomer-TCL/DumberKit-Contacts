package com.shomer.contacts.dialogs

import com.shomer.contacts.helpers.getContactSourcesWithLocal
import com.shomer.contacts.dpad.installOwnedDpadDialog
import android.view.View
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.RadioItem
import org.fossify.commons.models.contacts.ContactSource
import org.fossify.commons.models.contacts.Group
import com.shomer.contacts.R
import com.shomer.contacts.helpers.moveFocusOnUpDown
import com.shomer.contacts.databinding.DialogCreateNewGroupBinding

/** One provider submission per create dialog, even if another selection callback arrives. */
internal class GroupCreationSubmission {
    private var started = false

    fun begin(dialogActive: Boolean): Boolean {
        if (!dialogActive || started) return false
        started = true
        return true
    }
}

class CreateNewGroupDialog(val activity: BaseSimpleActivity, val callback: (newGroup: Group) -> Unit) {
    private val submission = GroupCreationSubmission()

    init {
        val binding = DialogCreateNewGroupBinding.inflate(activity.layoutInflater)

        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, R.string.create_new_group) { alertDialog ->
                    installOwnedDpadDialog(alertDialog, activity)
                    binding.groupName.moveFocusOnUpDown()
                    alertDialog.showKeyboard(binding.groupName)
                    alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(View.OnClickListener {
                        val name = binding.groupName.value
                        if (name.isEmpty()) {
                            activity.toast(org.fossify.commons.R.string.empty_name)
                            binding.groupName.requestFocus()
                            return@OnClickListener
                        }

                        val positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        positive.isEnabled = false
                        val contactSources = ArrayList<ContactSource>()
                        activity.getContactSourcesWithLocal {
                            it.mapTo(contactSources) { ContactSource(it.name, it.type, it.publicName) }

                            val items = ArrayList<RadioItem>()
                            contactSources.forEachIndexed { index, contactSource ->
                                items.add(RadioItem(index, contactSource.publicName))
                            }

                            activity.runOnUiThread {
                                if (!alertDialog.isShowing || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                positive.isEnabled = true
                                if (items.size == 1) {
                                    createGroupUnder(name, contactSources.first(), alertDialog)
                                } else {
                                    DpadRadioGroupDialog(activity, items, titleId = R.string.create_group_under_account) {
                                        val contactSource = contactSources[it as Int]
                                        if (alertDialog.isShowing && !activity.isFinishing && !activity.isDestroyed) {
                                            createGroupUnder(name, contactSource, alertDialog)
                                        }
                                    }
                                }
                            }
                        }
                    })
                }
            }
    }

    private fun createGroupUnder(name: String, contactSource: ContactSource, dialog: AlertDialog) {
        if (!submission.begin(dialog.isShowing && !activity.isFinishing && !activity.isDestroyed)) return
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
        ensureBackgroundThread {
            val newGroup = ContactsHelper(activity).createNewGroup(name, contactSource.name, contactSource.type)
            activity.runOnUiThread {
                if (newGroup != null) {
                    callback(newGroup)
                }
                dialog.dismiss()
            }
        }
    }
}
