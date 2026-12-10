package com.shomer.contacts.helpers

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

    fun search(text: String) { query = text.trim().replace(Regex("\\s+"), " ") }
    fun closeSearch() { query = null }

    companion object {
        fun phoneQuery(text: String): String? =
            text.takeIf { query -> query.any { it in '0'..'9' } && query.all { it in "0123456789+(). -" } }
    }

    fun beginGroups() = ++groupGeneration
    fun isCurrentGroups(request: Long) = request == groupGeneration
}
