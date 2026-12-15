package com.shomer.contacts.helpers

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import org.fossify.commons.helpers.KEY_PHONE
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], manifest = Config.NONE)
class ContactPrefillTest {
    @Test fun structuredDataUsesPhoneMimeRatherThanTheFirstDataRow() {
        fun row(mime: String, value: String) = ContentValues().apply {
            put(ContactsContract.Data.MIMETYPE, mime)
            put(ContactsContract.Data.DATA1, value)
        }

        val intent = Intent(Intent.ACTION_INSERT_OR_EDIT)
            .putParcelableArrayListExtra(ContactsContract.Intents.Insert.DATA, arrayListOf(
                row(Email.CONTENT_ITEM_TYPE, "example@example.test"),
                row(Phone.CONTENT_ITEM_TYPE, " "),
                row(Phone.CONTENT_ITEM_TYPE, "555-0105"),
            ))
        assertEquals("555-0105", ContactPrefill.phone(intent))
        assertEquals("555-0106", ContactPrefill.phone(intent.putExtra(KEY_PHONE, "555-0106")))
        assertNull(ContactPrefill.phone(Intent().putParcelableArrayListExtra(
            ContactsContract.Intents.Insert.DATA, arrayListOf(row(Email.CONTENT_ITEM_TYPE, "example@example.test")))))
    }

    @Test fun parsesOnlyTheMailtoAddressBeforeQueryAndKeepsEncodedPlus() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("MAILTO:demo%2Btag@example.test?subject=sample"))
        assertEquals("demo+tag@example.test", ContactPrefill.email(intent))
        assertEquals("other@example.test", ContactPrefill.email(intent.putExtra(KEY_EMAIL, "other@example.test")))
        assertNull(ContactPrefill.email(Intent(Intent.ACTION_VIEW, Uri.parse("mailto:?subject=sample"))))
        assertNull(ContactPrefill.email(Intent(Intent.ACTION_VIEW, Uri.parse("mailto:demo%0A@example.test"))))
    }
}
