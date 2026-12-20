package com.shomer.contacts.helpers

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactDateInputTest {
    private val nonLeapToday = LocalDate.of(2026, 12, 13)

    @Test fun yearlessLeapBirthdaySurvivesOpeningInANonLeapYear() {
        val input = resolveContactDateInput("--02-29", nonLeapToday)
        assertTrue(input.hideYear)
        assertEquals(LocalDate.of(2000, 2, 29), input.date)
        assertEquals("--02-29", input.tag())
    }

    @Test fun dateSpinnerArrowAdjustmentEndsPartialKeypadNumber() {
        val digits = ContactDateDigits<Any>()
        val day = Any()
        assertEquals("1", digits.append(day, 1, 10L))
        assertEquals("15", digits.append(day, 5, 20L))
        digits.clear()
        assertEquals("1", digits.append(day, 1, 30L))
        digits.clear() // Up/Down adjusts the spinner and ends the earlier numeric entry.
        assertEquals("5", digits.append(day, 5, 40L))
        assertEquals("2", digits.append(Any(), 2, 50L))
        assertEquals("3", digits.append(day, 3, 60L))
        assertEquals("4", digits.append(day, 4, 1601L))
    }

    @Test fun malformedAndImpossibleTagsDoNotThrow() {
        for (raw in listOf("-0", "--02-31", "--13-01", "1900-02-29", "2026-04-31", "")) {
            val input = resolveContactDateInput(raw, nonLeapToday)
            assertEquals(nonLeapToday, input.date)
            assertFalse(input.hideYear)
        }
        assertEquals("2024-02-29", resolveContactDateInput("2024-02-29", nonLeapToday).tag())
    }

    @Test fun showingYearPreservesLeapDayAndHonorsSpinnerBounds() {
        val leap = LocalDate.of(2000, 2, 29)
        assertEquals(LocalDate.of(2028, 2, 29), contactDateWithYear(leap, 2026, 1900, 2100))
        assertEquals(LocalDate.of(2104, 2, 29), contactDateWithYear(leap, 2097, 2097, 2104))
        assertEquals(LocalDate.of(1900, 2, 28), contactDateWithYear(leap, 1900, 1900, 1903))
        assertEquals(LocalDate.of(2026, 2, 8), contactDateWithYear(leap.withDayOfMonth(8), 2026, 1900, 2100))
    }
}
