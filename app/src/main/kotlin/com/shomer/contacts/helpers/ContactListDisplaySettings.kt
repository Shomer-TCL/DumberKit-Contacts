package com.shomer.contacts.helpers

/** Filtering changes the provider query; formatting can reuse the same rows. */
internal data class ContactListDisplaySettings(val onlyWithNumbers: Boolean, val formatNumbers: Boolean) {
    data class Change(val reloadRows: Boolean, val rebindNumbers: Boolean)

    fun changeFrom(previous: ContactListDisplaySettings) = Change(
        reloadRows = onlyWithNumbers != previous.onlyWithNumbers,
        rebindNumbers = formatNumbers != previous.formatNumbers,
    )
}
