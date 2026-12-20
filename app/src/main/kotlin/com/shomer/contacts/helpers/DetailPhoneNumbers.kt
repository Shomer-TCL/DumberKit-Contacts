package com.shomer.contacts.helpers

import org.fossify.commons.models.PhoneNumber

/** The detail view owns its number/default snapshot, not the mutable provider records. */
internal fun detailPhoneNumbers(own: List<PhoneNumber>, merged: List<PhoneNumber>): List<PhoneNumber> {
    fun key(number: PhoneNumber): String = number.normalizedNumber.ifBlank { number.value.trim() }

    val candidates = (own + merged).filter { it.value.isNotBlank() }
    val primaryKey = candidates.filter { it.isPrimary }.map(::key).distinct().singleOrNull()
    return candidates.distinctBy(::key).sortedBy { it.type }.map { it.copy(isPrimary = key(it) == primaryKey) }
}
