package com.shomer.contacts.dialogs

import com.shomer.contacts.helpers.getContactSourcesWithLocal
import com.shomer.contacts.dpad.installOwnedDpadDialog
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.dialogs.FilePickerDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.ContactSource
import com.shomer.contacts.R
import com.shomer.contacts.helpers.moveFocusOnUpDown
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.adapters.FilterContactSourcesAdapter
import com.shomer.contacts.databinding.DialogExportContactsBinding
import com.shomer.contacts.extensions.config
import java.io.File
import com.shomer.contacts.helpers.ExportAccounts

class ExportContactsDialog(
    val activity: SimpleActivity, val path: String, val hidePath: Boolean,
    private val callback: (file: File, ignoredContactSources: HashSet<String>) -> Unit
) {
    private var ignoreClicks = false
    private var closed = false
    private var realPath = if (path.isEmpty()) activity.internalStoragePath else path
    private var contactSources = ArrayList<ContactSource>()
    private var contacts = ArrayList<Contact>()
    private var isContactSourcesReady = false
    private var isContactsReady = false

    init {
        val binding = DialogExportContactsBinding.inflate(activity.layoutInflater).apply {
            exportContactsFolder.setText(activity.humanizePath(realPath))
            exportContactsFilename.setText("contacts_${activity.getCurrentFormattedDateTime()}")

            if (hidePath) {
                exportContactsFolderHint.beGone()
            } else {
                exportContactsFolder.setOnClickListener {
                    activity.hideKeyboard(exportContactsFilename)
                    FilePickerDialog(activity, realPath, false, showFAB = true) {
                        exportContactsFolder.setText(activity.humanizePath(it))
                        realPath = it
                    }
                }
            }

            activity.getContactSourcesWithLocal { contactSources ->
                activity.runOnUiThread {
                    if (closed || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    contactSources.mapTo(this@ExportContactsDialog.contactSources) { it.copy() }
                    isContactSourcesReady = true
                    processDataIfReady(this)
                }
            }

            ContactsHelper(activity).getContacts(getAll = true) { contacts ->
                activity.runOnUiThread {
                    if (closed || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    contacts.mapTo(this@ExportContactsDialog.contacts) { it.copy() }
                    isContactsReady = true
                    processDataIfReady(this)
                }
            }
        }

        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this, R.string.export_contacts) { alertDialog ->
                    installOwnedDpadDialog(alertDialog, activity)
                    alertDialog.setOnDismissListener { closed = true }
                    binding.exportContactsFilename.moveFocusOnUpDown()
                    alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        if (binding.exportContactsList.adapter == null || ignoreClicks) {
                            return@setOnClickListener
                        }

                        val filename = binding.exportContactsFilename.value
                        when {
                            filename.isEmpty() -> {
                                activity.toast(org.fossify.commons.R.string.empty_name)
                                binding.exportContactsFilename.requestFocus()
                            }
                            filename.isAValidFilename() -> {
                                val file = File(realPath, "$filename.vcf")
                                if (!hidePath && file.exists()) {
                                    activity.toast(org.fossify.commons.R.string.name_taken)
                                    binding.exportContactsFilename.requestFocus()
                                    return@setOnClickListener
                                }

                                ignoreClicks = true
                                activity.config.lastExportPath = file.absolutePath.getParentPath()
                                val selectedSources = (binding.exportContactsList.adapter as FilterContactSourcesAdapter).getSelectedContactSources()
                                val approved = selectedSources.mapTo(hashSetOf(), ExportAccounts::key)
                                if (approved.isEmpty()) {
                                    ignoreClicks = false
                                    activity.toast(org.fossify.commons.R.string.no_entries_for_exporting)
                                    return@setOnClickListener
                                }
                                alertDialog.dismiss()
                                callback(file, approved)
                            }

                            else -> {
                                activity.toast(org.fossify.commons.R.string.invalid_name)
                                binding.exportContactsFilename.requestFocus()
                            }
                        }
                    }
                }
            }
    }

    private fun processDataIfReady(binding: DialogExportContactsBinding) {
        if (!isContactSourcesReady || !isContactsReady) {
            return
        }

        val contactSourcesWithCount = ArrayList<ContactSource>()
        for (source in contactSources) {
            val count = contacts.filter { it.source == source.name }.count()
            contactSourcesWithCount.add(source.copy(count = count))
        }

        contactSources.clear()
        contactSources.addAll(contactSourcesWithCount)

        activity.runOnUiThread {
            binding.exportContactsList.adapter = FilterContactSourcesAdapter(activity, contactSourcesWithCount, emptyList(), exactOnly = true)
        }
    }
}
