package com.shomer.contacts

import com.shomer.contacts.dpad.GridTabNavigation
import com.shomer.contacts.dpad.GridTabNavigation.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class GridTabNavigationTest {
    @Test fun partialFinalRowSwitchesTabsFromTheLastOccupiedColumn() {
        assertEquals(Step.WITHIN_ROW, step(3, count = 5))
        assertEquals(Step.TAB_EDGE, step(4, count = 5))
        assertEquals(Step.WITHIN_ROW, step(4, count = 5, left = true))
        assertEquals(Step.TAB_EDGE, step(3, count = 4))
        assertEquals(Step.TAB_EDGE, step(3, count = 4, left = true))
    }

    @Test fun occupiedColumnsDoNotWrapToTheNextRow() {
        assertEquals(Step.WITHIN_ROW, step(1, count = 6))
        assertEquals(Step.TAB_EDGE, step(2, count = 6))
        assertEquals(Step.TAB_EDGE, step(3, count = 6, left = true))
    }

    @Test fun rtlUsesPhysicalArrowDirectionAndTheOccupiedEdge() {
        assertEquals(Step.TAB_EDGE, step(4, count = 5, left = true, rtl = true))
        assertEquals(Step.WITHIN_ROW, step(4, count = 5, rtl = true))
        assertEquals(Step.TAB_EDGE, step(3, count = 5, rtl = true))
    }

    @Test fun unboundAndOutOfRangePositionsAreNotTabEdges() {
        assertEquals(Step.UNKNOWN_POSITION, step(-1, count = 5))
        assertEquals(Step.UNKNOWN_POSITION, step(5, count = 5))
        assertEquals(Step.UNKNOWN_POSITION, step(0, count = 0))
    }

    private fun step(position: Int, count: Int, left: Boolean = false, rtl: Boolean = false) =
        GridTabNavigation.horizontalStep(position, count, spanCount = 3, left, rtl)

    @Test fun threeTabsUseTheSameVisualDirectionAsGridRows() {
        assertEquals(-1, GridTabNavigation.indexDelta(left = true, rtl = false))
        assertEquals(1, GridTabNavigation.indexDelta(left = false, rtl = false))
        assertEquals(1, GridTabNavigation.indexDelta(left = true, rtl = true))
        assertEquals(-1, GridTabNavigation.indexDelta(left = false, rtl = true))
        // The middle tab must approach opposite neighbors under mirrored layouts;
        // with only two tabs, wrapping could mask this bug.
        assertEquals(0, 1 + GridTabNavigation.indexDelta(left = true, rtl = false))
        assertEquals(2, 1 + GridTabNavigation.indexDelta(left = true, rtl = true))
    }
}
