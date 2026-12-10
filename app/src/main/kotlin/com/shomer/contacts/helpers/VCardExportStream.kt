package com.shomer.contacts.helpers

import ezvcard.VCard
import ezvcard.VCardVersion
import ezvcard.io.text.VCardWriter
import ezvcard.parameter.ImageType
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal enum class VCardWriteResult { FAIL, PARTIAL, OK }
internal data class PreparedVCard(val card: VCard, val omittedFields: Boolean = false)

/** Writes and releases each vCard before preparing the next; normal return means output is flushed and closed. */
internal fun <T> writeVCardStream(
    stream: OutputStream?,
    version: VCardVersion,
    contacts: Iterable<T>,
    prepare: (T) -> PreparedVCard,
): VCardWriteResult {
    if (stream == null) return VCardWriteResult.FAIL
    return try {
        var written = 0
        var partial = false
        stream.use { output ->
            val writer = VCardWriter(output, version)
            for (contact in contacts) {
                val prepared = try {
                    prepare(contact)
                } catch (_: Exception) {
                    partial = true
                    continue
                }
                // A write failure may have corrupted the destination; do not call it a partial success.
                writer.write(prepared.card)
                written++
                partial = partial || prepared.omittedFields
            }
            writer.flush()
        }
        when {
            written == 0 -> VCardWriteResult.FAIL
            partial -> VCardWriteResult.PARTIAL
            else -> VCardWriteResult.OK
        }
    } catch (_: Exception) {
        VCardWriteResult.FAIL
    }
}

private const val MAX_EXPORT_PHOTO_BYTES = 1024 * 1024

internal fun readExportPhoto(input: InputStream, maxBytes: Int = MAX_EXPORT_PHOTO_BYTES): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    input.use {
        var count = 0
        while (true) {
            val read = it.read(buffer)
            if (read < 0) break
            if (read == 0 || read > maxBytes - count) throw IOException("Contact photo too large or unreadable")
            output.write(buffer, 0, read)
            count += read
        }
    }
    return output.toByteArray()
}

internal fun exportPhotoType(bytes: ByteArray, mime: String?): ImageType? {
    if (bytes.isEmpty()) return null
    fun starts(vararg magic: Int) = magic.size <= bytes.size &&
        magic.indices.all { (bytes[it].toInt() and 0xff) == magic[it] }
    return when {
        starts(0xff, 0xd8, 0xff) -> ImageType.JPEG
        starts(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) -> ImageType.PNG
        starts(0x47, 0x49, 0x46, 0x38) -> ImageType.GIF
        else -> mime?.takeIf { it.startsWith("image/") }?.let {
            val subtype = it.substringAfter('/').substringBefore(';')
            ImageType.get(subtype, it, subtype)
        }
    }
}
