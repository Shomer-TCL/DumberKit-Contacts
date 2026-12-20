package com.shomer.contacts.dpad

/** The list is at layout Start and the picker actions are at layout End. */
internal object PickerSideNavigation {
    enum class Step { PASS, TO_ACTION, TO_LIST, STAY }

    fun step(physicalLeft: Boolean, rtl: Boolean, inList: Boolean, onAction: Boolean, hasRows: Boolean): Step {
        val towardActions = physicalLeft == rtl
        return when {
            towardActions && inList -> Step.TO_ACTION
            onAction && (towardActions || !hasRows) -> Step.STAY
            onAction -> Step.TO_LIST
            else -> Step.PASS
        }
    }
}
