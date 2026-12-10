package com.shomer.contacts.helpers

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.RawContacts
import org.fossify.commons.helpers.LocalContactsHelper
import org.fossify.commons.extensions.hasContactPermissions
import org.fossify.commons.models.contacts.Contact

internal fun Context.deleteExactContact(contact: Contact): Boolean {
    if (contact.id <= 0) return false
    if (contact.isPrivate()) {
        val database = LocalContactsHelper(this)
        if (database.getContactWithId(contact.id) == null) return false
        database.deleteContactIds(mutableListOf(contact.id.toLong()))
        return database.getContactWithId(contact.id) == null
    }
    if (!hasContactPermissions()) return false

    return contentResolver.delete(
        RawContacts.CONTENT_URI,
        "${RawContacts._ID} = ? AND ${RawContacts.DELETED} = 0",
        arrayOf(contact.id.toString())
    ) == 1
}


internal fun Context.updateContactFavorite(contact: Contact, starred: Int): Boolean {
    if (contact.isPrivate()) {
        val helper = LocalContactsHelper(this)
        helper.toggleFavorites(arrayOf(contact.id), starred == 1)
        return helper.getContactWithId(contact.id)?.starred == starred
    }
    val uri = getCurrentAggregateUri(contact) ?: return false
    val values = ContentValues().apply { put(Contacts.STARRED, starred) }
    return contentResolver.update(uri, values, null, null) == 1
}

internal fun Context.updateContactRingtone(contact: Contact, path: String): Boolean {
    if (contact.isPrivate()) {
        val helper = LocalContactsHelper(this)
        helper.updateRingtone(contact.id, path)
        return helper.getContactWithId(contact.id)?.ringtone == path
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
