package com.shomer.contacts.helpers

import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import org.fossify.commons.helpers.TAB_CONTACTS
import org.fossify.commons.helpers.TAB_FAVORITES
import org.fossify.commons.helpers.TAB_GROUPS
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], manifest = Config.NONE)
class ContactsSecondPassTest {
    @Test fun groupCreationIgnoresRepeatedAndInactiveSubmissions() {
        val submission = com.shomer.contacts.dialogs.GroupCreationSubmission()
        assertFalse(submission.begin(dialogActive = false))
        assertTrue(submission.begin(dialogActive = true))
        assertFalse(submission.begin(dialogActive = true))
        assertFalse(submission.begin(dialogActive = false))
        assertTrue(com.shomer.contacts.dialogs.GroupCreationSubmission().begin(dialogActive = true))
    }

    @Test fun pickerAlwaysShowsContactsAndKeepsTabsAligned() {
        assertEquals(listOf(TAB_CONTACTS), ContactPickerPolicy.tabs(TAB_GROUPS))
        assertEquals(listOf(TAB_CONTACTS, TAB_FAVORITES), ContactPickerPolicy.tabs(TAB_FAVORITES or TAB_GROUPS))
    }

    @Test fun pickerRecognizesTypeOnlyAndUriBasedPhoneAndEmailRequests() {
        assertEquals(Phone.CONTENT_ITEM_TYPE, ContactPickerPolicy.fieldType(null, Phone.CONTENT_TYPE))
        assertEquals(Phone.CONTENT_ITEM_TYPE, ContactPickerPolicy.fieldType(null, "vnd.android.cursor.dir/phone"))
        assertEquals(Email.CONTENT_ITEM_TYPE, ContactPickerPolicy.fieldType(null, Email.CONTENT_TYPE))
        assertEquals(Phone.CONTENT_ITEM_TYPE, ContactPickerPolicy.fieldType(Phone.CONTENT_URI, null))
        assertEquals(Email.CONTENT_ITEM_TYPE, ContactPickerPolicy.fieldType(Email.CONTENT_URI, null))
        assertNull(ContactPickerPolicy.fieldType(null, "vnd.android.cursor.dir/contact"))
    }

    @Test fun unsupportedOrMismatchedPickerNeverBecomesAWholeContactGrant() {
        assertEquals(Phone.CONTENT_ITEM_TYPE, ContactPickerPolicy.fieldType(null, Phone.CONTENT_ITEM_TYPE))
        assertTrue(ContactPickerPolicy.supports(Phone.CONTENT_URI, Phone.CONTENT_ITEM_TYPE))
        assertTrue(ContactPickerPolicy.supports(null, "vnd.android.cursor.dir/contact"))
        assertFalse(ContactPickerPolicy.supports(Phone.CONTENT_URI, Email.CONTENT_TYPE))
        assertFalse(ContactPickerPolicy.supports(android.net.Uri.parse("content://untrusted/contacts"), "vnd.android.cursor.dir/contact"))
        assertFalse(ContactPickerPolicy.supports(null, "text/plain"))
    }

    @Test fun pickingNeverReturnsPrivateOrWrongFieldContactsButEditingStillCan() {
        assertFalse(ContactPickerPolicy.canShow(true, true, null, true, true))
        assertFalse(ContactPickerPolicy.canShow(true, false, Phone.CONTENT_ITEM_TYPE, false, true))
        assertFalse(ContactPickerPolicy.canShow(true, false, Email.CONTENT_ITEM_TYPE, true, false))
        assertTrue(ContactPickerPolicy.canShow(true, false, Email.CONTENT_ITEM_TYPE, false, true))
        assertTrue(ContactPickerPolicy.canShow(false, true, null, false, false))
    }

    @Test fun overlappingRefreshesPreserveAllRequestedTabs() {
        val queue = RefreshQueue()
        assertTrue(queue.begin(TAB_CONTACTS))
        assertFalse(queue.begin(TAB_GROUPS))
        assertFalse(queue.begin(TAB_FAVORITES))
        assertEquals(TAB_GROUPS or TAB_FAVORITES, queue.complete())
        assertTrue(queue.begin(TAB_CONTACTS or TAB_GROUPS or TAB_FAVORITES))
        assertEquals(0, queue.complete())
    }

