package com.shomer.contacts.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportCheckpointTest {
    @Test fun providerRejectionCountsAsFailure() {
        val checkpoint = ImportCheckpoint().begin().finish(ImportOutcome.IMPORTED)
            .begin().finish(ImportOutcome.FAILED)
        assertEquals(2, checkpoint.next)
        assertEquals(1, checkpoint.imported)
        assertEquals(1, checkpoint.failed)
        assertEquals(0, checkpoint.uncertain)
        assertFalse(checkpoint.writing)
    }

    @Test fun restartBeforeAWriteKeepsTheNextCard() {
        val complete = ImportCheckpoint().begin().finish(ImportOutcome.IMPORTED)
        assertEquals(complete, complete.onRestart())
        assertEquals(1, complete.onRestart().next)
    }

    @Test fun restartDuringAWriteDoesNotReplayTheAmbiguousCard() {
        val inFlight = ImportCheckpoint().begin().finish(ImportOutcome.IMPORTED).begin()
        assertTrue(inFlight.writing)
        val recovered = inFlight.onRestart()
        assertEquals(2, recovered.next)
        assertEquals(1, recovered.imported)
        assertEquals(1, recovered.uncertain)
        assertEquals(recovered, recovered.onRestart())
    }

    @Test fun providerExceptionRemainsUncertainWithoutSkippingTheFollowingCard() {
        val recovered = ImportCheckpoint().begin().finish(ImportOutcome.UNCERTAIN)
            .begin().finish(ImportOutcome.IMPORTED)
        assertEquals(2, recovered.next)
        assertEquals(1, recovered.imported)
        assertEquals(0, recovered.failed)
        assertEquals(1, recovered.uncertain)
    }

    @Test fun rejectsCorruptOrOutOfBoundsJournalRatherThanReplaying() {
        assertTrue(ImportCheckpoint().isConsistent(0))
        assertTrue(ImportCheckpoint().begin().isConsistent(1))
        assertFalse(ImportCheckpoint().begin().isConsistent(0))
        assertFalse(ImportCheckpoint(next = 1).isConsistent(2))
        assertFalse(ImportCheckpoint(next = 3, imported = 3).isConsistent(2))
        assertFalse(ImportCheckpoint(next = 1, imported = 2, failed = -1).isConsistent(1))
        assertFalse(ImportCheckpoint(next = 0, imported = Int.MAX_VALUE, failed = Int.MAX_VALUE, uncertain = 2).isConsistent(2000))
    }

    @Test(expected = IllegalStateException::class)
    fun cannotAdvanceWithoutARecordedWrite() {
        ImportCheckpoint().finish(ImportOutcome.IMPORTED)
    }
}
