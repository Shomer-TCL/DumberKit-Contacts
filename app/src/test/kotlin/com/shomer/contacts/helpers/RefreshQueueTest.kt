package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Test

class RefreshQueueTest {
    @Test fun overlappingRefreshesPreserveAllRequestedTabs() {
        val queue = RefreshQueue()
        val first = checkNotNull(queue.begin(1))
        assertNull(queue.begin(2))
        assertNull(queue.begin(4))
        val next = checkNotNull(queue.complete(first))
        assertFalse(next.publish)
        assertEquals(7, next.refreshMask)
        val following = checkNotNull(queue.begin(next.refreshMask, next.nextTimeoutReplay))
        assertEquals(RefreshQueue.Completion(true, 0, true), queue.complete(following))
    }

    @Test fun timedOutLoadKeepsSlotAndOffersOneCoalescedReplayOnlyAfterCallback() {
        val queue = RefreshQueue()
        val first = checkNotNull(queue.begin(1))
        assertNull(queue.begin(2))
        assertTrue(queue.deadlineExpired(first))
        assertNull(queue.begin(4))
        val expired = checkNotNull(queue.complete(first))
        assertEquals(RefreshQueue.Completion(false, 7, false), expired)

        val replay = checkNotNull(queue.begin(expired.refreshMask, expired.nextTimeoutReplay))
        assertNull(queue.complete(first))
        assertFalse(queue.deadlineExpired(first))
        assertTrue(queue.deadlineExpired(replay))
        assertNull(queue.begin(8))
        assertEquals(RefreshQueue.Completion(false, 0, false), queue.complete(replay))
        val explicit = checkNotNull(queue.begin(16))
        assertEquals(31, explicit.mask)
        assertTrue(checkNotNull(queue.complete(explicit)).publish)
    }

    @Test fun timeoutWithoutQueuedWorkDoesNotPublishOrAutomaticallyRetry() {
        val queue = RefreshQueue()
        val request = checkNotNull(queue.begin(1))
        assertTrue(queue.deadlineExpired(request))
        assertEquals(RefreshQueue.Completion(false, 0, true), queue.complete(request))
    }

    @Test fun leavingScreenReleasesAllWorkWithoutAcceptingLateCallbacks() {
        val queue = RefreshQueue()
        val request = checkNotNull(queue.begin(1))
        assertNull(queue.begin(2))
        queue.close()
        assertNull(queue.begin(4))
        assertNull(queue.complete(request))
        assertFalse(queue.deadlineExpired(request))
    }

    @Test fun aProviderThatNeverRepliesCannotStartAnotherReadEvenAfterMultipleRequests() {
        val queue = RefreshQueue()
        val hung = checkNotNull(queue.begin(1))
        assertTrue(queue.deadlineExpired(hung))
        repeat(100) { assertNull(queue.begin(2)) }
        assertFalse(queue.deadlineExpired(hung)) // No repeated resolution or timeout announcements.
        queue.close()
        assertNull(queue.complete(hung))
    }
}
