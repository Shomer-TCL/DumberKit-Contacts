package com.shomer.contacts.helpers

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.RawContacts
import org.fossify.commons.helpers.LocalContactsHelper
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.databases.ContactsDatabase
import java.util.concurrent.Callable
import org.fossify.commons.extensions.hasContactPermissions
import org.fossify.commons.models.contacts.Contact

internal sealed interface DeleteContactSnapshot {
    data class Provider(val revision: ContactRevision) : DeleteContactSnapshot
    data class Private(val contact: Contact) : DeleteContactSnapshot
}

internal fun sameContactSnapshot(first: Contact, second: Contact): Boolean =
    first.copy(photo = null) == second.copy(photo = null) && run {
        val firstPhoto = first.photo
        val secondPhoto = second.photo
        if (firstPhoto == null || secondPhoto == null) firstPhoto == secondPhoto else firstPhoto.sameAs(secondPhoto)
    }

internal fun Context.prepareContactDeletion(
    shown: Contact,
    expectedEditorRevision: ContactRevision? = null,
    fromEditor: Boolean = false
): DeleteContactSnapshot? {
    if (shown.id <= 0) return null
    fun sameLabel(current: Contact) = current.id == shown.id && current.source == shown.source &&
        current.firstName == shown.firstName && current.middleName == shown.middleName &&
        current.surname == shown.surname && current.nickname == shown.nickname
    val helper = ContactsHelper(this)
    if (shown.isPrivate()) {
        val current = helper.getContactWithId(shown.id, true) ?: return null
        return current.takeIf { sameLabel(it) && (!fromEditor || sameContactSnapshot(shown, it)) }
            ?.let { DeleteContactSnapshot.Private(it) }
    }
    if (!hasContactPermissions()) return null
    val writer = AtomicContactWrites(this)
    val revision = writer.revision(shown.id) ?: return null
    if (expectedEditorRevision != null && expectedEditorRevision != revision) return null
    val current = helper.getContactWithId(shown.id, false) ?: return null
    if (!sameLabel(current) || (shown.contactId > 0 && revision.aggregate != shown.contactId.toLong()) ||
        writer.revision(shown.id) != revision) return null
    return DeleteContactSnapshot.Provider(revision)
}

internal fun Context.deleteConfirmedContact(snapshot: DeleteContactSnapshot): Boolean = when (snapshot) {
    is DeleteContactSnapshot.Provider -> hasContactPermissions() && AtomicContactWrites(this).delete(snapshot.revision)
    is DeleteContactSnapshot.Private -> deletePrivateContactSnapshot(snapshot.contact)
}

internal fun Context.deletePrivateContactSnapshot(original: Contact): Boolean {
    check(original.isPrivate())
    val db = ContactsDatabase.getInstance(applicationContext) ?: return false
    return db.runInTransaction(Callable {
        val current = ContactsHelper(this).getContactWithId(original.id, true) ?: return@Callable false
        if (!sameContactSnapshot(original, current)) return@Callable false
        val local = LocalContactsHelper(this)
        local.deleteContactIds(mutableListOf(original.id.toLong()))
        check(local.getContactWithId(original.id) == null)
        true
    }).also { if(it) ContactsChanges.pending=true }
}

internal fun Context.updateContactFavorite(contact: Contact, starred: Int): Boolean {
    if (contact.isPrivate()) {
        val helper = LocalContactsHelper(this)
        helper.toggleFavorites(arrayOf(contact.id), starred == 1)
        return (helper.getContactWithId(contact.id)?.starred == starred).also { if(it) ContactsChanges.pending=true }
    }
    val uri = getCurrentAggregateUri(contact) ?: return false
    val values = ContentValues().apply { put(Contacts.STARRED, starred) }
    return contentResolver.update(uri, values, null, null) == 1
}

internal fun Context.updateContactRingtone(contact: Contact, path: String): Boolean {
    if (contact.isPrivate()) {
        val helper = LocalContactsHelper(this)
        helper.updateRingtone(contact.id, path)
        return (helper.getContactWithId(contact.id)?.ringtone == path).also { if(it) ContactsChanges.pending=true }
    }
    val uri = getCurrentAggregateUri(contact) ?: return false
    val values = ContentValues().apply { put(Contacts.CUSTOM_RINGTONE, path) }
    return contentResolver.update(uri, values, null, null) == 1
}

private fun Context.getCurrentAggregateUri(contact: Contact): android.net.Uri? {
    if (!hasContactPermissions() || contact.id <= 0) return null
    val rowUri = ContentUris.withAppendedId(RawContacts.CONTENT_URI, contact.id.toLong())
    val currentAggregateId = contentResolver.query(rowUri, arrayOf(RawContacts.CONTACT_ID), null, null, null)?.use {
        if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
    } ?: 0L
    return if (currentAggregateId > 0) ContentUris.withAppendedId(Contacts.CONTENT_URI, currentAggregateId) else null
}
