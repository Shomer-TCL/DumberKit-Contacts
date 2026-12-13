package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Test

class ScopedContactRowsTest {
    private fun phone(number: String, label: String, default: Int = 0) =
        EditableDataRow("phone", mapOf("data1" to number, "data3" to label, "is_primary" to default))

    @Test fun editsBothFieldsWithoutReplacingRowsOrWritingHiddenCells() {
        val home = phone("100", "Home", 1)
        val work = phone("100", "Work")
        val providerHome = StoredEditableRow(12, 8,
            mapOf("data1" to "100", "data3" to "Home", "is_primary" to "1", "data_sync1" to "home-token"))
        val providerWork = StoredEditableRow(41, 3,
            mapOf("data1" to "100", "data3" to "Work", "is_primary" to "0", "data_sync1" to "work-token"))
        val changes = planEditableRowChanges(listOf(home, work), listOf(phone("200", "Work", 1), phone("101", "Home")),
            listOf(1, 0), listOf(providerWork, providerHome))
        assertEquals(listOf(
            EditableRowChange.Update(providerHome, mapOf("data1" to "101", "is_primary" to 0)),
            EditableRowChange.Update(providerWork, mapOf("data1" to "200", "is_primary" to 1))
        ), changes)
    }

    @Test fun editingNameOnlyDoesNotWriteAPhoneticOrSyncColumn() {
        val provider = StoredEditableRow(7, 6, mapOf("data2" to "Ada", "data7" to "hidden-phonetic", "data_sync2" to "adapter"))
        val before = EditableDataRow("name", mapOf("data2" to "Ada", "data3" to ""))
        val after = EditableDataRow("name", mapOf("data2" to "Adah", "data3" to ""))
        assertEquals(listOf(EditableRowChange.Update(provider, mapOf("data2" to "Adah"))),
            planEditableRowChanges(listOf(before), listOf(after), listOf(0), listOf(provider)))
    }

    @Test fun exactDuplicateNumbersAreNeverDetachedFromAmbiguousMetadata() {
        val old = phone("100", "Home")
        val cells = mapOf("data1" to "100", "data3" to "Home", "is_primary" to "0")
        val first = StoredEditableRow(1, 10, cells + ("data_sync1" to "one"))
        val second = StoredEditableRow(2, 10, cells + ("data_sync1" to "two"))
        assertTrue(runCatching {
            planEditableRowChanges(listOf(old, old), listOf(old), listOf(0), listOf(first, second))
        }.isFailure)
        assertTrue(planEditableRowChanges(listOf(old, old), listOf(old, old), listOf(1, 0), listOf(first, second)).isEmpty())
    }

    @Test fun newRowHasNoOriginAndRemovingAnotherTargetsOnlyItsExactVersionedId() {
        val old = phone("100", "Home")
        val fresh = phone("200", "Home")
        val stored = StoredEditableRow(7, 12, mapOf("data1" to "100", "data3" to "Home", "is_primary" to "0"))
        assertEquals(listOf(EditableRowChange.Remove(stored), EditableRowChange.Insert(fresh)),
            planEditableRowChanges(listOf(old), listOf(fresh), listOf(null), listOf(stored)))
        assertTrue(runCatching {
            planEditableRowChanges(listOf(old), listOf(fresh), listOf(0), listOf(stored.copy(cells = emptyMap())))
        }.isFailure)
    }
}
