package com.shomer.contacts

import com.shomer.contacts.dpad.TabFocusRequest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabFocusRequestTest {
    @Test fun validDestinationGetsFocusOnlyOnce() {
        val focus = TabFocusRequest()
        val request = focus.begin(1)
        assertTrue(focus.consume(request, 1, true))
        assertFalse(focus.consume(request, 1, true))
    }

    @Test fun anotherPageOrLostWindowDiscardsRequest() {
        val focus = TabFocusRequest()
        val wrongPage = focus.begin(1)
        assertFalse(focus.consume(wrongPage, 0, true))
        assertFalse(focus.consume(wrongPage, 1, true))
        val lostWindow = focus.begin(1)
        assertFalse(focus.consume(lostWindow, 1, false))
        assertFalse(focus.consume(lostWindow, 1, true))
    }

    @Test fun cancellationCannotBeUndoneByReturningToTheSamePage() {
        val focus = TabFocusRequest()
        val first = focus.begin(1)
        focus.cancel()
        val latest = focus.begin(1)
        assertFalse(focus.consume(first, 1, true))
        assertTrue(focus.consume(latest, 1, true))
    }
}
