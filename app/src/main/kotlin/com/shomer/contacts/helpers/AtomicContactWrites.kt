package com.shomer.contacts.helpers

import android.content.ContentProviderOperation as Op
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.*
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import android.provider.ContactsContract.RawContacts
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.models.contacts.Contact
import java.io.ByteArrayOutputStream

internal data class EditorAccount(val name: String?, val type: String?, val dataSet: String? = null) {
    val privateStore get() = type == SMT_PRIVATE
    val source get() = if (privateStore) SMT_PRIVATE else name.orEmpty()

    fun selector(): Pair<String, Array<String>> = selectorOf(listOf(
        RawContacts.ACCOUNT_NAME to name, RawContacts.ACCOUNT_TYPE to type, RawContacts.DATA_SET to dataSet))

    companion object {
        val PRIVATE = EditorAccount(null, SMT_PRIVATE)
        fun local(context: Context): EditorAccount = PinnedLocalAccount.device(context).let { EditorAccount(it.name, it.type) }
        fun fromSource(name: String, type: String): EditorAccount =
            if (type == SMT_PRIVATE || name == SMT_PRIVATE) PRIVATE
            else EditorAccount(name.takeIf(String::isNotBlank), type.takeIf(String::isNotBlank))
    }
}

private fun selectorOf(fields: List<Pair<String, String?>>): Pair<String, Array<String>> =
    fields.joinToString(" AND ") { (column, value) -> if (value == null) "$column IS NULL" else "$column = ?" } to
        fields.mapNotNull { it.second }.toTypedArray()

internal data class ContactRevision(val rawId: Int, val version: Long, val aggregate: Long?, val account: EditorAccount) {
    fun selector(): Pair<String, Array<String>> = selectorOf(listOf(
        RawContacts._ID to rawId.toString(), RawContacts.VERSION to version.toString(),
        RawContacts.CONTACT_ID to aggregate?.toString(), RawContacts.DELETED to "0",
        RawContacts.ACCOUNT_NAME to account.name, RawContacts.ACCOUNT_TYPE to account.type, RawContacts.DATA_SET to account.dataSet))
}

internal data class EditableDataRow(val mime: String, val values: Map<String, Any?>)

/** Build only the fields Contacts actually edits. Custom provider MIME rows and untouched field families stay intact. */
internal fun editableContactRows(contact: Contact): List<EditableDataRow> = buildList {
    fun row(mime: String, vararg v: Pair<String, Any?>) { add(EditableDataRow(mime, mapOf(*v))) }
    if (listOf(contact.firstName, contact.middleName, contact.surname, contact.prefix, contact.suffix).any(String::isNotBlank))
        row(StructuredName.CONTENT_ITEM_TYPE, StructuredName.PREFIX to contact.prefix, StructuredName.GIVEN_NAME to contact.firstName,
            StructuredName.MIDDLE_NAME to contact.middleName, StructuredName.FAMILY_NAME to contact.surname, StructuredName.SUFFIX to contact.suffix)
    if (contact.nickname.isNotBlank()) row(Nickname.CONTENT_ITEM_TYPE, Nickname.NAME to contact.nickname)
    contact.phoneNumbers.forEach { row(Phone.CONTENT_ITEM_TYPE, Phone.NUMBER to it.value, Phone.TYPE to it.type,
        Phone.LABEL to it.label, Data.IS_PRIMARY to if (it.isPrimary) 1 else 0) }
    contact.emails.forEach { row(Email.CONTENT_ITEM_TYPE, Email.ADDRESS to it.value, Email.TYPE to it.type, Email.LABEL to it.label) }
    contact.addresses.forEach { row(StructuredPostal.CONTENT_ITEM_TYPE, StructuredPostal.FORMATTED_ADDRESS to it.value,
        StructuredPostal.TYPE to it.type, StructuredPostal.LABEL to it.label, StructuredPostal.STREET to it.street,
        StructuredPostal.POBOX to it.pobox, StructuredPostal.NEIGHBORHOOD to it.neighborhood, StructuredPostal.CITY to it.city,
        StructuredPostal.REGION to it.region, StructuredPostal.POSTCODE to it.postcode, StructuredPostal.COUNTRY to it.country) }
    contact.events.forEach { row(Event.CONTENT_ITEM_TYPE, Event.START_DATE to it.value, Event.TYPE to it.type) }
    contact.IMs.forEach { row(Im.CONTENT_ITEM_TYPE, Im.DATA to it.value, Im.PROTOCOL to it.type, Im.CUSTOM_PROTOCOL to it.label) }
    contact.websites.forEach { row(Website.CONTENT_ITEM_TYPE, Website.URL to it) }
    if (contact.notes.isNotBlank()) row(Note.CONTENT_ITEM_TYPE, Note.NOTE to contact.notes)
    if (contact.organization.isNotEmpty()) row(Organization.CONTENT_ITEM_TYPE, Organization.COMPANY to contact.organization.company,
        Organization.TITLE to contact.organization.jobPosition)
}

