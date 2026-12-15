package com.shomer.contacts

import com.shomer.contacts.dpad.PickerSideNavigation
import com.shomer.contacts.dpad.PickerSideNavigation.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class PickerSideNavigationTest {
    @Test fun arrowsFollowTheSideActionsInEitherLayoutDirection() {
        for (rtl in listOf(false, true)) {
            assertEquals(Step.TO_ACTION, PickerSideNavigation.step(rtl, rtl, inList = true, onAction = false, hasRows = true))
            assertEquals(Step.PASS, PickerSideNavigation.step(!rtl, rtl, inList = true, onAction = false, hasRows = true))
            assertEquals(Step.TO_LIST, PickerSideNavigation.step(!rtl, rtl, inList = false, onAction = true, hasRows = true))
            assertEquals(Step.STAY, PickerSideNavigation.step(rtl, rtl, inList = false, onAction = true, hasRows = true))
        }
    }

    @Test fun emptyPickerKeepsTheSafeActionFocusedInEitherDirection() {
        for (rtl in listOf(false, true)) {
            for (left in listOf(false, true)) {
                assertEquals(Step.STAY, PickerSideNavigation.step(left, rtl, inList = false, onAction = true, hasRows = false))
            }
        }
    }
}
