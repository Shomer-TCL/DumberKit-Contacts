package com.shomer.contacts.helpers

/** Merge only the visibility choices the user changed in this dialog. */
internal class ContactSourceFilterState(
    private val displayed: Set<String>,
    ignoredAtOpen: Set<String>
) {
    val initiallyVisible: Set<String> = displayed - ignoredAtOpen

    fun save(currentlyIgnored: Set<String>, visible: Set<String>): HashSet<String> {
        val chosen = visible.intersect(displayed)
        val newlyHidden = initiallyVisible - chosen
        val newlyShown = chosen - initiallyVisible
        return HashSet((currentlyIgnored - newlyShown) + newlyHidden)
    }
}
