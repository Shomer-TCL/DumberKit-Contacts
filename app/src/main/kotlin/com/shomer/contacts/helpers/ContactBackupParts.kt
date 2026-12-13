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

    fun filter(context: Context, contacts: List<Contact>, approved: Set<String>): List<Contact> {
        if (approved.isEmpty()) return emptyList()
        val allowed = hashSetOf<Int>()
        for (ids in contacts.asSequence().filter { !it.isPrivate() && it.id > 0 }.map { it.id }.distinct().chunked(250)) {
            val placeholders = ids.joinToString(",") { "?" }
            val args = ids.map(Int::toString).toTypedArray()
            checkNotNull(context.contentResolver.query(RawContacts.CONTENT_URI,
                arrayOf(RawContacts._ID, RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE),
                "${RawContacts.DELETED} = 0 AND ${RawContacts._ID} IN ($placeholders)", args, null)).use { cursor ->
                while (cursor.moveToNext()) {
                    if (key(cursor.getString(1), cursor.getString(2)) in approved) allowed += cursor.getInt(0)
                }
            }
        }
        return contacts.filter { if (it.isPrivate()) PRIVATE in approved else it.id in allowed }
    }
}

internal data class BackupPart(val name: String, val file: File)

/** Every published file independently fits the standard importer's ordinary vCard limits. */
internal object ContactBackupParts {
    fun names(preferred: String, count: Int, occupied: (String) -> Boolean): List<String> {
        require(count > 0)
        val stem = preferred.removeSuffix(".vcf")
        require(stem.isNotBlank() && stem.length <= 120 && stem.none { it == '/' || it == '\\' || it.isISOControl() })
        for (suffix in 0..9999) {
            val base = if (suffix == 0) stem else "${stem}_$suffix"
            val planned = if (count == 1) listOf("$base.vcf") else (1..count).map { "$base-part-$it-of-$count.vcf" }
            if (planned.none(occupied)) return planned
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
        try {
            for (card in cards) {
                if (Thread.currentThread().isInterrupted) throw IOException("Backup canceled")
                if (card.isEmpty() || card.size > maxBytes) throw IOException("A single contact exceeds the import limit")
                if (out == null || count >= maxCards || card.size > maxBytes - bytes) {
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

    fun writeLocal(folder: File, parts: List<BackupPart>, stillAllowed: () -> Boolean = { true }): Int {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot open backup folder")
        val created = ArrayList<File>()
        try {
            parts.forEach { part ->
                if (!stillAllowed()) throw IOException("Export permission or destination changed")
                val dest = File(folder, part.name)
                val pending = File.createTempFile(".unfinished-", ".partial", folder)
                try {
                    val written = pending.outputStream().use { out -> part.file.inputStream().use { it.copyTo(out) } }
                    if (written != part.file.length() || !stillAllowed()) throw IOException("Incomplete backup")
                    if (!dest.createNewFile()) throw IOException("Backup name already exists")
                    created.add(dest)
                    java.nio.file.Files.move(pending.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    pending.delete()
                }
            }
            return created.size
        } catch (e: Exception) {
            created.forEach { it.delete() }
            throw e
        }
    }

    /** Work with a temporary SAF document before publishing the requested name. */
    fun writeTree(context: Context, parent: Uri, parts: List<BackupPart>, stillAllowed: () -> Boolean = { true }): Int {
        val resolver = context.contentResolver
        val owned = ArrayList<Uri>()
        try {
            for (part in parts) {
                if (!stillAllowed()) throw IOException("Export permission or destination changed")
                val temporaryName = ".unfinished-${UUID.randomUUID()}.vcf"
                val temporary = DocumentsContract.createDocument(resolver, parent, "text/x-vcard", temporaryName)
                    ?: throw IOException("Destination cannot create a backup")
                owned.add(temporary)
                val written = checkNotNull(resolver.openOutputStream(temporary, "wt")).use { out ->
                    part.file.inputStream().use { it.copyTo(out) }
                }
                if (written != part.file.length() || !stillAllowed()) throw IOException("Incomplete backup")
                val published = DocumentsContract.renameDocument(resolver, temporary, part.name)
                    ?: throw IOException("Destination cannot finish a backup")
                owned[owned.lastIndex] = published
                if (!stillAllowed()) throw IOException("Export permission or destination changed")
            }
            return owned.size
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
