package com.shomer.contacts.helpers

/** null means no approved request; an empty set is an empty selection (never all accounts). */
internal class PendingExportSources {
    private var selected: HashSet<String>? = null
    fun remember(accounts: Collection<String>) { selected = HashSet(accounts) }
    fun restore(accounts: Collection<String>?) { selected = accounts?.let(::HashSet) }
    fun snapshot(): ArrayList<String>? = selected?.let(::ArrayList)
    fun take(): HashSet<String>? = selected.also { selected = null }
}
