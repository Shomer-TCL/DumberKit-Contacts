package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Test

class ImportQueueFeedbackTest {
    @Test fun onlyUnchangedAttemptCanReportQueueFailure() {
        assertTrue(ImportQueueFeedback.applies(active = true, unchangedSinceEnqueue = true))
        assertFalse(ImportQueueFeedback.applies(active = true, unchangedSinceEnqueue = false))
        assertFalse(ImportQueueFeedback.applies(active = false, unchangedSinceEnqueue = true))
    }
}
