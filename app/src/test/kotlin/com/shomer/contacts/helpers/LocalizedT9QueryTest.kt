package com.shomer.contacts.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalizedT9QueryTest {
    @Test fun localizedDigitInputUsesSameT9NamePrefixAsPhysicalKeys() {
        for (input in listOf("263", "٢٦٣", "۲۶۳", "２６３", "2٦３")) {
            val digits = ContactsListState.t9Digits(input)
            assertEquals("263", digits)
            assertEquals(true, "2630".startsWith(requireNotNull(digits)))
        }
    }

    @Test fun formattingAndTextStayOnExistingNonT9SearchPaths() {
        for (input in listOf("", "263 1", "٢٦-٣", "+263", "26a", "②③")) {
            assertNull(ContactsListState.t9Digits(input))
        }
        assertEquals("+263", ContactsListState.phoneQuery("+٢٦٣"))
    }
}
