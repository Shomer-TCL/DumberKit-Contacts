package com.shomer.contacts.helpers

import java.time.LocalDate
import java.time.Year
import java.time.format.DateTimeParseException

internal const val YEARLESS_CONTACT_DATE_YEAR = 2000

internal data class ContactDateInput(val date: LocalDate, val hideYear: Boolean) {
    fun tag(): String = date.toString().let { if (hideYear) "--${it.substringAfter('-')}" else it }
}

internal fun resolveContactDateInput(tag: String, today: LocalDate): ContactDateInput {
    val hideYear = yearlessDatePattern.matches(tag)
    val input = when {
        hideYear -> "$YEARLESS_CONTACT_DATE_YEAR${tag.drop(1)}"
        datedContactPattern.matches(tag) -> tag
        else -> return ContactDateInput(today, false)
    }
    return try {
        ContactDateInput(LocalDate.parse(input), hideYear)
    } catch (_: DateTimeParseException) {
        ContactDateInput(today, false)
    }
}

/** A year is only forced to a leap year when that is necessary to preserve the selected day. */
internal fun contactDateWithYear(date: LocalDate, requestedYear: Int, minYear: Int, maxYear: Int): LocalDate {
    val year = requestedYear.coerceIn(minYear, maxYear)
    if (date.monthValue != 2 || date.dayOfMonth != 29 || Year.isLeap(year.toLong())) return date.withYear(year)
    // Even when one direction is outside picker bounds, a skipped century can leave seven intervening years.
    for (offset in 1..7) {
        for (candidate in listOf(year + offset, year - offset)) {
            if (candidate in minYear..maxYear && Year.isLeap(candidate.toLong())) return date.withYear(candidate)
        }
    }
    return date.withYear(year)
}

private val yearlessDatePattern = Regex("--[0-9]{2}-[0-9]{2}")
private val datedContactPattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

/** A number being typed belongs to one spinner and ends when the user adjusts it with arrows. */
internal class ContactDateDigits<T : Any> {
    private var column: T? = null
    private var digits = ""
    private var lastDigitTime = 0L

    fun append(target: T, digit: Int, now: Long): String {
        if (target !== column || now - lastDigitTime > 1500L) clear()
        column = target
        lastDigitTime = now
        digits += digit
        return digits
    }

    fun clear() {
        column = null
        digits = ""
        lastDigitTime = 0L
    }
}
