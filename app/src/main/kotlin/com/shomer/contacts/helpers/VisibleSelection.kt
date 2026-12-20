package com.shomer.contacts.helpers

/** A selection editor is only authoritative for rows it actually displayed. */
internal fun <T, K> preserveInvisibleSelection(
    original: List<T>,
    visible: List<T>,
    selected: List<T>,
    key: (T) -> K,
): ArrayList<T> {
    val visibleKeys = visible.mapTo(HashSet(), key)
    return original.filterTo(ArrayList()) { key(it) !in visibleKeys }.apply { addAll(selected) }
}
