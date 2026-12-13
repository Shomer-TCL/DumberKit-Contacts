package com.shomer.contacts.helpers

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class VerifiedContactBackupTest {
    @get:Rule val temp = TemporaryFolder()

    private fun card(value: String) = "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:$value\r\nEND:VCARD\r\n".toByteArray()

    @Test fun splitsByTheCountAndSizeTheImporterActuallyEnforces() {
        val cache = temp.newFolder("cache")
        val planned = ContactBackupParts.stageEncoded(cache, "contacts.vcf",
            (1..5).asSequence().map { card("Contact $it") }, { it == "contacts-part-1-of-3.vcf" }, maxCards = 2)
        assertEquals(listOf("contacts_1-part-1-of-3.vcf", "contacts_1-part-2-of-3.vcf", "contacts_1-part-3-of-3.vcf"),
            planned.map { it.name })
        planned.forEach { part ->
            withStagedVCard(cache, { part.file.inputStream() }, maxContacts = 2) { assertTrue(it.length() > 0L) }
        }
        val sizeParts = ContactBackupParts.stageEncoded(cache, "bytes.vcf", sequenceOf(card("A"), card("B")),
            { false }, maxBytes = card("A").size)
        assertEquals(2, sizeParts.size)
    }

    @Test fun aFailedLocalPartNeverClobbersAnExistingBackupOrLeavesEarlierNewParts() {
        val cache = temp.newFolder("scratch")
        val target = temp.newFolder("destination")
        val parts = ContactBackupParts.stageEncoded(cache, "contacts.vcf", sequenceOf(card("a"), card("b")),
            { false }, maxCards = 1)
        val collision = File(target, parts.last().name).apply { writeText("original") }
        assertThrows(IOException::class.java) { ContactBackupParts.writeLocal(target, parts) }
        assertEquals("original", collision.readText())
        assertEquals(listOf(collision.name), target.list()!!.toList())
    }

    @Test fun localReceiptIsPublishedLastAndNamesOnlyVerifiedPlaintextParts() {
        val cache = temp.newFolder("receipt-input")
        val folder = temp.newFolder("receipt-target")
        val parts = ContactBackupParts.stageEncoded(cache, "complete.vcf",
            sequenceOf(card("a"), card("b")), { false }, maxCards = 1)
        assertEquals(2, ContactBackupParts.writeLocal(folder, parts))
        val marker = File(folder, "complete.contacts-set.json")
        val receipt = com.google.gson.JsonParser.parseString(marker.readText()).asJsonObject
        assertEquals("shomer-contacts-vcard-set-v1", receipt.get("format").asString)
        assertEquals(2, receipt.getAsJsonArray("parts").size())
        for (entry in receipt.getAsJsonArray("parts")) {
            val record = entry.asJsonObject
            val file = File(folder, record.get("file").asString)
            assertEquals(file.length(), record.get("bytes").asLong)
            assertEquals(file.inputStream().use(ContactBackupParts::digest), record.get("sha256").asString)
            assertTrue(file.readText().startsWith("BEGIN:VCARD"))
        }
    }

    @Test fun oversizeContactLeavesNoStagedParts() {
        val cache = temp.newFolder("oversize")
        assertThrows(IOException::class.java) {
            ContactBackupParts.stageEncoded(cache, "contacts.vcf", sequenceOf(card("A"), card("B".repeat(200))),
                { false }, maxBytes = 100)
        }
        assertTrue(cache.list().orEmpty().isEmpty())
    }

    @Test fun positiveScopePreservesAccountTypeAndEmptyDoesNotMatchAnotherAccount() {
        assertNotEquals(ExportAccounts.key("Phone", "local"), ExportAccounts.key("Phone", "sync"))
        assertNotEquals(ExportAccounts.key("a:b", "c"), ExportAccounts.key("a", "b:c"))
        assertNotEquals(ExportAccounts.key(null, null), ExportAccounts.key("Phone", "local"))
        val (sql, args) = PinnedLocalAccount("Phone", "local").selector()
        assertTrue(sql.contains("data_set IS NULL"))
        assertArrayEquals(arrayOf("Phone", "local"), args)
        assertTrue(PinnedLocalAccount(null, null).selector().first.contains("account_type IS NULL"))
        assertThrows(IllegalArgumentException::class.java) { PinnedLocalAccount("Phone", null) }
    }

    @Test fun duplicateReceiptsAdvanceResumeWithoutCountingAdditionalWrites() {
        val cp = ImportCheckpoint().begin().finish(ImportOutcome.DUPLICATE)
        assertTrue(cp.isConsistent(1))
        assertEquals(1, cp.duplicates)
        assertEquals(0, cp.imported)
        assertTrue(cp.begin().onRestart().isConsistent(2))
    }
}
