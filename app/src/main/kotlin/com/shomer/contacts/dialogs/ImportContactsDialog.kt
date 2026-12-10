package com.shomer.contacts.dialogs

import com.shomer.contacts.R
import com.shomer.contacts.helpers.withStagedVCard
import org.fossify.commons.dialogs.ConfirmationDialog
import java.io.InputStream

import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.ensureBackgroundThread
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.helpers.VcfImporter
import com.shomer.contacts.helpers.VcfImporter.ImportResult.IMPORT_FAIL

/**
 * Imports into the device's local contacts only after the user confirms.
 * No data from the provider is read on cancel.
 */
class ImportContactsDialog(
    private val activity: SimpleActivity,
    openInput: () -> InputStream?,
    private val callback: (refreshView: Boolean) -> Unit
) {
    init {
        ConfirmationDialog(activity, activity.getString(R.string.vcard_import_confirm)) {
            activity.toast(org.fossify.commons.R.string.importing)
            ensureBackgroundThread {
                val result = try {
                    withStagedVCard(activity.cacheDir, openInput) { file ->
                        VcfImporter(activity).importContacts(file.absolutePath, getPhoneContactSource())
                    }
                } catch (e: Exception) {
                    activity.toast(R.string.vcard_import_invalid_file)
                    activity.runOnUiThread { callback(false) }
                    return@ensureBackgroundThread
                }
                handleParseResult(result)
            }
        }
    }

    /** The local phone account: some phones list it as an account called "Phone" (or of a local-phone type), else the null account. */
    private fun getPhoneContactSource(): String {
        val sources = ContactsHelper(activity).getDeviceContactSources()
        val phoneAccount = sources.firstOrNull { it.name.isNotEmpty() && it.name.equals("phone", true) }
            ?: sources.firstOrNull { it.type.contains("localphone", true) || it.type.contains("local.phone", true) }
        return phoneAccount?.name ?: ""
    }

    private fun handleParseResult(result: VcfImporter.ImportResult) {
        activity.toast(
            when (result) {
                VcfImporter.ImportResult.IMPORT_OK -> org.fossify.commons.R.string.importing_successful
                VcfImporter.ImportResult.IMPORT_PARTIAL -> org.fossify.commons.R.string.importing_some_entries_failed
                else -> org.fossify.commons.R.string.importing_failed
            }
        )
        activity.runOnUiThread {
            callback(result != IMPORT_FAIL)
        }
    }
}
