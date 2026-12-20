package com.shomer.contacts.helpers

import ezvcard.property.DateOrTimeProperty
import ezvcard.property.Telephone
import java.net.URI
import java.time.LocalDate
import java.time.MonthDay
import java.util.Locale

internal object VCardFields {
    fun telephone(property: Telephone): String? {
        property.text?.trim()?.takeIf(String::isNotEmpty)?.let { return it }
        val tel = property.uri ?: return null
        val number = tel.number?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val prefix = tel.phoneContext?.takeIf { it.startsWith('+') && !number.startsWith('+') }.orEmpty()
        val extension = tel.extension?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        return prefix + number + (extension?.let { ";$it" } ?: "")
    }

    fun date(property: DateOrTimeProperty): String? {
        val full = property.date?.let { runCatching { LocalDate.from(it) }.getOrNull() }
        if (full != null) return if (full.year == 1900) MonthDay.from(full).toString() else full.toString()
        val partial = property.partialDate ?: return null
        val month = partial.month ?: return null
        val day = partial.date ?: return null
        val year = partial.year
        return runCatching {
            if (year == null || year == 1900) MonthDay.of(month, day).toString()
            else LocalDate.of(year, month, day).toString()
        }.getOrNull()
    }

    fun im(uri: URI?): Pair<String, String>? {
        val protocol = uri?.scheme?.lowercase(Locale.ROOT) ?: return null
        // URI decoding preserves a literal plus, unlike application/x-www-form-urlencoded decoding.
        val handle = uri.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return null
        return protocol to handle
    }

    fun types(values: List<String>) = values.map(String::trim)
        .filterNot { it.isEmpty() || it.equals("PREF", true) || it.startsWith("PREF=", true) }

    fun groups(values: List<String>) = values.map(String::trim).filter(String::isNotEmpty).distinct()
}
