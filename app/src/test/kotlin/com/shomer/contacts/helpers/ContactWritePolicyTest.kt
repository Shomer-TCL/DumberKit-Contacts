package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Test

class ContactWritePolicyTest {
    @Test fun onlyOneWriteStartsAndFailuresCanBeRetried() {
        val gate = ContactWriteGate()
        assertTrue(gate.begin())
        assertTrue(gate.active)
        assertFalse(gate.begin())
        gate.finish()
        assertFalse(gate.active)
        assertTrue(gate.begin())
    }

    @Test fun failedDestinationNeverDeletesOriginal() {
        var removed = false
        val result = moveContact(insert = { false }, removeOriginal = { removed = true; true })
        assertEquals(ContactWriteResult.FAILED, result)
        assertFalse(removed)
    }

    @Test fun partialMoveReportsThatACopyWasSaved() {
        assertEquals(ContactWriteResult.COPY_SAVED, moveContact({ true }, { false }))
        assertEquals(ContactWriteResult.COPY_SAVED, moveContact({ true }, { error("Provider stopped") }))
    }

    @Test fun successfulMoveWritesBeforeDeleting() {
        val order = mutableListOf<String>()
        val result = moveContact({ order.add("insert") }, { order.add("delete") })
        assertEquals(ContactWriteResult.SAVED, result)
        assertEquals(listOf("insert", "delete"), order)
    }

    @Test fun accountFallbackHandlesMissingAndEmptyAccounts() {
        assertEquals("main", resolveNewContactSource("main", listOf("", "main"), "private"))
        assertEquals("", resolveNewContactSource("missing", listOf("", "main"), "private"))
        assertEquals("private", resolveNewContactSource("missing", emptyList(), "private"))
    }
}
