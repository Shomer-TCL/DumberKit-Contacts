package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Test

class ContactsListStateTest {
    @Test fun detectsOrderChangesAndRefreshesIdenticalDataWhenForced() {
        val state = ContactsListState()
        assertTrue(state.acceptSnapshot(listOf(1, 2), false))
        assertFalse(state.acceptSnapshot(listOf(1, 2), false))
        assertTrue(state.acceptSnapshot(listOf(2, 1), false))
        assertTrue(state.acceptSnapshot(listOf(2, 1), true))
    }

    @Test fun refreshedDataRetainsOnlyTheLatestActiveSearch() {
        val state = ContactsListState()
        state.search("  two    words ")
        state.acceptSnapshot(listOf(1), false)
        assertEquals("two words", state.query)
        state.search("new")
        state.acceptSnapshot(listOf(2), false)
        assertEquals("new", state.query)
        state.closeSearch()
        assertNull(state.query)
    }

    @Test fun formattedAndLongPhoneSearchDoesNotRequireAnInteger() {
        assertEquals("+1 (718) 555-1212", ContactsListState.phoneQuery("+1 (718) 555-1212"))
        assertEquals("12345678901234567890123", ContactsListState.phoneQuery("12345678901234567890123"))
        assertNull(ContactsListState.phoneQuery("+()"))
        assertNull(ContactsListState.phoneQuery("Sam 123"))
    }

    @Test fun olderGroupQueryCannotReplaceNewerGroups() {
        val state = ContactsListState()
        val old = state.beginGroups()
        val current = state.beginGroups()
        assertFalse(state.isCurrentGroups(old))
        assertTrue(state.isCurrentGroups(current))
    }
}
