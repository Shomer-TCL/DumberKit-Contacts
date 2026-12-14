package com.shomer.contacts.helpers

import org.junit.Assert.assertEquals
import org.junit.Test

class ContactSourceFilterStateTest {
    @Test fun switchBetweenComplementarySourcesAndKeepUnavailableAccountHidden() {
        val google = "same-name:com.google"
        val exchange = "same-name:com.exchange"
        val absent = "unavailable"
        val ignored = setOf(google, absent)
        val state = ContactSourceFilterState(setOf(google, exchange), ignored)
        assertEquals(setOf(exchange), state.initiallyVisible)
        assertEquals(setOf(exchange, absent), state.save(ignored, setOf(google)))
    }

    @Test fun unchangedRowsDoNotOverwriteVisibilityEditsMadeElsewhere() {
        val state = ContactSourceFilterState(setOf("one", "two"), setOf("two"))
        assertEquals(setOf("one", "three"), state.save(setOf("one", "three"), state.initiallyVisible))
    }

    @Test fun sourceThatWasNotDisplayedCannotBeEditedAccidentally() {
        val state = ContactSourceFilterState(setOf("listed"), emptySet())
        assertEquals(setOf("unknown"), state.save(setOf("unknown"), setOf("listed", "unknown")))
    }
}
