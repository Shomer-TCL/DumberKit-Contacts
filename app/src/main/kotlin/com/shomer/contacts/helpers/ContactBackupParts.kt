package com.shomer.contacts.helpers

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract.RawContacts
import android.provider.DocumentsContract
import ezvcard.VCardVersion
import ezvcard.io.text.VCardWriter
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.ContactSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID

/** Match the provider's account tuple, never a display label or an exclusion list. */
internal object ExportAccounts {
    private const val PRIVATE = "private:v1"
    fun key(name: String?, type: String?): String = "raw:v1:${name.orEmpty().length}:${name.orEmpty()}:${type.orEmpty()}"
    fun key(source: ContactSource): String = if (source.type == SMT_PRIVATE) PRIVATE else key(source.name, source.type)

    fun filter(context: Context, contacts: List<Contact>, approved: Set<String>): List<Contact> =
        if (approved.isEmpty()) emptyList() else keep(context, contacts) { it in approved }

    /** Every contact, account-less ones and accounts never seen before too, but not those of [leftOut]. */
    fun allExcept(context: Context, contacts: List<Contact>, leftOut: Set<String>): List<Contact> =
        keep(context, contacts) { it !in leftOut }

    /** What to remember as left out: the unticked rows, and earlier ones whose account isn't listed right now. */
    fun leftOut(listed: Set<String>, ticked: Set<String>, before: Set<String>): Set<String> =
        (listed - ticked) + (before - listed)

    private fun keep(context: Context, contacts: List<Contact>, wanted: (String) -> Boolean): List<Contact> {
        val allowed = hashSetOf<Int>()
        for (ids in contacts.asSequence().filter { !it.isPrivate() && it.id > 0 }.map { it.id }.distinct().chunked(250)) {
            val placeholders = ids.joinToString(",") { "?" }
            val args = ids.map(Int::toString).toTypedArray()
            checkNotNull(context.contentResolver.query(RawContacts.CONTENT_URI,
                arrayOf(RawContacts._ID, RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE),
                "${RawContacts.DELETED} = 0 AND ${RawContacts._ID} IN ($placeholders)", args, null)).use { cursor ->
                while (cursor.moveToNext()) {
                    if (wanted(key(cursor.getString(1), cursor.getString(2)))) allowed += cursor.getInt(0)
                }
            }
        }
        return contacts.filter { if (it.isPrivate()) wanted(PRIVATE) else it.id in allowed }
    }
}

internal data class BackupPart(val name: String, val file: File)
internal class ContactSetTooLargeException : IOException("Contacts backup exceeds the complete-set restore limit")

/** Every published file independently fits the standard importer's ordinary vCard limits. */
internal object ContactBackupParts {
    private fun markerName(names: List<String>): String {
        val first = names.first().removeSuffix(".vcf")
        return first.removeSuffix(if (names.size > 1) "-part-1-of-${names.size}" else "") + ".contacts-set.json"
    }

