package com.shomer.contacts

import com.shomer.contacts.dpad.LetterKeyCycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LetterKeyCycleTest {
    @Test fun onlyConsecutiveOwnedFocusContinuesThroughAvailableLetters() {
        val cycle = LetterKeyCycle()
        val letters = listOf("A", "C")
        assertEquals("A", cycle.next(2, letters, "C"))
        assertEquals("C", cycle.next(2, letters, "A"))
        assertEquals("A", cycle.next(2, letters, "C"))
        assertEquals("A", cycle.next(2, letters, "C")) // Focus moved away from the cycle's target.
        cycle.reset() // A physical D-pad press breaks the sequence even if the same cell is focused.
        assertEquals("A", cycle.next(2, letters, "A"))
        assertEquals("C", cycle.next(2, letters, "A"))
    }

    @Test fun unavailableDigitResetsTheSequenceAndAnotherDigitStartsFirst() {
        val cycle = LetterKeyCycle()
        assertEquals("A", cycle.next(2, listOf("A", "B"), null))
        assertNull(cycle.next(3, emptyList(), null))
        assertEquals("A", cycle.next(2, listOf("A", "B"), "A"))
        assertEquals("D", cycle.next(3, listOf("D", "E"), "E"))
    }
}
