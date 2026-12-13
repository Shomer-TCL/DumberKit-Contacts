package com.shomer.contacts

import android.view.KeyEvent
import com.shomer.contacts.dpad.ContactPress
import com.shomer.contacts.dpad.FocusedContactPress
import com.shomer.contacts.dpad.FocusedContactPress.Result
import com.shomer.contacts.dpad.isFreshContactPress
import org.junit.Assert.*
import org.junit.Test

class ContactPressTest {
    @Test fun heldDigitsAndCallKeysDoNotRepeatTheirActions() {
        assertTrue(isFreshContactPress(KeyEvent.ACTION_DOWN, 0, false))
        assertFalse(isFreshContactPress(KeyEvent.ACTION_DOWN, 1, false))
        assertFalse(isFreshContactPress(KeyEvent.ACTION_UP, 0, false))
        assertFalse(isFreshContactPress(KeyEvent.ACTION_DOWN, 0, true))
    }

    @Test fun onlyMatchingOkReleaseCanMoveFocusWithoutSelecting() {
        val state = ContactPress()
        val press = ContactPress.Identity(23, 55, 1)
        state.begin(press)
        assertTrue(state.consumes(press))
        assertEquals(ContactPress.End.IGNORE, state.release(press.copy(downTime = 44), false, true))
        assertEquals(ContactPress.End.CONFIRM, state.release(press, false, true))
        assertEquals(ContactPress.End.IGNORE, state.release(press, false, true))
    }

    @Test fun cancelledAndInterruptedPressesNeverMoveFocus() {
        val state = ContactPress()
        val press = ContactPress.Identity(23, 55, 1)
        state.begin(press)
        assertEquals(ContactPress.End.CONSUMED, state.release(press, false, false))
        state.begin(press)
        assertEquals(ContactPress.End.CONSUMED, state.release(press, true, true))
    }
    @Test fun auxiliaryOkCannotClickOrLongClickAnotherView() {
        val state = FocusedContactPress<Any>()
        val press = ContactPress.Identity(23, 55, 1)
        val original = Any()
        val different = Any()
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_DOWN, 0, false, original))
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_DOWN, 1, false, different))
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_UP, 0, false, original))
    }

    @Test fun confirmationNeverActivatesWhenFocusLeavesAndReturnsBeforeRelease() {
        val state = FocusedContactPress<Any>()
        val press = ContactPress.Identity(23, 55, 1)
        val confirm = Any()
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_DOWN, 0, false, confirm))
        state.cancel()
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_UP, 0, false, confirm))
    }

    @Test fun auxiliaryOkLongClicksOnlyOnceAndDiscardsWrongOrCancelledRelease() {
        val state = FocusedContactPress<Any>()
        val press = ContactPress.Identity(23, 55, 1)
        val target = Any()
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_DOWN, 0, false, target))
        assertEquals(Result.CONSUME, state.handle(press.copy(device = 2), KeyEvent.ACTION_UP, 0, false, target))
        assertEquals(Result.HOLD, state.handle(press, KeyEvent.ACTION_DOWN, 1, false, target))
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_DOWN, 2, false, target))
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_UP, 0, false, target))
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_DOWN, 0, false, target))
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_UP, 0, true, target))
        assertEquals(Result.CONSUME, state.handle(press, KeyEvent.ACTION_DOWN, 0, false, target))
        assertEquals(Result.CLICK, state.handle(press, KeyEvent.ACTION_UP, 0, false, target))
    }
}
