package com.shomer.contacts.helpers

/** Capture confirmed contacts before UI/async work and count only verified provider results. */
internal class ContactChangeBatch<T>(selected: Collection<T>) {
    private val targets = selected.toList()
    private var started = false
    val size: Int get() = targets.size

    fun begin(): Boolean {
        if (started || targets.isEmpty()) return false
        started = true
        return true
    }

    fun apply(mutate: (T) -> Boolean): Result {
        val applied = targets.count { runCatching { mutate(it) }.getOrDefault(false) }
        return Result(applied, targets.size - applied)
    }

    companion object {
        // The picker explicitly returns null for Silent; a missing result is handled by the caller.
        fun ringtoneValue(uri: String?): String = uri.orEmpty()
    }

    data class Result(val saved: Int, val failed: Int)
}
