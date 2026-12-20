package com.shomer.contacts.helpers

/** A private contact ID lives in a different store from an Android raw-contact ID. */
internal class ContactSelection(initial: Collection<Pair<Int, Boolean>>) {
    private val selected = initial.toMutableSet()

    fun contains(key: Pair<Int, Boolean>) = key in selected

    fun toggle(key: Pair<Int, Boolean>): Boolean {
        if (selected.remove(key)) return false
        return selected.add(key)
    }

    companion object {
        /** An undisplayed record cannot be changed by checking or unchecking rows in this dialog. */
        fun <T, K> diffVisible(initial: Collection<T>, selected: Collection<T>, visible: Collection<T>,
            key: (T) -> K): Pair<ArrayList<T>, ArrayList<T>> {
            val visibleKeys = visible.mapTo(HashSet(), key)
            return diff(initial.filter { key(it) in visibleKeys }, selected.filter { key(it) in visibleKeys }, key)
        }

        fun <T, K> diff(initial: Collection<T>, selected: Collection<T>, key: (T) -> K): Pair<ArrayList<T>, ArrayList<T>> {
            val before = initial.mapTo(HashSet(), key)
            val after = selected.mapTo(HashSet(), key)
            return selected.filterTo(ArrayList()) { key(it) !in before } to
                initial.filterTo(ArrayList()) { key(it) !in after }
        }
    }
}


/** Bridges the adapter's Int selection API without truncating or combining contact IDs. */
internal class ContactSelectionKeys {
    private val keys = HashMap<Pair<Int, Boolean>, Int>()
    fun key(id: Int, isPrivate: Boolean): Int = keys.getOrPut(id to isPrivate) { keys.size }
    fun clear() = keys.clear()
}

/** The shared contextual selection API uses Int keys; group/provider identifiers remain Long. */
internal class GroupSelectionKeys {
    private val keys = HashMap<Long, Int>()
    fun key(id: Long?): Int? = id?.let { keys.getOrPut(it) { keys.size } }
    fun clear() = keys.clear()
}
