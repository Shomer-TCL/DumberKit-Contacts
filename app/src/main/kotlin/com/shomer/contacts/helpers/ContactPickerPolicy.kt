package com.shomer.contacts.helpers

import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import org.fossify.commons.helpers.TAB_CONTACTS
import org.fossify.commons.helpers.TAB_FAVORITES

internal object ContactPickerPolicy {
    data class Field(val id: Long, val value: String)

    fun tabs(configured: Int) = listOfNotNull(TAB_CONTACTS, TAB_FAVORITES.takeIf { configured and it != 0 })

    private val phoneTypes = setOf(Phone.CONTENT_TYPE, Phone.CONTENT_ITEM_TYPE,
        "vnd.android.cursor.dir/phone", "vnd.android.cursor.item/phone")
    private val emailTypes = setOf(Email.CONTENT_TYPE, Email.CONTENT_ITEM_TYPE)
    private val contactTypes = setOf("vnd.android.cursor.dir/contact", "vnd.android.cursor.dir/person",
        "vnd.android.cursor.item/contact", "vnd.android.cursor.item/person")

    fun fieldType(uri: Uri?, mime: String?): String? = when {
        uri == Email.CONTENT_URI || mime in emailTypes -> Email.CONTENT_ITEM_TYPE
        uri == Phone.CONTENT_URI || mime in phoneTypes -> Phone.CONTENT_ITEM_TYPE
        else -> null
    }

    fun supports(uri: Uri?, mime: String?): Boolean {
        val kindFromUri = fieldType(uri, null)
        val kindFromMime = fieldType(null, mime)
        if (uri != null && kindFromUri == null && uri != android.provider.ContactsContract.Contacts.CONTENT_URI &&
            uri.toString() != "content://contacts/people") return false
        if (mime != null && mime !in contactTypes && kindFromMime == null) return false
        return kindFromUri == null || kindFromMime == null || kindFromUri == kindFromMime
    }

    fun canShow(picking: Boolean, privateContact: Boolean, fieldType: String?, hasPhone: Boolean, hasEmail: Boolean): Boolean =
        !picking || (!privateContact && when (fieldType) {
            Phone.CONTENT_ITEM_TYPE -> hasPhone
            Email.CONTENT_ITEM_TYPE -> hasEmail
            else -> true
        })
}
