package com.shomer.contacts.helpers

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal const val MAX_CONTACT_PHOTO_INPUT_BYTES = 24L * 1024 * 1024

/** Copy a selected image into our private cache without decoding it into an unbounded bitmap. */
internal fun copyContactPhotoInput(input: InputStream, output: OutputStream, limit: Long = MAX_CONTACT_PHOTO_INPUT_BYTES) {
    require(limit > 0)
    var remaining = limit
    val buffer = ByteArray(32 * 1024)
    while (remaining > 0) {
        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
        if (count < 0) {
            if (remaining == limit) throw IOException("Empty contact photo")
            return
        }
        if (count == 0) throw IOException("Contact photo read made no progress")
        output.write(buffer, 0, count)
        remaining -= count
    }
    if (input.read() != -1) throw IOException("Contact photo is too large")
}
