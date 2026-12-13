package com.shomer.contacts.extensions

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.net.Uri
import java.io.File
import androidx.core.content.FileProvider
import org.fossify.commons.activities.BaseSimpleActivity
import com.shomer.contacts.dialogs.DpadRadioGroupDialog
import org.fossify.commons.extensions.getPublicContactSourceSync
import org.fossify.commons.extensions.getVisibleContactSources
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.launchActivityIntent
import org.fossify.commons.extensions.launchSendSMSIntent
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.tryInitiateCall
import org.fossify.commons.helpers.CONTACT_ID
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.IS_PRIVATE
import org.fossify.commons.helpers.ON_CLICK_CALL_CONTACT
import org.fossify.commons.helpers.ON_CLICK_EDIT_CONTACT
import org.fossify.commons.helpers.ON_CLICK_VIEW_CONTACT
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.RadioItem
import org.fossify.commons.models.contacts.Contact
import com.shomer.contacts.BuildConfig
import com.shomer.contacts.R
import com.shomer.contacts.activities.EditContactActivity
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.activities.ViewContactActivity
import com.shomer.contacts.dialogs.ImportContactsDialog
import com.shomer.contacts.helpers.SharedVCardFiles
import com.shomer.contacts.helpers.EditorAccount
import com.shomer.contacts.helpers.findDuplicatesOfContact
import com.shomer.contacts.helpers.VcfExporter

/** Pre-fill the system/default Phone app; its own confirmation and exact-line picker own dialing. */
fun SimpleActivity.startCallIntent(recipient: String) {
    val number = recipient.trim()
    if (number.isEmpty() || number.length > 256 || number.any { it.isISOControl() }) return
    launchActivityIntent(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
}

internal fun SimpleActivity.showContactSourcePicker(current: EditorAccount, onSelected: (EditorAccount, String) -> Unit) {
    ContactsHelper(this).getSaveableContactSources { sources ->
        val labels = sources.groupingBy { it.publicName }.eachCount()
        val choices = sources.map {
            val label = if (labels[it.publicName] == 1) it.publicName else "${it.publicName} (${it.type})"
            EditorAccount.fromSource(it.name, it.type) to label
        }.distinctBy { it.first }.toMutableList()
        // Preserve an existing verified dataset; available new destinations only advertise account name/type.
        if (current.dataSet != null) {
            val account = choices.firstOrNull { it.first == current.copy(dataSet = null) }?.second
                ?: current.name.orEmpty()
            choices.add(0, current to "$account (${current.dataSet})")
        }
        val items = choices.mapIndexedTo(ArrayList()) { index, choice -> RadioItem(index, choice.second) }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (items.isEmpty()) { toast(R.string.contacts_no_writable_accounts); return@runOnUiThread }
            DpadRadioGroupDialog(this, items, choices.indexOfFirst { it.first == current }) { selection ->
                if (!isFinishing && !isDestroyed) choices.getOrNull(selection as? Int ?: -1)?.let {
                    onSelected(it.first, it.second)
                }
            }
        }
    }
}

fun BaseSimpleActivity.shareContacts(contacts: ArrayList<Contact>) {
    if (contacts.isEmpty()) return
    val selected = ArrayList(contacts)
    ensureBackgroundThread {
        val file = try {
            SharedVCardFiles.create(cacheDir)
        } catch (_: Exception) {
            toast(org.fossify.commons.R.string.exporting_failed)
            return@ensureBackgroundThread
        }
        val stream = try {
            file.outputStream()
        } catch (_: Exception) {
            null
        }
        VcfExporter().exportContacts(this, stream, selected, false) { result ->
            if (result != VcfExporter.ExportResult.EXPORT_OK) {
                file.delete()
                toast(org.fossify.commons.R.string.exporting_failed)
                return@exportContacts
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    file.delete()
                    return@runOnUiThread
                }
                try {
                    val uri = FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.provider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/x-vcard"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri("Contacts vCard", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, null))
                } catch (e: Exception) {
                    file.delete()
                    showErrorToast(e)
                }
            }
        }
    }
}

fun SimpleActivity.handleGenericContactClick(contact: Contact) {
    when (config.onContactClick) {
        ON_CLICK_CALL_CONTACT -> callContact(contact)
        ON_CLICK_VIEW_CONTACT -> viewContact(contact)
        ON_CLICK_EDIT_CONTACT -> editContact(contact, config.mergeDuplicateContacts)
    }
}

fun SimpleActivity.callContact(contact: Contact) {
    hideKeyboard()
    if (contact.phoneNumbers.isNotEmpty()) {
        tryInitiateCall(contact) { startCallIntent(it) }
    } else {
        toast(org.fossify.commons.R.string.no_phone_number_found)
    }
}