    @Test fun letterGridKeepsLatinAndGivesHebrewItsOwnGroups() {
        assertEquals("כ", ContactJumpLetters.group("ך"))
        assertEquals("י", ContactJumpLetters.group("ײ"))
        assertEquals("ו", ContactJumpLetters.group("ױ"))
        assertEquals("A", ContactJumpLetters.group("a"))
        assertEquals("E", ContactJumpLetters.group("É"))
        assertEquals("E", ContactJumpLetters.group("E\u0301"))
        assertEquals("C", ContactJumpLetters.group("ç"))
        assertEquals("#", ContactJumpLetters.group("Ж"))
        assertEquals("#", ContactJumpLetters.group("9"))
        assertEquals(listOf("א", "כ", "ת", "#"), ContactJumpLetters.grid(setOf("ת", "#", "כ", "א")).drop(26))
        assertEquals(26, ContactJumpLetters.grid(emptySet()).size)
    }

    @Test fun pickerSelectionKeepsPrivateAndPublicRowsWithSameIdIndependent() {
        val system = 7 to false
        val privateRow = 7 to true
        val selection = ContactSelection(listOf(privateRow))
        assertFalse(selection.contains(system))
        assertTrue(selection.contains(privateRow))
        assertTrue(selection.toggle(system))
        assertFalse(selection.toggle(privateRow))
        assertEquals(listOf(system) to listOf(privateRow), ContactSelection.diff(listOf(privateRow), listOf(system)) { it })
    }

    @Test fun contactSelectionDoesNotTreatAChangedLabelAsDifferentMembership() {
        val original = (7 to false) to "Old name"
        val renamed = (7 to false) to "New name"
        val (added, removed) = ContactSelection.diff(listOf(original), listOf(renamed)) { it.first }
        assertTrue(added.isEmpty())
        assertTrue(removed.isEmpty())
    }

    @Test fun confirmedGroupDeletionUsesSnapshotAndCountsOnlyProviderSuccess() {
        val selected = mutableListOf(12L, 17L)
        val batch = ContactChangeBatch(selected)
        selected.clear()
        selected.add(99L)
        assertTrue(batch.begin())
        assertFalse(batch.begin())
        val attempted = mutableListOf<Long>()
        val outcomes = batch.apply { attempted.add(it); it == 12L }
        assertEquals(listOf(12L, 17L), attempted)
        assertEquals(ContactChangeBatch.Result(1, 1), outcomes)
    }

    @Test fun contactAdapterKeysSeparateOverlappingPrivateAndSystemIds() {
        val keys = ContactSelectionKeys()
        val system = keys.key(27, false)
        val local = keys.key(27, true)
        assertNotEquals(system, local)
        assertNotEquals(system, keys.key(Int.MAX_VALUE, false))
        assertEquals(system, keys.key(27, false))
        assertEquals(local, keys.key(27, true))
    }

    @Test fun membershipPickerDoesNotRemoveRowsItCannotDisplay() {
        val undisplayedPrivate = 1 to true
        val removedVisible = 1 to false
        val addedVisible = 2 to false
        val (added, removed) = ContactSelection.diffVisible(
            listOf(undisplayedPrivate, removedVisible),
            listOf(addedVisible),
            listOf(addedVisible, removedVisible),
        ) { it }
        assertEquals(listOf(addedVisible), added)
        assertEquals(listOf(removedVisible), removed)
    }

    @Test fun groupSelectionKeysKeepDifferentLongIdsThatShareTheSameLowBits() {
        val keys = GroupSelectionKeys()
        val small = keys.key(1L)
        val large = keys.key(0x1_0000_0001L)
        assertTrue(small != large)
        assertEquals(small, keys.key(1L))
        assertEquals(large, keys.key(0x1_0000_0001L))
        assertEquals(null, keys.key(null))
    }
}
