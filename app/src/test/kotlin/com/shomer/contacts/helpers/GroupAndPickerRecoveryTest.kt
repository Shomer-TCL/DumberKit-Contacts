package com.shomer.contacts.helpers

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], manifest = Config.NONE)
class GroupAndPickerRecoveryTest {
    private val ada = GroupRosterProof.Member(6, 7, false, "Ada", listOf("123" to true), listOf("a@example.test"))
    private val other = GroupRosterProof.Member(9, 10, false, "Bela", emptyList(), emptyList())

    @Test fun restoredRingtoneProofStaysBoundToExactlyTheOriginalGroupRoster() {
        val proof = GroupRosterProof.capture(10, listOf(ada, other))!!
        assertEquals(proof, GroupRosterProof.restore(10, proof.digest))
        assertEquals(proof, GroupRosterProof.capture(10, listOf(other, ada)))
        assertNotEquals(proof, GroupRosterProof.capture(11, listOf(ada, other)))
        assertNotEquals(proof, GroupRosterProof.capture(10, listOf(ada)))
        assertNotEquals(proof, GroupRosterProof.capture(10, listOf(ada.copy(aggregateId = 33), other)))
        assertNotEquals(proof, GroupRosterProof.capture(10, listOf(ada.copy(phones = listOf("123" to false)), other)))
        assertNull(GroupRosterProof.restore(10, "invalid"))
        assertNull(GroupRosterProof.capture(10, listOf(ada, ada.copy(name = "Duplicate ID"))))
        assertFalse(proof.digest.contains("a@example.test"))
    }

    @Test fun removedMembershipAbortsBeforeAnyRingtoneUpdate() {
        val provider = object : FixtureProvider() {
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
                val cursor = MatrixCursor(projection ?: arrayOf("_id"))
                when (uri) {
                    Groups.CONTENT_URI, ContactsContract.RawContacts.CONTENT_URI -> cursor.addRow(arrayOf(1))
                    Data.CONTENT_URI -> {
                        assertArrayEquals(arrayOf("6", "vnd.android.cursor.item/group_membership", "10"), selectionArgs)
                        // The raw contact left this group after foreground validation.
                    }
                    else -> error("Unexpected URI: $uri")
                }
                return cursor
            }
        }
        val revision = ContactRevision(6, 3, 7, EditorAccount("name", "type"))
        val ops = groupRingtoneOperations(10, revision, "content://media/ringtone/2")!!
        assertEquals("content://com.android.contacts/contacts/7", ops.last().uri.toString())
        assertTrue(runCatching { provider.applyBatch(ops) }.isFailure)
        assertEquals(0, provider.updates)
    }

    @Test fun pickerGrantsOnlyOneItemAndKeepsFieldAndContactGrantsSeparate() {
        val phone = Uri.parse("content://com.android.contacts/data/3")
        val contact = Uri.parse("content://com.android.contacts/contacts/lookup/named-key/7")
        val result = LiveContactPicker.readResult(phone, Phone.CONTENT_ITEM_TYPE)!!
        assertEquals(phone, result.data)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, result.flags)
        assertNull(result.clipData)
        assertNotNull(LiveContactPicker.readResult(contact, null))
        assertNull(LiveContactPicker.readResult(contact, Email.CONTENT_ITEM_TYPE))
        assertNull(LiveContactPicker.readResult(phone, null))
        for (uri in listOf("content://com.android.contacts/data", "content://com.android.contacts/data/3?directory=5",
            "content://evil.provider/data/3", "file:///data/3", "content://com.android.contacts/data/0")) {
            assertNull(LiveContactPicker.readResult(Uri.parse(uri), Phone.CONTENT_ITEM_TYPE))
        }
    }

    @Test fun fieldGrantRejectsChangedVersionTypeAndAggregateAndNeverFallsBack() {
        val provider = object : FixtureProvider() {
            var version = 8
            var mime = Phone.CONTENT_ITEM_TYPE
            var aggregate = 7
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
                val cursor = MatrixCursor(requireNotNull(projection))
                when (uri.pathSegments.first()) {
                    "raw_contacts" -> cursor.addRow(arrayOf(9, 7, "name", "type", null, 0))
                    "data" -> cursor.addRow(arrayOf(3, 6, aggregate, mime, version, "123"))
                    else -> error("Unexpected URI: $uri")
                }
                return cursor
            }
        }
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
        val picker = LiveContactPicker(RuntimeEnvironment.getApplication())
        val expected = LiveContactPicker.Field(3, 8, "123")
        assertEquals("content://com.android.contacts/data/3", picker.fieldUri(expected, 6, 7, Phone.CONTENT_ITEM_TYPE).toString())
        provider.version = 9
        assertNull(picker.fieldUri(expected, 6, 7, Phone.CONTENT_ITEM_TYPE))
        provider.version = 8
        provider.mime = Email.CONTENT_ITEM_TYPE
        assertNull(picker.fieldUri(expected, 6, 7, Phone.CONTENT_ITEM_TYPE))
        provider.mime = Phone.CONTENT_ITEM_TYPE
        provider.aggregate = 11
        assertNull(picker.fieldUri(expected, 6, 7, Phone.CONTENT_ITEM_TYPE))
    }

    @Test fun wholeContactGrantUsesTheVerifiedLookupAndRejectsChangedIdentity() {
        val provider = object : FixtureProvider() {
            var resolvedAggregate = 7
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
                val cursor = MatrixCursor(requireNotNull(projection))
                when (uri.pathSegments) {
                    listOf("raw_contacts", "6") -> cursor.addRow(arrayOf(9, 7, "name", "type", null, 0))
                    listOf("contacts", "7") -> cursor.addRow(arrayOf(7, "lookup-key"))
                    listOf("contacts", "lookup", "lookup-key", "7") -> cursor.addRow(arrayOf(resolvedAggregate))
                    else -> error("Unexpected URI: $uri")
                }
                return cursor
            }
        }
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
        val picker = LiveContactPicker(RuntimeEnvironment.getApplication())
        assertEquals("content://com.android.contacts/contacts/lookup/lookup-key/7", picker.contactUri(6, 7).toString())
        provider.resolvedAggregate = 11
        assertNull(picker.contactUri(6, 7))
    }

    private abstract class FixtureProvider : ContentProvider() {
        var updates = 0
        override fun onCreate() = true
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun getType(uri: Uri): String? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int { updates++; return 1 }
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
    }
}
