package com.shomer.contacts.helpers

/** Read back the one selected object after asynchronous icon loading; a replaced row is a new request. */
internal fun <T : Any> isSameShortcutSelection(target: T, current: List<T>): Boolean =
    current.singleOrNull() === target
