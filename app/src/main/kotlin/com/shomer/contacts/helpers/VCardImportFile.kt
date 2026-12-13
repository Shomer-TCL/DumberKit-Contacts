package com.shomer.contacts.helpers

import java.io.File
import java.io.IOException
import java.io.InputStream
import ezvcard.VCard
import ezvcard.io.text.VCardReader

internal const val MAX_VCARD_IMPORT_BYTES = 8 * 1024 * 1024
internal const val MAX_VCARD_IMPORT_CONTACTS = 2_000

/** Stream a provider or picker file into private cache, validate framing, and remove the copy on every exit. */
internal fun <T> withStagedVCard(
    cacheDir: File,
    openInput: () -> InputStream?,
    maxBytes: Int = MAX_VCARD_IMPORT_BYTES,
    maxContacts: Int = MAX_VCARD_IMPORT_CONTACTS,
    useFile: (File) -> T
): T {
    require(maxBytes > 0 && maxContacts > 0)
    val staged = File.createTempFile("contact-import-", ".vcf", cacheDir)
    try {
        var seenBytes = 0
        val framing = VCardFraming(maxContacts)
        val input = openInput() ?: throw IOException("Could not open vCard")
        input.use { source ->
            staged.outputStream().buffered().use { output ->
                val buffer = ByteArray(8192)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw IOException("Import preparation canceled")
                    val count = source.read(buffer)
                    if (count < 0) break
                    if (count == 0) throw IOException("vCard stream made no progress")
                    if (count > maxBytes - seenBytes) throw IOException("vCard exceeds byte limit")
                    seenBytes += count
                    for (i in 0 until count) framing.accept(buffer[i].toInt() and 0xff)
                    output.write(buffer, 0, count)
                }
            }
        }
        framing.finish()
        if (Thread.currentThread().isInterrupted) throw IOException("Import preparation canceled")
        return useFile(staged)
    } finally {
        staged.delete()
    }
}

/** Parse the immutable private copy one card at a time, including in the preflight pass. */
internal inline fun visitStagedVCards(file: File, visit: (Int, VCard) -> Unit): Int {
    if (!file.isFile || file.length() !in 1L..MAX_VCARD_IMPORT_BYTES.toLong())
        throw IOException("Missing or oversized staged vCard")
    return file.inputStream().buffered().use { input ->
        VCardReader(input).use { reader ->
            var index = 0
            while (true) {
                if (Thread.currentThread().isInterrupted) throw IOException("Import canceled")
                val card = reader.readNext() ?: break
                if (index >= MAX_VCARD_IMPORT_CONTACTS) throw IOException("Too many staged contacts")
                visit(index, card)
                index++
            }
            index
        }
    }
}

/** Validate card boundaries without retaining any full vCard property, particularly embedded photos. */
private class VCardFraming(private val maxContacts: Int) {
    private val prefix = StringBuilder(24)
    private var longLine = false
    private var inside = false
    private var cards = 0
    private var firstLine = true
    private var afterCarriageReturn = false

    fun accept(value: Int) {
        if (value == 10 && afterCarriageReturn) {
            afterCarriageReturn = false
            return
        }
        afterCarriageReturn = value == 13
        if (value == 10 || value == 13) {
            finishLine()
        } else if (!longLine) {
            if (prefix.length == 24) longLine = true else prefix.append(value.toChar())
        }
    }

    private fun finishLine() {
        if (!longLine) {
            var marker = prefix.toString().trimEnd()
            if (firstLine && marker.startsWith("\u00EF\u00BB\u00BF")) marker = marker.substring(3)
            when {
                marker.equals("BEGIN:VCARD", ignoreCase = true) -> {
                    if (inside || cards == maxContacts) throw IOException("Invalid or oversized vCard")
                    inside = true
                }
                marker.equals("END:VCARD", ignoreCase = true) -> {
                    if (!inside) throw IOException("Unexpected end of vCard")
                    inside = false
                    cards++
                }
                !inside && marker.isNotBlank() -> throw IOException("Expected a vCard")
            }
        } else if (!inside) {
            throw IOException("Expected a vCard")
        }
        firstLine = false
        prefix.setLength(0)
        longLine = false
    }

    fun finish() {
        if (prefix.isNotEmpty() || longLine) finishLine()
        if (inside || cards == 0) throw IOException("Missing or incomplete vCard")
    }
}
