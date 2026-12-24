package com.shomer.contacts.helpers

import org.joda.time.DateTime
import org.joda.time.DateTimeZone
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class AutomaticBackupPlanTest {
    @Test fun aBackupIsMissedWhenNoneWasMadeSinceSixOClock() {
        val now = DateTime(2026, 12, 10, 9, 30, DateTimeZone.UTC)
        assertTrue(AutomaticBackupPlan.isMissed(0L, now))
        assertTrue(AutomaticBackupPlan.isMissed(now.withTime(5, 59, 59, 0).millis, now))
        assertFalse(AutomaticBackupPlan.isMissed(now.withTime(6, 0, 3, 0).millis, now))
        assertFalse(AutomaticBackupPlan.isMissed(now.minusDays(1).withTime(6, 0, 3, 0).millis, now.withTime(5, 0, 0, 0)))
    }

    @Test fun onlyUntickedAccountsAreLeftOutSoNewOnesAreSaved() {
        val phone = ExportAccounts.key("Phone", "Local Phone Account")
        val imported = ExportAccounts.key(null, null)
        val gone = ExportAccounts.key("Old", "sync")
        assertEquals(emptySet<String>(), ExportAccounts.leftOut(setOf(phone, imported), setOf(phone, imported), emptySet()))
        assertEquals(setOf(phone, gone), ExportAccounts.leftOut(setOf(phone, imported), setOf(imported), setOf(gone)))
        assertEquals(setOf(gone), ExportAccounts.leftOut(setOf(phone), setOf(phone), setOf(phone, gone)))
    }

    @get:Rule val directory = TemporaryFolder()

    @Test fun nextBackupUsesSixOClockNotTheCurrentMinutesAndSeconds() {
        val zone = DateTimeZone.forID("America/New_York")
        assertEquals(DateTime(2026, 3, 8, 6, 0, zone), AutomaticBackupPlan.next(DateTime(2026, 3, 8, 5, 59, 48, zone)))
        assertEquals(DateTime(2026, 3, 8, 6, 0, zone), AutomaticBackupPlan.next(DateTime(2026, 3, 7, 6, 0, zone)))
    }

    @Test fun filenameDefaultsAndRejectsPathComponents() {
        val now = DateTime(2026, 12, 10, 6, 4, 9, DateTimeZone.UTC)
        assertEquals("contacts_20261210_060409.vcf", AutomaticBackupPlan.filename("", now))
        assertEquals("Family_2026.vcf", AutomaticBackupPlan.filename("Family_%Y", now))
        assertNull(AutomaticBackupPlan.filename("../outside", now))
        assertNull(AutomaticBackupPlan.filename("folder\\outside", now))
    }

    @Test fun documentModeDoesNotChooseOrReplaceAnExistingFile() {
        val occupied = setOf("contacts.vcf", "contacts_1.vcf", "contacts_2.vcf")
        assertEquals("contacts_3.vcf", AutomaticBackupPlan.nextDocumentName("contacts.vcf") { it in occupied })
        assertEquals("new.vcf", AutomaticBackupPlan.nextDocumentName("new.vcf") { it in occupied })
    }

    @Test fun failedWriterPreservesOldLocalBackupAndCleansUpPartial() {
        val folder = directory.newFolder()
        val previous = File(folder, "contacts.vcf").apply { writeText("last good copy") }
        try {
            AutomaticBackupPlan.publishLocal(folder, previous.name) {
                it.writeText("incomplete")
                throw IOException("writer failed")
            }
            fail("Expected the write failure to propagate")
        } catch (_: IOException) {
            assertEquals("last good copy", previous.readText())
            assertEquals(listOf(previous.name), folder.list()?.toList())
        }
    }

    @Test fun successfulLocalBackupReplacesTheOldCopyOnlyAfterWriting() {
        val folder = directory.newFolder()
        val previous = File(folder, "contacts.vcf").apply { writeText("old") }
        AutomaticBackupPlan.publishLocal(folder, previous.name) {
            assertEquals("old", previous.readText())
            it.writeText("complete new copy")
        }
        assertEquals("complete new copy", previous.readText())
        assertEquals(listOf(previous.name), folder.list()?.toList())
    }
}
