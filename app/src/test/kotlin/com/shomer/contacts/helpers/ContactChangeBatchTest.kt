package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Test

class ContactChangeBatchTest {
    @Test fun confirmedRowsStayTheSameAfterTheVisibleSelectionChanges() {
        val selected = arrayListOf(10, 11)
        val confirmation = ContactChangeBatch(selected)
        selected.clear()
        selected.add(99)
        assertTrue(confirmation.begin())
        val touched = arrayListOf<Int>()
        assertEquals(ContactChangeBatch.Result(2, 0), confirmation.apply { touched.add(it) })
        assertEquals(listOf(10, 11), touched)
        assertFalse(confirmation.begin())
    }

    @Test fun silentSelectionIsAWriteNotACancellation() {
        assertEquals("", ContactChangeBatch.ringtoneValue(null))
        assertEquals("content://tones/test", ContactChangeBatch.ringtoneValue("content://tones/test"))
    }

    @Test fun failedAndThrowingWritesDoNotPreventOtherSelectedWrites() {
        val batch = ContactChangeBatch(listOf(1, 2, 3))
        assertTrue(batch.begin())
        val result = batch.apply { when (it) { 1 -> false; 2 -> error("provider offline"); else -> true } }
        assertEquals(ContactChangeBatch.Result(1, 2), result)
    }
}
