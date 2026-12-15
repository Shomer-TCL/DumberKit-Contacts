package com.shomer.contacts.helpers

import org.junit.Assert.assertEquals
import org.junit.Test

class ContactListDisplaySettingsTest {
    @Test fun formattingOnlyRebindsAndFilteringOnlyReloads() {
        val before = ContactListDisplaySettings(onlyWithNumbers = false, formatNumbers = false)
        assertEquals(ContactListDisplaySettings.Change(false, false), before.changeFrom(before))
        assertEquals(ContactListDisplaySettings.Change(false, true), before.copy(formatNumbers = true).changeFrom(before))
        assertEquals(ContactListDisplaySettings.Change(true, false), before.copy(onlyWithNumbers = true).changeFrom(before))
        assertEquals(ContactListDisplaySettings.Change(true, true),
            ContactListDisplaySettings(true, true).changeFrom(before))
    }
}
