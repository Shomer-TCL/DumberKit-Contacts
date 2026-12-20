package com.shomer.contacts.helpers

internal fun isPublicContactReference(scheme: String?, authority: String?, segments: List<String>): Boolean {
    if (scheme != "content" || authority !in setOf("com.android.contacts", "contacts")) return false
    if (segments.any { it.startsWith("local_") }) return false
    return when (segments.firstOrNull()) {
        "contacts" -> when (segments.getOrNull(1)) {
            "lookup" -> segments.size in 3..4 && segments[2].isNotBlank() &&
                (segments.size == 3 || isPositiveContactId(segments[3]))
            else -> segments.size == 2 && isPositiveContactId(segments[1])
        }
        "raw_contacts", "people" -> segments.size == 2 && isPositiveContactId(segments[1])
        else -> false
    }
}

private fun isPositiveContactId(value: String) = (value.toLongOrNull() ?: 0L) > 0

internal class ContactLoadGeneration {
    private var generation = 0
    fun next(): Int = ++generation
    fun isCurrent(request: Int): Boolean = generation == request
}
