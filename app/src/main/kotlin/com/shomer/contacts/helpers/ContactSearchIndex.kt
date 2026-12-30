package com.shomer.contacts.helpers

import org.fossify.commons.extensions.normalizePhoneNumber
import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.helpers.getProperText
import org.fossify.commons.models.contacts.Contact
import java.util.IdentityHashMap

/**
 * Search keys belong to the exact immutable provider snapshot, not to a global
 * name cache. Preparing them once avoids re-normalizing every field per keypad
 * digit and prevents details from a previous permission/account generation.
 */
internal class ContactSearchIndex(rows: List<Contact>, name: (Contact) -> String) {
    private class Entry(val contact: Contact, val name: String) {
        val normalizedName = getProperText(name, true)
        val t9 = name.toT9()
        val words = t9.split('0')
        val phones = contact.phoneNumbers.map { it.normalizedNumber }
        val exact = contact.emails.map { it.value } + contact.IMs.map { it.value } + contact.websites
        val text = listOf(contact.nickname, contact.notes, contact.organization.company, contact.organization.jobPosition) +
            contact.addresses.map { it.value }
        val normalizedText = text.map { getProperText(it, true) }
    }

    private val entries = IdentityHashMap<Contact, Entry>(rows.size).apply {
        rows.forEach { row -> put(row, Entry(row, name(row))) }
    }

    /** Subsets (Favorites) keep their custom ordering, even when sharing the index. */
    fun find(rows: List<Contact>, query: String, cancelled: () -> Boolean = { false }): List<Contact>? {
        val normalize = query.normalizeString() == query
        val phone = ContactsListState.phoneQuery(query)?.normalizePhoneNumber()?.takeIf { it.isNotEmpty() }
        val digits = ContactsListState.t9Digits(query)
        val preferred = ArrayList<Contact>()
        val other = ArrayList<Contact>()
        for (row in rows) {
            if (cancelled()) return null
            val entry = entries[row] ?: return null
            val properName = if (normalize) entry.normalizedName else entry.name
            val prefix = digits != null && entry.t9.startsWith(digits)
            val t9Match = prefix || digits != null && entry.words.any { it.startsWith(digits) }
            if (properName.contains(query, true) || t9Match ||
                phone != null && entry.phones.any { it.contains(phone, true) } ||
                entry.exact.any { it.contains(query, true) } ||
                (if (normalize) entry.normalizedText else entry.text).any { it.contains(query, true) }) {
                val priority = properName.startsWith(query, true) || entry.name.contains(query, true) ||
                    prefix || digits == null && entry.t9.startsWith(query)
                (if (priority) preferred else other).add(entry.contact)
            }
        }
        preferred.addAll(other)
        return preferred
    }
}