internal fun changedFieldFamilies(before: List<EditableDataRow>, after: List<EditableDataRow>): Set<String> {
    val old = before.groupBy { it.mime }
    val updated = after.groupBy { it.mime }
    return (old.keys + updated.keys).filterTo(linkedSetOf()) { old[it] != updated[it] }
}

internal data class StoredEditableRow(val id: Long, val version: Long, val cells: Map<String, String?>)
internal sealed interface EditableRowChange {
    data class Update(val row: StoredEditableRow, val values: Map<String, Any?>) : EditableRowChange
    data class Remove(val row: StoredEditableRow) : EditableRowChange
    data class Insert(val row: EditableDataRow) : EditableRowChange
}

/** Form rows retain their original ordinal. Resolve that original value to exactly one provider ID;
 * never attach invisible provider data to a different row by sorting or guessing from position. */
internal fun planEditableRowChanges(
    before: List<EditableDataRow>,
    after: List<EditableDataRow>,
    origins: List<Int?>,
    stored: List<StoredEditableRow>
): List<EditableRowChange> {
    require(after.size == origins.size)
    val originalIds = origins.filterNotNull()
    require(originalIds.distinct().size == originalIds.size && originalIds.all { it in before.indices })
    fun cell(value: Any?): String? = value?.toString()?.takeIf { it.isNotEmpty() }
    fun StoredEditableRow.matches(row: EditableDataRow) = row.values.all { (key, value) -> cell(cells[key]) == cell(value) }
    val lookup = origins.withIndex().mapNotNull { (index, origin) -> origin?.let { it to after[index] } }.toMap()
    val used = hashSetOf<Long>()
    val changes = buildList {
        before.forEachIndexed { index, old ->
            val next = lookup[index]
            val delta = next?.values?.filter { (key, value) -> cell(old.values[key]) != cell(value) }
            if (delta?.isEmpty() == true) return@forEachIndexed
            val target = checkNotNull(stored.singleOrNull { it.matches(old) }) { "Ambiguous or changed contact field" }
            check(used.add(target.id))
            if (next == null) add(EditableRowChange.Remove(target))
            else add(EditableRowChange.Update(target, checkNotNull(delta)))
        }
        after.forEachIndexed { index, row -> if (origins[index] == null) add(EditableRowChange.Insert(row)) }
    }
    return changes
}

internal class AtomicContactWrites(private val context: Context) {
    private val resolver = context.contentResolver

