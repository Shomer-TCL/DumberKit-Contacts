package com.shomer.contacts.helpers

import ezvcard.Ezvcard
import ezvcard.VCard
import ezvcard.VCardVersion
import ezvcard.parameter.ImageType
import ezvcard.property.FormattedName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class VCardExportStreamTest {
    private fun card(name: String, degraded: Boolean = false) =
        PreparedVCard(VCard().apply { formattedName = FormattedName(name) }, degraded)

    @Test fun allCardsAreWrittenAndStreamIsClosedBeforeSuccess() {
        var closed = false
        val output = object : ByteArrayOutputStream() {
            override fun close() { closed = true; super.close() }
        }
        assertEquals(VCardWriteResult.OK, writeVCardStream(output, VCardVersion.V4_0, listOf("Ada", "Ben")) { card(it) })
        assertTrue(closed)
        assertEquals(listOf("Ada", "Ben"), Ezvcard.parse(output.toString("UTF-8")).all().map { it.formattedName.value })
    }

    @Test fun aSingleMalformedContactOrOmittedOptionalFieldMakesExportPartial() {
        val output = ByteArrayOutputStream()
        val result = writeVCardStream(output, VCardVersion.V4_0, listOf(0, 1, 2)) {
            if (it == 1) error("bad card")
            card("Card $it", degraded = it == 2)
        }
        assertEquals(VCardWriteResult.PARTIAL, result)
        assertEquals(listOf("Card 0", "Card 2"), Ezvcard.parse(output.toString("UTF-8")).all().map { it.formattedName.value })
    }

    @Test fun failedWriteOrCloseNeverReportsSuccess() {
        val brokenWrite = object : OutputStream() {
            override fun write(b: Int) { throw IOException("disk full") }
        }
        val brokenClose = object : ByteArrayOutputStream() {
            override fun close() { throw IOException("provider rejected finalization") }
        }
        for (output in listOf(brokenWrite, brokenClose)) {
            assertEquals(VCardWriteResult.FAIL, writeVCardStream(output, VCardVersion.V4_0, listOf("Ada")) { card(it) })
        }
    }

    @Test fun noCompleteCardDoesNotReportPartialOrSuccess() {
        assertEquals(VCardWriteResult.FAIL, writeVCardStream(ByteArrayOutputStream(), VCardVersion.V4_0, listOf("bad")) { error(it) })
    }

    @Test fun photoReadIsBoundedAndTypeUsesActualHeader() {
        var closed = false
        val photo = object : ByteArrayInputStream(ByteArray(12)) {
            override fun close() { closed = true }
        }
        assertTrue(runCatching { readExportPhoto(photo, maxBytes = 10) }.exceptionOrNull() is IOException)
        assertTrue(closed)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        assertEquals(ImageType.PNG, exportPhotoType(png, "image/jpeg"))
    }
}
