package com.shomer.contacts.helpers

import com.shomer.contacts.contentproviders.PrivateContactVisibility
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ContactExportPrivacyTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun appReadsOwnContactsButExternalSharingRequiresOptIn() {
        assertTrue(PrivateContactVisibility.allowsRead(10, 10, false, false))
        assertFalse(PrivateContactVisibility.allowsRead(11, 10, false, true))
        assertTrue(PrivateContactVisibility.allowsRead(11, 10, true, true))
        assertFalse(PrivateContactVisibility.allowsRead(11, 10, true, false))
    }

    @Test fun pickerRecreationRestoresTheExactFiltersAndResultIsConsumedOnce() {
        val selection = PendingExportSources()
        val filters = hashSetOf("excluded")
        selection.remember(filters)
        filters.clear()
        val afterRecreation = PendingExportSources()
        afterRecreation.restore(selection.snapshot())
        assertEquals(setOf("excluded"), afterRecreation.take())
        assertNull(afterRecreation.take())
    }

    @Test fun missingPickerStateDoesNotBecomeAnUnfilteredExport() {
        val request = PendingExportSources()
        request.restore(null)
        assertNull(request.take())
        request.remember(emptySet())
        assertEquals(emptySet<String>(), request.take())
    }

    @Test fun sourcePickerRejectsEmptyOrInvalidSelection() {
        assertNull(ContactSourceSelection.nameAt(emptyList(), 0))
        assertNull(ContactSourceSelection.nameAt(listOf("local"), -1))
        assertNull(ContactSourceSelection.nameAt(listOf("local"), "0"))
        assertEquals("local", ContactSourceSelection.nameAt(listOf("local"), 0))
    }

    @Test fun shareFilesAreUniqueAndLimitedToTheContactCache() {
        val x = SharedVCardFiles.create(temp.root)
        val y = SharedVCardFiles.create(temp.root)
        assertNotEquals(x, y)
        assertEquals(File(temp.root, "contacts").canonicalFile, x.canonicalFile.parentFile)
        assertTrue(x.name.startsWith("contacts-") && x.extension == "vcf")
        assertTrue(y.exists())
    }
}
