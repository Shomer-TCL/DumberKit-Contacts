package com.shomer.contacts.helpers

import java.io.IOException
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VCardImportFileTest {
    @get:Rule val temp = TemporaryFolder()
    private val card = "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Test\r\nEND:VCARD\r\n"

    @Test fun completeCardsIncludingBomAndExactByteLimitArePassedToImporter() {
        val text = "\uFEFF" + card + card
        val bytes = text.toByteArray()
        val result = withStagedVCard(temp.root, { bytes.inputStream() }, bytes.size, 2) {
            assertEquals(text, it.readText())
            2
        }
        assertEquals(2, result)
        assertEmptyCache()
    }

    @Test fun oversizeAndTooManyCardsNeverReachImporter() {
        val bytes = card.toByteArray()
        expectInvalid { withStagedVCard(temp.root, { bytes.inputStream() }, bytes.size - 1) { fail() } }
        expectInvalid { withStagedVCard(temp.root, { (card + card).byteInputStream() }, maxContacts = 1) { fail() } }
    }

    @Test fun incompleteNestedOrPlainTextIsRejected() {
        for (bad in listOf("", "not a contact", "BEGIN:VCARD\nFN:Test", "BEGIN:VCARD\n$card")) {
            expectInvalid { withStagedVCard(temp.root, { bad.byteInputStream() }) { fail() } }
        }
    }

    @Test fun nullInputMidstreamFailureAndParserFailureLeaveNoCopy() {
        expectInvalid { withStagedVCard(temp.root, { null }) { fail() } }
        var closed = false
        val interrupted = object : InputStream() {
            override fun read(): Int = throw IOException("read interrupted")
            override fun close() { closed = true }
        }
        expectInvalid { withStagedVCard(temp.root, { interrupted }) { fail() } }
        assertTrue(closed)
        expectInvalid { withStagedVCard(temp.root, { card.byteInputStream() }) { throw IOException("parse failed") } }
    }

    private fun expectInvalid(action: () -> Unit) {
        try {
            action()
            fail("expected refusal")
        } catch (_: IOException) {
            assertEmptyCache()
        }
    }

    private fun assertEmptyCache() = assertTrue(temp.root.list().orEmpty().isEmpty())
}
