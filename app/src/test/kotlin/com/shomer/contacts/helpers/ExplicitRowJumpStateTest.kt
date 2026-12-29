package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Test

class ExplicitRowJumpStateTest {
    @Test fun firstJumpRemainsFirstAcrossPreparedInsertions() {
        val adapter=Any()
        val jump=ExplicitRowJumpState(adapter,9L,true,42L,100L)
        assertTrue(jump.canContinue(adapter,9L,true,101L))
        val before=listOf(42L,43L)
        assertEquals(0,jump.target(before.size,before::get))
        val after=listOf(11L,42L,43L)
        assertEquals(0,jump.target(after.size,after::get))
        assertEquals(-1,jump.target(0) { error("nothing to read") })
    }

    @Test fun letterJumpFollowsExactStableIdentityNotItsOldOrdinal() {
        val adapter=Any()
        val jump=ExplicitRowJumpState(adapter,2L,false,43L,10L)
        val moved=listOf(11L,42L,43L)
        assertEquals(2,jump.target(moved.size,moved::get))
        val gone=listOf(11L,42L)
        assertEquals(-1,jump.target(gone.size,gone::get))
        assertEquals(-1,ExplicitRowJumpState(adapter,2L,false,null,10L).target(moved.size,moved::get))
    }

    @Test fun explicitOwnerExpiresOrCancelsOnDifferentInputTabOrAdapter() {
        val adapter=Any()
        val jump=ExplicitRowJumpState(adapter,7L,true,null,100L)
        assertTrue(jump.canContinue(adapter,7L,true,3099L))
        assertFalse(jump.canContinue(adapter,7L,true,3100L))
        assertFalse(jump.canContinue(adapter,8L,true,101L))
        assertFalse(jump.canContinue(adapter,7L,false,101L))
        assertFalse(jump.canContinue(Any(),7L,true,101L))
        assertFalse(jump.canContinue(null,7L,true,101L))
        assertFalse(jump.canContinue(adapter,7L,true,99L))
    }

    @Test fun modalInitialWindowWaitButNoReacquisitionAfterLoss() {
        val jump=ExplicitRowJumpState(Any(),0L,true,null,0L)
        assertTrue(jump.acceptWindow(false))
        assertTrue(jump.acceptWindow(true))
        assertFalse(jump.acceptWindow(false))
        assertFalse(jump.acceptWindow(true))
    }

    @Test fun retriesAreBoundedEvenIfAdapterKeepsChanging() {
        val jump=ExplicitRowJumpState(Any(),0L,true,null,0L)
        repeat(3) { assertTrue(jump.claimAttempt()) }
        assertFalse(jump.claimAttempt())
        assertFalse(jump.claimAttempt())
    }

    @Test fun listFocusOwnershipDoesNotStealNewExternalFocus() {
        val oldRow=Any()
        val newRow=Any()
        val outside=Any()
        val owner=ExplicitJumpFocusOwner(oldRow,true,true)
        assertTrue(owner.observe(null,false))
        assertTrue(owner.observe(newRow,true))
        assertFalse(owner.observe(outside,false))
        assertFalse(owner.observe(oldRow,true))
    }

    @Test fun modalCanReturnOnceBeforeExplicitAcquisitionButNotAfter() {
        val modalAnchor=Any()
        val toolbar=Any()
        val secondOutside=Any()
        val row=Any()
        val owner=ExplicitJumpFocusOwner(modalAnchor,false,false)
        assertTrue(owner.observe(null,false))
        assertTrue(owner.observe(toolbar,false))
        assertTrue(owner.observe(toolbar,false))
        assertTrue(owner.observe(row,true))
        assertFalse(owner.observe(toolbar,false))
        val beforeAcquisition=ExplicitJumpFocusOwner(modalAnchor,false,false)
        assertTrue(beforeAcquisition.observe(toolbar,false))
        assertFalse(beforeAcquisition.observe(secondOutside,false))
        val fromToolbar=ExplicitJumpFocusOwner(toolbar,true,false)
        assertTrue(fromToolbar.observe(toolbar,false))
        assertFalse(fromToolbar.observe(secondOutside,false))
    }

    @Test fun rowMoveOrSearchInvalidatesPendingDiffWithoutClearingNewerOne() {
        val rows=PreparedRowsGeneration()
        val old=rows.begin()
        assertTrue(rows.pending)
        rows.invalidate()
        assertFalse(rows.pending)
        assertFalse(rows.isCurrent(old))
        val newer=rows.begin()
        rows.finish(old)
        assertTrue(rows.pending)
        rows.finish(newer)
        assertFalse(rows.pending)
        assertTrue(rows.isCurrent(newer))
    }
}
