package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Test
import org.fossify.commons.helpers.SORT_BY_FIRST_NAME
import org.fossify.commons.helpers.SORT_BY_SURNAME
import org.fossify.commons.helpers.SORT_DESCENDING
import org.fossify.commons.helpers.SORT_BY_DATE_CREATED
import org.fossify.commons.helpers.TAB_CONTACTS
import org.fossify.commons.helpers.TAB_FAVORITES
import org.fossify.commons.helpers.TAB_GROUPS
import org.fossify.commons.helpers.TAB_LAST_USED

class ContactsListStateTest {
    @Test fun hiddenStartupTabFallsBackToTheFirstVisibleTab() {
        val contactsAndGroups = TAB_CONTACTS or TAB_GROUPS
        assertEquals(0, startContactTabIndex(contactsAndGroups, TAB_FAVORITES, 1))
        assertEquals(1, startContactTabIndex(contactsAndGroups, TAB_GROUPS, 0))
        assertEquals(0, startContactTabIndex(TAB_FAVORITES or TAB_GROUPS, TAB_CONTACTS, 1))
        assertEquals(0, startContactTabIndex(0, TAB_GROUPS, 2))
    }

    @Test fun lastUsedStartupPageStaysWithinTheVisiblePager() {
        val contactsAndGroups = TAB_CONTACTS or TAB_GROUPS
        assertEquals(1, startContactTabIndex(contactsAndGroups, TAB_LAST_USED, 6))
        assertEquals(0, startContactTabIndex(contactsAndGroups, TAB_LAST_USED, -1))
        assertEquals(1, startContactTabIndex(contactsAndGroups, TAB_LAST_USED, 1))
    }

    @Test fun changingNameDisplayPreservesExplicitSortModeAndDirection() {
        assertEquals(SORT_BY_SURNAME or SORT_DESCENDING, nameDisplaySorting(SORT_BY_FIRST_NAME or SORT_DESCENDING, true))
        assertEquals(SORT_BY_FIRST_NAME, nameDisplaySorting(SORT_BY_SURNAME, false))
        val newestFirst = SORT_BY_DATE_CREATED or SORT_DESCENDING
        assertEquals(newestFirst, nameDisplaySorting(newestFirst, true))
        assertEquals(newestFirst, nameDisplaySorting(newestFirst, false))
    }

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

    @Test fun sameNormalizedQueryDoesNotStartDuplicateWorker() {
        val state = ContactsListState()
        assertTrue(state.search("  Ana  Maria "))
        assertFalse(state.search("Ana Maria"))
        assertTrue(state.search("Ana"))
        state.closeSearch()
        assertTrue(state.search("Ana"))
    }

    @Test fun focusIntentSurvivesSameQueryRefreshAndRunsOnlyOnce() {
        val pending = PendingSearchFocus()
        var run = 0
        pending.request("Sam") { run++ }
        pending.keepOnly("Sam")
        pending.keepOnly("Sam")
        assertNull(pending.take("old"))
        pending.take("Sam")?.invoke()
        assertNull(pending.take("Sam"))
        assertEquals(1, run)
    }

    @Test fun staleFocusIsNotRestoredByReturningToAnOldQuery() {
        val pending = PendingSearchFocus()
        pending.request("Sam") { fail("stale focus request") }
        pending.keepOnly("new")
        assertNull(pending.take("Sam"))
        pending.request("new") { fail("closed search focus request") }
        pending.keepOnly(null)
        assertNull(pending.take("new"))
    }

    @Test fun formattedAndLongPhoneSearchDoesNotRequireAnInteger() {
        assertEquals("+1 (718) 555-1212", ContactsListState.phoneQuery("+1 (718) 555-1212"))
        assertEquals("12345678901234567890123", ContactsListState.phoneQuery("12345678901234567890123"))
        assertNull(ContactsListState.phoneQuery("+()"))
        assertNull(ContactsListState.phoneQuery("Sam 123"))
    }

    @Test fun localizedDecimalDigitsUseTheSamePhoneLookupAsAscii() {
        assertEquals("+1 (234) 56-78", ContactsListState.phoneQuery("+١ (۲۳۴) ５６-٧٨"))
        assertEquals("0123", ContactsListState.phoneQuery("०१२३"))
        assertNull(ContactsListState.phoneQuery("Sam ١٢٣"))
        assertNull(ContactsListState.phoneQuery("²"))
    }

    @Test fun olderGroupQueryCannotReplaceNewerGroups() {
        val state = ContactsListState()
        val old = state.beginGroups()
        val current = state.beginGroups()
        assertFalse(state.isCurrentGroups(old))
        assertTrue(state.isCurrentGroups(current))
    }
    @Test fun deliveredSearchResultsNeverActOnStaleDpadIntent() {
        assertTrue(SearchResultFocus.isCurrent(4, 4, true, true, true, true))
        assertFalse(SearchResultFocus.isCurrent(4, 5, true, true, true, true))
        assertFalse(SearchResultFocus.isCurrent(4, 4, false, true, true, true))
        assertFalse(SearchResultFocus.isCurrent(4, 4, true, false, true, true))
        assertFalse(SearchResultFocus.isCurrent(4, 4, true, true, false, true))
        assertFalse(SearchResultFocus.isCurrent(4, 4, true, true, true, false))
    }
}