    fun revision(id: Int): ContactRevision? {
        val uri = ContentUris.withAppendedId(RawContacts.CONTENT_URI, id.toLong())
        val columns = arrayOf(RawContacts.VERSION, RawContacts.CONTACT_ID, RawContacts.ACCOUNT_NAME,
            RawContacts.ACCOUNT_TYPE, RawContacts.DATA_SET, RawContacts.DELETED)
        return resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst() || cursor.getInt(5) != 0) null
            else ContactRevision(id, cursor.getLong(0), if (cursor.isNull(1)) null else cursor.getLong(1),
                EditorAccount(cursor.getString(2), cursor.getString(3), cursor.getString(4)))
        }
    }

    private fun assertRevision(revision: ContactRevision): Op {
        val (where, args) = revision.selector()
        return Op.newAssertQuery(RawContacts.CONTENT_URI).withSelection(where, args).withExpectedCount(1).build()
    }

    /** A move can't faithfully recreate a photo or provider-specific field via the public Contact model. */
    fun hasUnrepresentedMoveData(old: Contact, expected: ContactRevision): Boolean {
        if (old.photoUri.isNotBlank() || old.photo != null) return true
        val rawMetadata = arrayOf(RawContacts.SOURCE_ID, RawContacts.SYNC1, RawContacts.SYNC2, RawContacts.SYNC3, RawContacts.SYNC4)
        val rawUri = ContentUris.withAppendedId(RawContacts.CONTENT_URI, expected.rawId.toLong())
        val rawHasUnrepresentedData = resolver.query(rawUri, rawMetadata, null, null, null)?.use {
            !it.moveToFirst() || rawMetadata.indices.any { index -> !it.getString(index).isNullOrEmpty() }
        } ?: true
        if (rawHasUnrepresentedData || expected.account.dataSet != null) return true
        val represented = editableContactRows(old).groupBy { it.mime }
        val dataColumns = (1..15).map { "data$it" }
        val metadata = arrayOf(Data.SYNC1, Data.SYNC2, Data.SYNC3, Data.SYNC4, Data.IS_SUPER_PRIMARY)
        val columns = arrayOf(Data.MIMETYPE, *dataColumns.toTypedArray(), *metadata)
        val unmatched = represented.mapValues { it.value.toMutableList() }
        return resolver.query(Data.CONTENT_URI, columns, "${Data.RAW_CONTACT_ID} = ?",
            arrayOf(expected.rawId.toString()), null)?.use { rows ->
            while (rows.moveToNext()) {
                val mime = rows.getString(0)
                if (mime == GroupMembership.CONTENT_ITEM_TYPE) continue // Explicitly excluded by the preview.
                if (mime == Photo.CONTENT_ITEM_TYPE) return@use true
                val candidates = unmatched[mime] ?: return@use true
                if (dataColumns.indices.any { rows.getType(it + 1) == android.database.Cursor.FIELD_TYPE_BLOB }) return@use true
                val cells = dataColumns.mapIndexed { i, key -> key to rows.getString(i + 1).orEmpty() }.toMap()
                val match = candidates.firstOrNull { model ->
                    dataColumns.all { key ->
                        // Android derives display name and the normalized number; neither is a separate editor field.
                        if ((mime == StructuredName.CONTENT_ITEM_TYPE && key == StructuredName.DISPLAY_NAME) ||
                            (mime == Phone.CONTENT_ITEM_TYPE && key == Phone.NORMALIZED_NUMBER)) true
                        else cells[key].orEmpty() == model.values[key]?.toString().orEmpty()
                    }
                } ?: return@use true
                if ((0..3).any { !rows.getString(16 + it).isNullOrEmpty() } || rows.getInt(20) != 0) return@use true
                candidates.remove(match)
            }
            unmatched.values.any { it.isNotEmpty() }
        } ?: true
    }

    fun delete(revision: ContactRevision): Boolean {
        val (where, args) = revision.selector()
        val ops = arrayListOf(assertRevision(revision),
            Op.newDelete(RawContacts.CONTENT_URI).withSelection(where, args).withExpectedCount(1).build())
        return resolver.applyBatch(ContactsContract.AUTHORITY, ops).getOrNull(1)?.count == 1
    }

    fun insert(draft: Contact, account: EditorAccount): Boolean {
        require(!account.privateStore)
        val current = account == EditorAccount.local(context) || ContactsHelper(context).getDeviceContactSources()
            .any { EditorAccount.fromSource(it.name, it.type) == account }
        if (!current) return false
        val (where, args) = account.selector()
        val ops = arrayListOf(
            Op.newInsert(RawContacts.CONTENT_URI).withValue(RawContacts.ACCOUNT_NAME, account.name)
                .withValue(RawContacts.ACCOUNT_TYPE, account.type).withValue(RawContacts.DATA_SET, account.dataSet)
                .withValue(RawContacts.STARRED, draft.starred).withValue(RawContacts.CUSTOM_RINGTONE, draft.ringtone).build(),
            Op.newAssertQuery(RawContacts.CONTENT_URI)
                .withSelection("${RawContacts._ID} = ? AND $where AND ${RawContacts.DELETED} = 0", arrayOf("", *args))
                .withSelectionBackReference(0, 0).withExpectedCount(1).build())
        val rows = editableContactRows(draft).toMutableList()
        preparePhoto(draft)?.let { rows += it }
        requireBounded(rows)
        rows.forEach { ops += buildData(it, null) }
        appendGroups(ops, draft.groups.mapNotNull { it.id }.distinct(), account, null)
        val result = resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        return result.size == ops.size && result.first().uri != null && result[1].count == 1
    }

    fun update(old: Contact, draft: Contact, expected: ContactRevision, photoChanged: Boolean,
        fieldOrigins: Map<String, List<Int?>> = emptyMap()): Boolean {
        require(old.id == expected.rawId)
        val before = editableContactRows(old)
        val after = editableContactRows(draft)
        requireBounded(after)
        val oldGroups = before.groupBy { it.mime }
        val newGroups = after.groupBy { it.mime }
        val ops = arrayListOf(assertRevision(expected))
        val mutations = arrayListOf<Op>()
        changedFieldFamilies(before, after).forEach { mime ->
            val oldRows = oldGroups[mime].orEmpty()
            val newRows = newGroups[mime].orEmpty()
            val origins = fieldOrigins[mime] ?: List(newRows.size) { it.takeIf { index -> index < oldRows.size } }
            val columns = (oldRows + newRows).flatMap { it.values.keys }.distinct()
            val readColumns = if (mime == StructuredName.CONTENT_ITEM_TYPE || mime == Organization.CONTENT_ITEM_TYPE) {
                (columns + (1..15).map { "data$it" } + listOf(Data.SYNC1, Data.SYNC2, Data.SYNC3, Data.SYNC4)).distinct()
            } else columns
            val stored = if (oldRows.isEmpty()) emptyList() else readEditableRows(expected, mime, readColumns)
            planEditableRowChanges(oldRows, newRows, origins, stored).forEach { change ->
                when (change) {
                    is EditableRowChange.Insert -> mutations += buildData(change.row, expected.rawId)
                    is EditableRowChange.Update -> {
                        ops += assertEditableRow(expected, mime, change.row)
                        mutations += scopedDataOperation(Op.newUpdate(Data.CONTENT_URI), expected, mime, change.row).apply {
                            change.values.forEach { (column, value) -> withValue(column, value) }
                        }.build()
                    }
                    is EditableRowChange.Remove -> {
                        ops += assertEditableRow(expected, mime, change.row)
                        // Clearing a visible name/organization is not consent to remove hidden phonetic/department fields.
                        val extra = when (mime) {
                            StructuredName.CONTENT_ITEM_TYPE -> listOf(StructuredName.PHONETIC_GIVEN_NAME,
                                StructuredName.PHONETIC_MIDDLE_NAME, StructuredName.PHONETIC_FAMILY_NAME)
                            Organization.CONTENT_ITEM_TYPE -> listOf(Organization.DEPARTMENT, Organization.JOB_DESCRIPTION,
                                Organization.SYMBOL, Organization.PHONETIC_NAME, Organization.OFFICE_LOCATION)
                            else -> emptyList()
                        }
                        val hidden = (extra + listOf(Data.SYNC1, Data.SYNC2, Data.SYNC3, Data.SYNC4))
                            .any { !change.row.cells[it].isNullOrEmpty() }
                        if (hidden && (mime == StructuredName.CONTENT_ITEM_TYPE || mime == Organization.CONTENT_ITEM_TYPE)) {
                            mutations += scopedDataOperation(Op.newUpdate(Data.CONTENT_URI), expected, mime, change.row).apply {
                                columns.forEach { withValue(it, null) }
                                if (mime == StructuredName.CONTENT_ITEM_TYPE) withValue(StructuredName.DISPLAY_NAME, null)
                            }.build()
                        } else mutations += scopedDataOperation(Op.newDelete(Data.CONTENT_URI), expected, mime, change.row).build()
                    }
                }
            }
        }
        if (photoChanged) {
            val mime = Photo.CONTENT_ITEM_TYPE
            val row = readEditableRows(expected, mime, emptyList()).let { check(it.size <= 1); it.singleOrNull() }
            val photo = if (draft.photoUri.isNotBlank()) checkNotNull(preparePhoto(draft)) else null
            if (photo != null) requireBounded(after + photo)
            if (row != null) {
                ops += assertEditableRow(expected, mime, row)
                if (photo == null) mutations += scopedDataOperation(Op.newDelete(Data.CONTENT_URI), expected, mime, row).build()
                else mutations += scopedDataOperation(Op.newUpdate(Data.CONTENT_URI), expected, mime, row).apply {
                    photo.values.forEach { (column, value) -> withValue(column, value) }
                }.build()
            } else if (photo != null) mutations += buildData(photo, expected.rawId)
        }
        ops += mutations

        // Add/remove only the chosen memberships. Provider-derived memberships and other rows stay put.
        val beforeGroups = old.groups.mapNotNull { it.id }.toSet()
        val afterGroups = draft.groups.mapNotNull { it.id }.toSet()
        require((beforeGroups + afterGroups).size <= 80)
        for (group in beforeGroups - afterGroups) {
            ops += Op.newDelete(Data.CONTENT_URI)
                .withSelection("${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ? AND ${GroupMembership.GROUP_ROW_ID} = ?",
                    arrayOf(expected.rawId.toString(), GroupMembership.CONTENT_ITEM_TYPE, group.toString())).build()
        }
        appendGroups(ops, (afterGroups - beforeGroups).toList(), expected.account, expected.rawId)
        if (old.starred != draft.starred || old.ringtone != draft.ringtone) {
            val op = Op.newUpdate(ContentUris.withAppendedId(RawContacts.CONTENT_URI, expected.rawId.toLong()))
            if (old.starred != draft.starred) op.withValue(RawContacts.STARRED, draft.starred)
            if (old.ringtone != draft.ringtone) op.withValue(RawContacts.CUSTOM_RINGTONE, draft.ringtone)
            ops += op.withExpectedCount(1).build()
        }
        val result = resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        return result.size == ops.size && result.first().count == 1
    }

    private fun readEditableRows(expected: ContactRevision, mime: String, columns: List<String>): List<StoredEditableRow> {
        val projection = arrayOf(Data._ID, Data.DATA_VERSION, *columns.toTypedArray())
        return checkNotNull(resolver.query(Data.CONTENT_URI, projection,
            "${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ?", arrayOf(expected.rawId.toString(), mime), null)).use { rows ->
            check(rows.count <= 160)
            buildList {
                while (rows.moveToNext()) {
                    check(!rows.isNull(1))
                    add(StoredEditableRow(rows.getLong(0), rows.getLong(1),
                        columns.mapIndexed { i, column -> column to rows.getString(i + 2) }.toMap()))
                }
            }
        }
    }

    private fun assertEditableRow(expected: ContactRevision, mime: String, row: StoredEditableRow): Op =
        Op.newAssertQuery(Data.CONTENT_URI)
            .withSelection("${Data._ID} = ? AND ${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ? AND ${Data.DATA_VERSION} = ?",
                arrayOf(row.id.toString(), expected.rawId.toString(), mime, row.version.toString()))
            .withExpectedCount(1).build()

    private fun scopedDataOperation(op: Op.Builder, expected: ContactRevision, mime: String, row: StoredEditableRow): Op.Builder =
        op.withSelection("${Data._ID} = ? AND ${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ?",
            arrayOf(row.id.toString(), expected.rawId.toString(), mime)).withExpectedCount(1)

    private fun buildData(row: EditableDataRow, rawId: Int?): Op = Op.newInsert(Data.CONTENT_URI).apply {
        withValue(Data.MIMETYPE, row.mime)
        if (rawId == null) withValueBackReference(Data.RAW_CONTACT_ID, 0) else withValue(Data.RAW_CONTACT_ID, rawId)
        row.values.forEach { (column, value) -> withValue(column, value) }
    }.build()

    private fun appendGroups(ops: ArrayList<Op>, ids: List<Long>, account: EditorAccount, rawId: Int?) {
        require(ids.size <= 80)
        val (where, args) = account.selector()
        ids.forEach { group ->
            ops += Op.newAssertQuery(Groups.CONTENT_URI)
                .withSelection("${Groups._ID} = ? AND ${Groups.DELETED} = 0 AND $where",
                    arrayOf(group.toString(), *args)).withExpectedCount(1).build()
            ops += buildData(EditableDataRow(GroupMembership.CONTENT_ITEM_TYPE,
                mapOf(GroupMembership.GROUP_ROW_ID to group)), rawId)
        }
    }

    private fun requireBounded(rows: List<EditableDataRow>) {
        require(rows.size <= 160)
        var bytes = 0L
        rows.forEach { row ->
            row.values.values.forEach { value ->
                bytes += when (value) { is ByteArray -> value.size + 64L; is String -> value.length * 2L + 64; else -> 64L }
            }
        }
        require(bytes <= 480_000)
    }

    private fun preparePhoto(contact: Contact): EditableDataRow? {
        val external = contact.photoUri.takeIf(String::isNotBlank)
        val decoded = external?.let { source ->
            val uri = Uri.parse(source)
            require(uri.scheme == "content" || uri.scheme == "android.resource")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            checkNotNull(resolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it, null, bounds) }
            require(bounds.outWidth > 0 && bounds.outHeight > 0)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1024) sample *= 2
            val decode = BitmapFactory.Options().apply { inSampleSize = sample }
            checkNotNull(resolver.openInputStream(uri)).use { checkNotNull(BitmapFactory.decodeStream(it, null, decode)) }
        }
        val bitmap = decoded ?: contact.photo ?: return null
        try {
            val out = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out))
            var bytes = out.toByteArray()
            if (bytes.size > 380_000) {
                out.reset()
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 69, out))
                bytes = out.toByteArray()
            }
            require(bytes.isNotEmpty() && bytes.size <= 380_000)
            return EditableDataRow(Photo.CONTENT_ITEM_TYPE, mapOf(Photo.PHOTO to bytes))
        } finally { decoded?.recycle() }
    }
}
