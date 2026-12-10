package com.shomer.contacts.helpers

/** null means no approved request; an empty set is an approved export with no exclusions. */
internal class PendingExportSources {
    private var selected: HashSet<String>? = null
    fun remember(exclusions: Collection<String>) { selected = HashSet(exclusions) }
    fun restore(exclusions: Collection<String>?) { selected = exclusions?.let(::HashSet) }
    fun snapshot(): ArrayList<String>? = selected?.let(::ArrayList)
    fun take(): HashSet<String>? = selected.also { selected = null }
}
