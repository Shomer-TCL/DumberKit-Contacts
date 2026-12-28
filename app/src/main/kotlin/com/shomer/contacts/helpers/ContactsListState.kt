package com.shomer.contacts.helpers

import org.fossify.commons.helpers.SORT_BY_FIRST_NAME
import org.fossify.commons.helpers.SORT_BY_SURNAME
import org.fossify.commons.helpers.SORT_DESCENDING
import org.fossify.commons.helpers.TAB_LAST_USED

/** The stored preference is a tab ID; the pager index is among visible tabs only. */
internal fun startContactTabIndex(visibleMask: Int, preferredTab: Int, lastPage: Int): Int {
    val visible = tabsList.filter { it and visibleMask != 0 }
    if (visible.isEmpty()) return 0
    return if (preferredTab == TAB_LAST_USED) {
        lastPage.coerceIn(0, visible.lastIndex)
    } else {
        visible.indexOf(preferredTab).coerceAtLeast(0)
    }
}

/** Displaying surname first only changes the corresponding name sort, never direction or another sort mode. */
internal fun nameDisplaySorting(current: Int, surnameFirst: Boolean): Int {
    val direction = current and SORT_DESCENDING
    return when (current and SORT_DESCENDING.inv()) {
        SORT_BY_FIRST_NAME, SORT_BY_SURNAME ->
            (if (surnameFirst) SORT_BY_SURNAME else SORT_BY_FIRST_NAME) or direction
        else -> current
    }
}

internal class ContactsListState {
    private var signature: List<Int>? = null
    private var groupGeneration = 0L
    var query: String? = null
        private set

    fun acceptSnapshot(orderedContent: List<Int>, force: Boolean): Boolean {
        if (!force && signature == orderedContent) return false
        signature = orderedContent.toList()
        return true
    }

    fun invalidateSnapshot() { signature=null; groupGeneration++ }

    fun search(text: String): Boolean {
        val next = text.trim().replace(whitespace, " ")
        if (next == query) return false
        query = next
        return true
    }
    fun closeSearch() { query = null }

    companion object {
        private val whitespace = Regex("\\s+")

        /** T9 name matching uses ASCII internally, but keyboards can enter other decimal digits. */
        fun t9Digits(text: String): String? {
            if (text.isEmpty()) return null
            val digits = StringBuilder(text.length)
            for (character in text) {
                val digit = character.digitToIntOrNull() ?: return null
                digits.append('0' + digit)
            }
            return digits.toString()
        }

        fun phoneQuery(text: String): String? {
            val normalized = StringBuilder(text.length)
            var hasDigit = false
            for (character in text) {
                val digit = character.digitToIntOrNull()
                if (digit != null) {
                    normalized.append('0' + digit)
                    hasDigit = true
                } else if (character in "+(). -") {
                    normalized.append(character)
                } else {
                    return null
                }
            }
            return if (hasDigit) normalized.toString() else null
        }
    }

    fun beginGroups() = ++groupGeneration
    fun isCurrentGroups(request: Long) = request == groupGeneration
}

// The result worker may restart for a fresher snapshot of the same query. A keypad
// focus request belongs to that query, not to the particular background worker.
internal class PendingSearchFocus {
    private var pending: Pair<String, () -> Unit>? = null

    fun request(query: String, activate: () -> Unit) { pending = query to activate }
    fun keepOnly(query: String?) {
        if (pending?.first != query) pending = null
    }
    fun take(query: String): (() -> Unit)? = pending?.takeIf { it.first == query }
        ?.second?.also { pending = null }
}

internal object SearchResultFocus {
    fun isCurrent(
        request: Long, latest: Long, searchOpen: Boolean,
        inputFocused: Boolean, sameTab: Boolean, windowFocused: Boolean
    ): Boolean = request == latest && searchOpen && inputFocused && sameTab && windowFocused
}
