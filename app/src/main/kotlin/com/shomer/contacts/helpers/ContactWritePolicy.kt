package com.shomer.contacts.helpers

internal enum class ContactWriteResult { FAILED, SAVED, COPY_SAVED, STALE }

/** The destination must be committed before attempting removal of the original. */
internal fun moveContact(insert: () -> Boolean, removeOriginal: () -> Boolean): ContactWriteResult {
    if (!insert()) return ContactWriteResult.FAILED
    return if (runCatching { removeOriginal() }.getOrDefault(false)) {
        ContactWriteResult.SAVED
    } else {
        ContactWriteResult.COPY_SAVED
    }
}

/** Owned by the UI thread; acquiring before dispatch prevents duplicate writes. */
internal class ContactWriteGate {
    var active = false
        private set

    fun begin(): Boolean {
        if (active) return false
        active = true
        return true
    }

    fun finish() {
        active = false
    }
}

internal fun resolveNewContactSource(preferred: String, available: List<String>, privateSource: String): String =
    preferred.takeIf { it in available } ?: available.firstOrNull() ?: privateSource
