package com.shomer.contacts.helpers

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.Locale

internal const val BACKUP_SET_SUFFIX = ".contacts-set.json"
internal const val MAX_CONTACT_SET_PARTS = 32
internal const val MAX_CONTACT_SET_BYTES = 128L * 1024 * 1024
private const val MAX_MANIFEST_BYTES = 32 * 1024
private const val MAX_FOLDER_ENTRIES = 4096
private const val PRIVATE_RECEIPT = "verified-set.json"
internal const val CONTACT_SET_FORMAT = "shomer-contacts-vcard-set-v1"

internal data class ContactSetPart(val name: String, val length: Long, val sha256: String)
internal data class ContactSetSelection(val tree: Uri, val manifestName: String)

internal object VerifiedContactSet {
    private fun validName(name: String, suffix: String) =
        name.length in (suffix.length + 1)..160 && name.endsWith(suffix) &&
            name.none { it == '/' || it == '\\' || it.isISOControl() }

    private fun requireToken(reader: JsonReader, token: JsonToken) {
        if (reader.peek() != token) throw IOException("Invalid backup set")
    }

    internal fun parse(input: InputStream): List<ContactSetPart> {
        val bytes = input.use { source ->
            val result = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw IOException("Preparation canceled")
                val count = source.read(buffer)
                if (count < 0) break
                if (count == 0 || count > MAX_MANIFEST_BYTES - result.size()) throw IOException("Backup manifest too large")
                result.write(buffer, 0, count)
            }
            result.toByteArray()
        }
        val contents = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        return JsonReader(contents.reader()).use { reader ->
            var format: String? = null
            var parts: List<ContactSetPart>? = null
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "format" -> {
                        if (format != null) throw IOException("Duplicate format")
                        requireToken(reader, JsonToken.STRING)
                        format = reader.nextString()
                    }
                    "parts" -> {
                        if (parts != null) throw IOException("Duplicate parts")
                        val parsed = ArrayList<ContactSetPart>()
                        val names = HashSet<String>()
                        var total = 0L
                        reader.beginArray()
                        while (reader.hasNext()) {
                            if (parsed.size >= MAX_CONTACT_SET_PARTS) throw IOException("Too many parts")
                            val fields = HashSet<String>()
                            var name = ""
                            var written = 0L
                            var digest = ""
                            reader.beginObject()
                            while (reader.hasNext()) {
                                val field = reader.nextName()
                                if (!fields.add(field)) throw IOException("Duplicate part field")
                                when (field) {
                                    "file" -> { requireToken(reader, JsonToken.STRING); name = reader.nextString() }
                                    "bytes" -> { requireToken(reader, JsonToken.NUMBER); written = reader.nextString().toLongOrNull() ?: 0L }
                                    "sha256" -> { requireToken(reader, JsonToken.STRING); digest = reader.nextString() }
                                    else -> throw IOException("Unknown part field")
                                }
                            }
                            reader.endObject()
                            if (!validName(name, ".vcf") || !names.add(name.lowercase(Locale.ROOT)) ||
                                written !in 1L..MAX_VCARD_IMPORT_BYTES.toLong() ||
                                !digest.matches(Regex("[0-9a-f]{64}")) || written > MAX_CONTACT_SET_BYTES - total
                            ) throw IOException("Invalid backup part")
                            total += written
                            parsed += ContactSetPart(name, written, digest)
                        }
                        reader.endArray()
                        parts = parsed
                    }
                    else -> throw IOException("Unknown backup set field")
                }
            }
            reader.endObject()
            if (reader.peek() != JsonToken.END_DOCUMENT || format != CONTACT_SET_FORMAT || parts.isNullOrEmpty())
                throw IOException("Invalid backup set")
            parts
        }
    }

    private data class Child(val name: String, val uri: Uri)

    private fun children(context: Context, tree: Uri, signal: CancellationSignal): List<Child> {
        if (tree.scheme != "content" || !DocumentsContract.isTreeUri(tree)) throw IOException("Expected a backup folder")
        val query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val cursor = context.contentResolver.query(query, columns, null, null, null, signal)
            ?: throw IOException("Cannot read backup folder")
        return cursor.use {
            buildList {
                var seen = 0
                while (it.moveToNext()) {
                    signal.throwIfCanceled()
                    if (++seen > MAX_FOLDER_ENTRIES) throw IOException("Backup folder has too many entries")
                    val name = it.getString(1) ?: continue
                    if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    val id = it.getString(0) ?: continue
                    add(Child(name, DocumentsContract.buildDocumentUriUsingTree(tree, id)))
                }
            }
        }
    }

    fun manifestNames(context: Context, tree: Uri, signal: CancellationSignal): List<String> =
        children(context, tree, signal).map { it.name }.filter { validName(it, BACKUP_SET_SUFFIX) }
            .groupBy { it.lowercase(Locale.ROOT) }.values.filter { it.size == 1 }.map { it.single() }.sorted()

    private fun open(context: Context, uri: Uri, signal: CancellationSignal): InputStream? {
        signal.throwIfCanceled()
        val descriptor = context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
        return try {
            descriptor?.createInputStream()
        } catch (e: Exception) {
            descriptor?.close()
            throw e
        }
    }

    fun stage(context: Context, selection: ContactSetSelection, signal: CancellationSignal, destination: File): Int {
        val children = children(context, selection.tree, signal).groupBy { it.name.lowercase(Locale.ROOT) }
        fun resolve(name: String): Uri {
            val match = children[name.lowercase(Locale.ROOT)]?.singleOrNull()
            return match?.takeIf { it.name == name }?.uri ?: throw IOException("Missing or ambiguous backup file")
        }
        if (!validName(selection.manifestName, BACKUP_SET_SUFFIX)) throw IOException("Invalid manifest filename")
        val manifest = open(context, resolve(selection.manifestName), signal)
            ?: throw IOException("Cannot open backup manifest")
        val parts = parse(manifest)
        val uris = parts.map { resolve(it.name) }
        if (uris.toSet().size != uris.size) throw IOException("Duplicate backup document")
        stageParts(destination, parts) { index -> open(context, uris[index], signal) }
        return parts.size
    }

    internal fun stageParts(destination: File, parts: List<ContactSetPart>, openPart: (Int) -> InputStream?) {
        require(destination.isDirectory && destination.list()?.isEmpty() == true)
        require(parts.size in 1..MAX_CONTACT_SET_PARTS)
        for ((index, part) in parts.withIndex()) {
            withStagedVCard(destination, { openPart(index) }, maxBytes = part.length.toInt()) { file ->
                if (file.length() != part.length || file.inputStream().use(ContactBackupParts::digest) != part.sha256)
                    throw IOException("A backup part failed verification")
                Files.move(file.toPath(), File(destination, "$index.vcf").toPath())
            }
        }
        File(destination, PRIVATE_RECEIPT).bufferedWriter(Charsets.UTF_8).use { out ->
            com.google.gson.stream.JsonWriter(out).apply {
                beginObject()
                name("format").value(CONTACT_SET_FORMAT)
                name("parts").beginArray()
                parts.forEach { part ->
                    beginObject()
                    name("file").value(part.name)
                    name("bytes").value(part.length)
                    name("sha256").value(part.sha256)
                    endObject()
                }
                endArray()
                endObject()
                flush()
            }
        }
    }

    /** A queued set has only numbered private vCards and the verified receipt. */
    fun stagedParts(directory: File, count: Int): List<File> {
        if (count !in 1..MAX_CONTACT_SET_PARTS || !directory.isDirectory) throw IOException("Missing staged backup set")
        val files = (0 until count).map { File(directory, "$it.vcf") }
        if (directory.list()?.toSet() != (files.map(File::getName) + PRIVATE_RECEIPT).toSet())
            throw IOException("Incomplete staged backup set")
        val parts = parse(File(directory, PRIVATE_RECEIPT).inputStream())
        if (parts.size != count || files.zip(parts).any { (file, part) ->
                !file.isFile || file.length() != part.length ||
                    file.inputStream().use(ContactBackupParts::digest) != part.sha256
            }) throw IOException("A staged backup part failed verification")
        return files
    }
}
