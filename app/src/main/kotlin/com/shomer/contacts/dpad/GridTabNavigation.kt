package com.shomer.contacts.dpad

/** Favorites uses a uniform grid, but the final row often has empty columns. */
internal object GridTabNavigation {
    enum class Step { WITHIN_ROW, TAB_EDGE, UNKNOWN_POSITION }

    /** Tabs and grid children are logically ordered from layout Start toward End. */
    fun indexDelta(left: Boolean, rtl: Boolean): Int = if (left xor rtl) -1 else 1

    fun horizontalStep(position: Int, itemCount: Int, spanCount: Int, left: Boolean, rtl: Boolean): Step {
        if (spanCount <= 1 || position !in 0 until itemCount) return Step.UNKNOWN_POSITION
        val neighbor = position + indexDelta(left, rtl)
        return if (neighbor in 0 until itemCount && neighbor / spanCount == position / spanCount) {
            Step.WITHIN_ROW
        } else {
            Step.TAB_EDGE
        }
    }
}
