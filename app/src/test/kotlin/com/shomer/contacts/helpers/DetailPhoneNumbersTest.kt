package com.shomer.contacts.helpers

import org.fossify.commons.models.PhoneNumber
import org.junit.Assert.*
import org.junit.Test

class DetailPhoneNumbersTest {
    private fun phone(value: String, key: String, primary: Boolean = false) = PhoneNumber(value, 1, "", key, primary)

    @Test fun retainsInternationalPrefixesEvenWhenTheLastNineDigitsMatch() {
        val local = phone("+11 123456789", "+11123456789")
        val other = phone("+22 123456789", "+22123456789")
        assertEquals(listOf(local.value, other.value), detailPhoneNumbers(listOf(local), listOf(other)).map { it.value })
    }

    @Test fun exactDuplicatesShareOneDefaultWithoutMutatingTheProviderRows() {
        val local = phone("+11 123456789", "+11123456789")
        val duplicate = phone("+11123456789", "+11123456789", primary = true)
        val merged = detailPhoneNumbers(listOf(local), listOf(duplicate))
        assertEquals(1, merged.size)
        assertEquals(local.value, merged.single().value)
        assertTrue(merged.single().isPrimary)
        assertFalse(local.isPrimary)
        assertTrue(duplicate.isPrimary)
        assertNotSame(local, merged.single())
    }

    @Test fun twoDistinctDefaultsRequireAChoiceAndBlankRowsAreNotDestinations() {
        val first = phone("555-0100", "5550100", primary = true)
        val second = phone("555-0101", "5550101", primary = true)
        val result = detailPhoneNumbers(listOf(first, phone(" ", "")), listOf(second))
        assertEquals(listOf(first.value, second.value), result.map { it.value })
        assertTrue(result.none { it.isPrimary })
        assertTrue(first.isPrimary && second.isPrimary)
    }
}
