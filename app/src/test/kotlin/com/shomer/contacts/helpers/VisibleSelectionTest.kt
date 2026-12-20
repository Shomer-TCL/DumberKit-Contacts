package com.shomer.contacts.helpers

import org.junit.Assert.assertEquals
import org.junit.Test

class VisibleSelectionTest {
    @Test fun preservesOnlyUnshownOriginalRowsAndAcceptsVisibleChanges() {
        val before = listOf(1L to "unavailable", 2L to "visible original")
        val visible = listOf(2L to "visible original", 3L to "new selection")
        assertEquals(listOf(1L to "unavailable", 3L to "new selection"),
            preserveInvisibleSelection(before, visible, listOf(3L to "new selection")) { it.first })
        assertEquals(before, preserveInvisibleSelection(before, emptyList(), emptyList()) { it.first })
    }
}
