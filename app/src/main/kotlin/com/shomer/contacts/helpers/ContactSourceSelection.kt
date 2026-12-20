package com.shomer.contacts.helpers

internal object ContactSourceSelection {
    fun nameAt(names: List<String>, selection: Any?): String? =
        (selection as? Int)?.let(names::getOrNull)
}