fun SimpleActivity.sendSmsToContact(contact: Contact) {
    hideKeyboard()
    val numbers = contact.phoneNumbers
    val number = numbers.singleOrNull() ?: numbers.find { it.isPrimary }
    when {
        number != null -> launchSendSMSIntent(number.value)
        numbers.isEmpty() -> toast(org.fossify.commons.R.string.no_phone_number_found)
        else -> {
            val items = ArrayList(numbers.mapIndexed { index, phoneNumber -> RadioItem(index, phoneNumber.value, phoneNumber.value) })
            DpadRadioGroupDialog(this, items) {
                launchSendSMSIntent(it as String)
            }
        }
    }
}

fun Activity.viewContact(contact: Contact) {
    hideKeyboard()
    Intent(applicationContext, ViewContactActivity::class.java).apply {
        putExtra(CONTACT_ID, contact.id)
        putExtra(IS_PRIVATE, contact.isPrivate())
        startActivity(this)
    }
}

fun Activity.editContact(contact: Contact, isMergedDuplicate: Boolean) {
    if (!isMergedDuplicate) {
        editContact(contact)
    } else {
        ContactsHelper(this).getContactSources { contactSources ->
            getDuplicateContacts(contact, true) { contacts ->
                if (contacts.size == 1) {
                    runOnUiThread {
                        editContact(contacts.first())
                    }
                } else {
                    val items = ArrayList(contacts.mapIndexed { index, contact ->
                        var source = getPublicContactSourceSync(contact.source, contactSources)
                        if (source == "") {
                            source = getString(R.string.phone_storage)
                        }
                        RadioItem(index, source, contact)
                    }.sortedBy { it.title })

                    runOnUiThread {
                        DpadRadioGroupDialog(
                            activity = this,
                            items = items,
                            titleId = R.string.select_account,
                        ) {
                            editContact(it as Contact)
                        }
                    }
                }
            }
        }
    }
}

fun Activity.getDuplicateContacts(contact: Contact, includeCurrent: Boolean, callback: (duplicateContacts: ArrayList<Contact>) -> Unit) {
    val duplicateContacts = ArrayList<Contact>()
    if (includeCurrent) {
        duplicateContacts.add(contact)
    }
    if (!contact.isPrivate()) {
        // only the contacts with the same name are checked instead of loading all of them, much faster
        ensureBackgroundThread {
            val displayContactSources = getVisibleContactSources()
            findDuplicatesOfContact(contact).filterTo(duplicateContacts) { displayContactSources.contains(it.source) }
            callback(duplicateContacts)
        }
        return
    }

    ContactsHelper(this).getDuplicatesOfContact(contact, false) { contacts ->
        ensureBackgroundThread {
            val displayContactSources = getVisibleContactSources()
            contacts.filter { displayContactSources.contains(it.source) }.forEach {
                val duplicate = ContactsHelper(this).getContactWithId(it.id, it.isPrivate())
                if (duplicate != null) {
                    duplicateContacts.add(duplicate)
                }
            }
            callback(duplicateContacts)
        }
    }
}

fun Activity.editContact(contact: Contact) {
    hideKeyboard()
    Intent(applicationContext, EditContactActivity::class.java).apply {
        putExtra(CONTACT_ID, contact.id)
        putExtra(IS_PRIVATE, contact.isPrivate())
        startActivity(this)
    }
}

fun SimpleActivity.tryImportContactsFromFile(
    uri: Uri,
    requireUriGrant: Boolean = false,
    callback: (Boolean) -> Unit
) {
    // External intents must carry a provider grant. Never open a file:// path
    // supplied by another app under this application's filesystem identity.
    if (uri.scheme != "content" || uri.authority.isNullOrBlank() ||
        (requireUriGrant && checkUriPermission(uri, Process.myPid(), Process.myUid(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED)) {
        toast(R.string.vcard_import_invalid_source)
        callback(false)
        return
    }
    val resolver = applicationContext.contentResolver
    ImportContactsDialog(this, { signal ->
        val descriptor = resolver.openAssetFileDescriptor(uri, "r", signal)
        try {
            descriptor?.createInputStream()
        } catch (e: Exception) {
            descriptor?.close()
            throw e
        }
    }, callback)
}

/** Only called by the app's own legacy file picker, not exported intents. */
fun SimpleActivity.showImportContactsDialog(path: String, callback: (Boolean) -> Unit) {
    ImportContactsDialog(this, { File(path).inputStream() }, callback)
}
