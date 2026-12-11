package com.shomer.contacts.helpers

import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import org.fossify.commons.helpers.TAB_CONTACTS
import org.fossify.commons.helpers.TAB_FAVORITES

internal object ContactPickerPolicy {
    data class Field(val id: Long, val value: String)

    fun tabs(configured: Int) = listOfNotNull(TAB_CONTACTS, TAB_FAVORITES.takeIf { configured and it != 0 })

    fun fieldType(uri: Uri?, mime: String?): String? = when {
        uri == Email.CONTENT_URI || mime == Email.CONTENT_TYPE -> Email.CONTENT_ITEM_TYPE
        uri == Phone.CONTENT_URI || mime == Phone.CONTENT_TYPE || mime == "vnd.android.cursor.dir/phone" -> Phone.CONTENT_ITEM_TYPE
        else -> null
    }

    fun canShow(picking: Boolean, privateContact: Boolean, fieldType: String?, hasPhone: Boolean, hasEmail: Boolean): Boolean =
        !picking || (!privateContact && when (fieldType) {
            Phone.CONTENT_ITEM_TYPE -> hasPhone
            Email.CONTENT_ITEM_TYPE -> hasEmail
            else -> true
        })
}
