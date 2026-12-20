package com.shomer.contacts.helpers

import java.io.File
import java.io.IOException

/** The FileProvider exposes only this dedicated cache folder and the separate photo cache. */
internal object SharedVCardFiles {
    private const val RETENTION_MS = 24 * 60 * 60 * 1000L
    fun create(cache: File, now: Long = System.currentTimeMillis()): File {
        val directory = File(cache, "contacts")
        if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Contact share cache unavailable")
        directory.listFiles()?.forEach {
            if (it.isFile && it.name.startsWith("contacts-") && it.extension == "vcf" &&
                it.lastModified() in 1 until (now - RETENTION_MS)) it.delete()
        }
        return File.createTempFile("contacts-", ".vcf", directory)
    }
}
