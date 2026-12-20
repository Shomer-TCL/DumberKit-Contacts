package com.shomer.contacts.helpers

import ezvcard.VCard
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class VerifiedContactSetRestoreTest {
    @get:Rule val temp = TemporaryFolder()

    private fun card(name: String) = "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:$name\r\nEND:VCARD\r\n".toByteArray()

    private fun entry(name: String, bytes: ByteArray) =
        ContactSetPart(name, bytes.size.toLong(), bytes.inputStream().use(ContactBackupParts::digest))

    @Test fun verifiesItsOwnPublishedFormatInTheOriginalPartOrder() {
        val cache = temp.newFolder()
        val published = temp.newFolder()
        val input = listOf(card("אברהם"), card("Émilie"), card("三"))
        val exported = ContactBackupParts.stageEncoded(cache, "Backup.vcf", input.asSequence(), { false }, maxCards = 1)
        ContactBackupParts.writeLocal(published, exported)
        val manifest = File(published, "Backup.contacts-set.json")
        val parts = VerifiedContactSet.parse(manifest.inputStream())
        assertEquals(exported.map { it.name }, parts.map { it.name })

        val local = temp.newFolder()
        VerifiedContactSet.stageParts(local, parts) { index -> File(published, parts[index].name).inputStream() }
        val staged = VerifiedContactSet.stagedParts(local, exported.size)
        assertEquals(listOf("0.vcf", "1.vcf", "2.vcf"), staged.map { it.name })
        input.zip(staged).forEach { (bytes, file) -> assertArrayEquals(bytes, file.readBytes()) }
        assertTrue(File(published, parts.first().name).isFile)
    }

    @Test fun missingTamperedOversizedOrMalformedPartNeverGetsACompletionReceipt() {
        val first = card("A")
        val second = card("B")
        val entries = listOf(entry("one.vcf", first), entry("two.vcf", second))
        for (alternative in listOf(null, card("C"), second + byteArrayOf(0), second.copyOf(second.size - 17))) {
            val local = temp.newFolder()
            assertThrows(IOException::class.java) {
                VerifiedContactSet.stageParts(local, entries) { if (it == 0) first.inputStream() else alternative?.inputStream() }
            }
            assertThrows(IOException::class.java) { VerifiedContactSet.stagedParts(local, 2) }
            assertFalse(File(local, "verified-set.json").exists())
        }
        val invalid = "BEGIN:VCARD\nFN:Missing end".toByteArray()
        val local = temp.newFolder()
        assertThrows(IOException::class.java) {
            VerifiedContactSet.stageParts(local, listOf(entry("invalid.vcf", invalid))) { invalid.inputStream() }
        }
    }

    @Test fun exporterRejectsASetThatCouldNotBeRestoredAndDeletesOnlyItsPrivateStage() {
        val cache = temp.newFolder()
        val other = File(cache, "other.txt").apply { writeText("leave this alone") }
        val card = card("A")
        assertThrows(ContactSetTooLargeException::class.java) {
            ContactBackupParts.stageEncoded(cache, "TooLarge.vcf",
                (0..MAX_CONTACT_SET_PARTS).asSequence().map { card }, { false }, maxCards = 1)
        }
        assertEquals(listOf(other.name), cache.list()!!.toList())
        assertEquals("leave this alone", other.readText())
    }

    @Test fun resumedWorkRechecksAllPrivatePartHashesBeforeItCanWrite() {
        val local = temp.newFolder()
        val bytes = card("A")
        VerifiedContactSet.stageParts(local, listOf(entry("part.vcf", bytes))) { bytes.inputStream() }
        assertEquals(1, VerifiedContactSet.stagedParts(local, 1).size)
        File(local, "0.vcf").writeBytes(card("B"))
        assertThrows(IOException::class.java) { VerifiedContactSet.stagedParts(local, 1) }
    }

    @Test fun unsafeNamesCollisionsInvalidCountsAndAmbiguousManifestKeysAreRejected() {
        val hash = "a".repeat(64)
        fun part(name: String, size: String = "50") = """{"file":"$name","bytes":$size,"sha256":"$hash"}"""
        fun manifest(vararg rows: String) =
            """{"format":"$CONTACT_SET_FORMAT","parts":[${rows.joinToString(",")}]}"""
        val bad = listOf(
            manifest(part("../a.vcf")),
            manifest(part("a/b.vcf")),
            manifest(part("a\\\\b.vcf")),
            manifest(part("a.vcf"), part("A.vcf")),
            manifest(part("a.vcf", "0")),
            manifest(part("a.vcf", "8388609")),
            manifest(part("a.vcf", "1.0")),
            manifest(part("a.vcf", "\"50\"")),
            manifest(*(1..33).map { part("$it.vcf") }.toTypedArray()),
            manifest(*(1..17).map { part("$it.vcf", "8388608") }.toTypedArray()),
            manifest(part("one.vcf")).replace("\"parts\":", "\"format\":\"$CONTACT_SET_FORMAT\",\"parts\":"),
            manifest(part("one.vcf")).replace("\"bytes\":", "\"file\":\"two.vcf\",\"bytes\":"),
            manifest(part("one.vcf")) + "{}",
            " ".repeat(32 * 1024 + 1) + manifest(part("one.vcf"))
        )
        bad.forEach { value ->
            assertThrows(IOException::class.java) { VerifiedContactSet.parse(value.byteInputStream()) }
        }
    }

    @Test fun setCanCarryMixedVersionsNonAsciiLeapDayAndPhotoOnlyCard() {
        val photo = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+Cvr8AAAAASUVORK5CYII="
        val bytes = (
            "BEGIN:VCARD\r\nVERSION:2.1\r\nFN;CHARSET=UTF-8:Émilie\r\nEND:VCARD\r\n" +
            "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:שלום\r\nEND:VCARD\r\n" +
            "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Leap\r\nBDAY:--0229\r\nEND:VCARD\r\n" +
            "BEGIN:VCARD\r\nVERSION:3.0\r\nPHOTO;ENCODING=b;TYPE=PNG:$photo\r\nEND:VCARD\r\n"
        ).toByteArray()
        val local = temp.newFolder()
        VerifiedContactSet.stageParts(local, listOf(entry("mixed.vcf", bytes))) { bytes.inputStream() }
        val parsed = ArrayList<VCard>()
        assertEquals(4, visitStagedVCards(VerifiedContactSet.stagedParts(local, 1).single()) { _, card -> parsed += card })
        assertEquals(4, parsed.size)
        assertEquals("Émilie", parsed[0].formattedName.value)
        assertEquals("שלום", parsed[1].formattedName.value)
        assertEquals("--02-29", VCardFields.date(parsed[2].birthdays.single()))
        assertNull(parsed[3].formattedName)
        assertTrue(parsed[3].photos.single().data.isNotEmpty())
    }
}