    internal fun digest(input: java.io.InputStream): String {
        val bytes = ByteArray(8192)
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        while (true) {
            if (Thread.currentThread().isInterrupted) throw IOException("Backup verification canceled")
            val n = input.read(bytes)
            if (n < 0) break
            check(n > 0)
            hash.update(bytes, 0, n)
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    private fun receipt(parts: List<BackupPart>): ByteArray {
        val records = com.google.gson.JsonArray()
        for (part in parts) records.add(com.google.gson.JsonObject().apply {
            addProperty("file", part.name)
            addProperty("bytes", part.file.length())
            addProperty("sha256", part.file.inputStream().use(::digest))
        })
        return com.google.gson.JsonObject().apply {
            addProperty("format", CONTACT_SET_FORMAT)
            add("parts", records)
        }.toString().toByteArray(Charsets.UTF_8)
    }

    fun names(preferred: String, count: Int, occupied: (String) -> Boolean): List<String> {
        require(count > 0)
        val stem = preferred.removeSuffix(".vcf")
        require(stem.isNotBlank() && stem.length <= 120 && stem.none { it == '/' || it == '\\' || it.isISOControl() })
        for (suffix in 0..9999) {
            val base = if (suffix == 0) stem else "${stem}_$suffix"
            val planned = if (count == 1) listOf("$base.vcf") else (1..count).map { "$base-part-$it-of-$count.vcf" }
            if (planned.none(occupied) && !occupied(markerName(planned))) return planned
        }
        throw IOException("No available backup names")
    }

    fun stage(context: Context, preferred: String, contacts: List<Contact>, occupied: (String) -> Boolean): List<BackupPart> {
        val exporter = VcfExporter()
        val cards = contacts.asSequence().map { contact ->
            val prepared = exporter.prepare(context, contact)
            if (prepared.omittedFields) throw IOException("A contact has unavailable data")
            val encoded = ByteArrayOutputStream()
            VCardWriter(encoded, VCardVersion.V4_0).use { it.write(prepared.card) }
            encoded.toByteArray()
        }
        return stageEncoded(context.cacheDir, preferred, cards, occupied)
    }

    internal fun stageEncoded(cache: File, preferred: String, cards: Sequence<ByteArray>,
        occupied: (String) -> Boolean, maxCards: Int = MAX_VCARD_IMPORT_CONTACTS,
        maxBytes: Int = MAX_VCARD_IMPORT_BYTES): List<BackupPart> {
        require(maxCards > 0 && maxBytes > 0)
        val files = mutableListOf<File>()
        var out: java.io.OutputStream? = null
        var bytes = 0
        var count = 0
        var totalBytes = 0L
        try {
            for (card in cards) {
                if (Thread.currentThread().isInterrupted) throw IOException("Backup canceled")
                if (card.isEmpty() || card.size > maxBytes) throw IOException("A single contact exceeds the import limit")
                if (card.size > MAX_CONTACT_SET_BYTES - totalBytes) throw ContactSetTooLargeException()
                totalBytes += card.size
                if (out == null || count >= maxCards || card.size > maxBytes - bytes) {
                    if (files.size == MAX_CONTACT_SET_PARTS) throw ContactSetTooLargeException()
                    out?.close()
                    out = null
                    val file = File.createTempFile("contacts-backup-", ".vcf", cache)
                    files.add(file)
                    out = file.outputStream().buffered()
                    bytes = 0
                    count = 0
                }
                checkNotNull(out).write(card)
                bytes += card.size
                count++
            }
            out?.close()
            out = null
            return names(preferred, files.size, occupied).zip(files) { name, file -> BackupPart(name, file) }
        } catch (e: Exception) {
            runCatching { out?.close() }
            files.forEach { it.delete() }
            throw e
        }
    }

    private fun requireImportableSet(parts: List<BackupPart>) {
        require(parts.isNotEmpty())
        if (parts.size > MAX_CONTACT_SET_PARTS || parts.sumOf { it.file.length() } > MAX_CONTACT_SET_BYTES)
            throw ContactSetTooLargeException()
    }

    fun writeLocal(folder: File, parts: List<BackupPart>, stillAllowed: () -> Boolean = { true }): Int {
        requireImportableSet(parts)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot open backup folder")
        val created = ArrayList<File>()
        fun publish(name: String, input: () -> java.io.InputStream, length: Long): File {
            if (!stillAllowed()) throw IOException("Export permission or destination changed")
            val dest = File(folder, name)
            val pending = File.createTempFile(".unfinished-", ".partial", folder)
            try {
                val written = pending.outputStream().use { out -> input().use { it.copyTo(out) } }
                if (written != length || !stillAllowed()) throw IOException("Incomplete backup")
                if (!dest.createNewFile()) throw IOException("Backup name already exists")
                created.add(dest)
                java.nio.file.Files.move(pending.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                return dest
            } finally { pending.delete() }
        }
        try {
            for (part in parts) {
                val file = publish(part.name, part.file::inputStream, part.file.length())
                if (file.inputStream().use(::digest) != part.file.inputStream().use(::digest))
                    throw IOException("Backup read-back did not match")
            }
            val manifest = receipt(parts)
            val marker = publish(markerName(parts.map { it.name }), manifest::inputStream, manifest.size.toLong())
            if (marker.inputStream().use(::digest) != manifest.inputStream().use(::digest))
                throw IOException("Backup manifest read-back did not match")
            return parts.size
        } catch (e: Exception) {
            created.forEach { it.delete() }
            throw e
        }
    }

    /** Verify every SAF part before adding the manifest. Interrupted sets without a manifest are not complete. */
    fun writeTree(context: Context, parent: Uri, parts: List<BackupPart>, stillAllowed: () -> Boolean = { true }): Int {
        requireImportableSet(parts)
        val resolver = context.contentResolver
        val owned = ArrayList<Uri>()
        fun publish(name: String, mime: String, input: () -> java.io.InputStream, length: Long): Uri {
            if (!stillAllowed()) throw IOException("Export permission or destination changed")
            if (name in existingNames(context, parent)) throw IOException("Backup name already exists")
            val temporaryName = ".unfinished-${UUID.randomUUID()}.${name.substringAfterLast('.')}"
            val temporary = DocumentsContract.createDocument(resolver, parent, mime, temporaryName)
                ?: throw IOException("Destination cannot create a backup")
            owned.add(temporary)
            val written = checkNotNull(resolver.openOutputStream(temporary, "wt")).use { out -> input().use { it.copyTo(out) } }
            if (written != length || !stillAllowed()) throw IOException("Incomplete backup")
            val published = DocumentsContract.renameDocument(resolver, temporary, name)
                ?: throw IOException("Destination cannot finish a backup")
            owned[owned.lastIndex] = published
            val actualName = checkNotNull(resolver.query(published,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)).use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            if (actualName != name || !stillAllowed()) throw IOException("Backup destination changed the filename")
            return published
        }
        try {
            for (part in parts) {
                val uri = publish(part.name, "text/x-vcard", part.file::inputStream, part.file.length())
                val content = checkNotNull(resolver.openInputStream(uri)).use(::digest)
                if (content != part.file.inputStream().use(::digest)) throw IOException("Backup read-back did not match")
            }
            val manifest = receipt(parts)
            val marker = publish(markerName(parts.map { it.name }), "application/json", manifest::inputStream, manifest.size.toLong())
            if (checkNotNull(resolver.openInputStream(marker)).use(::digest) != manifest.inputStream().use(::digest))
                throw IOException("Backup manifest read-back did not match")
            return parts.size
        } catch (e: Exception) {
            owned.forEach { uri -> runCatching { DocumentsContract.deleteDocument(resolver, uri) } }
            throw e
        }
    }

    fun existingNames(context: Context, parent: Uri): Set<String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent))
        return checkNotNull(context.contentResolver.query(children,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)).use { c ->
            buildSet { while (c.moveToNext()) c.getString(0)?.let(::add) }
        }
    }
}
