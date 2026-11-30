package org.fossify.contacts.dialogs

import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.contacts.activities.SimpleActivity
import org.fossify.contacts.helpers.VcfImporter
import org.fossify.contacts.helpers.VcfImporter.ImportResult.IMPORT_FAIL

/**
 * Imports a vCard file straight into the phone's own contacts (the local phone account, seen by the dialer and
 * SMS), without asking where to: the dialog only had the target picker, so it is skipped and toasts tell the result.
 * Never into the app's private storage. The list reloads after the import (ContactsChanges.pending / callback).
 */
class ImportContactsDialog(val activity: SimpleActivity, val path: String, private val callback: (refreshView: Boolean) -> Unit) {
    init {
        activity.toast(org.fossify.commons.R.string.importing)
        ensureBackgroundThread {
            val result = VcfImporter(activity).importContacts(path, getPhoneContactSource())
            handleParseResult(result)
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
