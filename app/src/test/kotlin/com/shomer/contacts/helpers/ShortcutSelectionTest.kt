package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Test

class ShortcutSelectionTest {
    private data class Row(val id: Int)

    @Test fun onlyTheSameSingleSelectedRowCanCompletePinning() {
        val row = Row(7)
        assertTrue(isSameShortcutSelection(row, listOf(row)))
        assertFalse(isSameShortcutSelection(row, listOf(row.copy())))
        assertFalse(isSameShortcutSelection(row, emptyList()))
        assertFalse(isSameShortcutSelection(row, listOf(row, Row(8))))
    }
}
