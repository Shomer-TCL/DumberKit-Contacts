package com.shomer.contacts.helpers

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Parcelable
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import org.fossify.commons.helpers.KEY_PHONE

/** Only read explicit draft fields, not arbitrary ContentValues.DATA1 or mailto parameters. */
internal object ContactPrefill {
    fun phone(intent: Intent): String? =
        field(intent, KEY_PHONE) ?: runCatching {
            intent.getParcelableArrayListExtra<Parcelable>(ContactsContract.Intents.Insert.DATA)
                .orEmpty().filterIsInstance<ContentValues>()
                .asSequence()
                .filter { it.getAsString(ContactsContract.Data.MIMETYPE) == Phone.CONTENT_ITEM_TYPE }
                .mapNotNull { draftValue(it.getAsString(Phone.NUMBER)) }
                .firstOrNull()
        }.getOrNull()

    fun email(intent: Intent): String? = field(intent, KEY_EMAIL) ?: intent.data
        ?.takeIf { it.scheme.equals(KEY_MAILTO, ignoreCase = true) }
        ?.encodedSchemeSpecificPart
        ?.substringBefore('?')
        ?.let { draftValue(Uri.decode(it)) }

    fun field(intent: Intent, name: String): String? =
        runCatching { draftValue(intent.getStringExtra(name)) }.getOrNull()

    private fun draftValue(value: String?): String? =
        value?.trim()?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
}
