package com.shomer.contacts.helpers

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data

/** Grants one verified Android provider item; never a list, file, or private-store URI. */
internal class LiveContactPicker(private val context: Context) {
    data class Field(val id: Long, val version: Long, val value: String)

    private val resolver = context.contentResolver
    private val fieldTypes = setOf(Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE)

    fun contactUri(rawId: Int, aggregateId: Long): Uri? {
        if (aggregateId <= 0 || AtomicContactWrites(context).revision(rawId)?.aggregate != aggregateId) return null
        val exact = ContentUris.withAppendedId(Contacts.CONTENT_URI, aggregateId)
        val key = resolver.query(exact, arrayOf(Contacts._ID, Contacts.LOOKUP_KEY), null, null, null)?.use { row ->
            if (!row.moveToFirst() || row.getLong(0) != aggregateId) null else row.getString(1)?.takeIf(String::isNotBlank)
        } ?: return null
        // Preserve the normal Android whole-contact picker contract: a single contact lookup result.
        val lookup = Contacts.getLookupUri(aggregateId, key) ?: return null
        val matches = resolver.query(lookup, arrayOf(Contacts._ID), null, null, null)?.use { row ->
            row.moveToFirst() && row.getLong(0) == aggregateId && !row.moveToNext()
        } == true
        return lookup.takeIf { matches && AtomicContactWrites(context).revision(rawId)?.aggregate == aggregateId }
    }

    fun fields(rawId: Int, aggregateId: Long, mime: String): List<Field> {
        if (mime !in fieldTypes || AtomicContactWrites(context).revision(rawId)?.aggregate != aggregateId) return emptyList()
        val columns = arrayOf(Data._ID, Data.DATA_VERSION, Data.DATA1)
        val filter = "${Data.RAW_CONTACT_ID} = ? AND ${Data.CONTACT_ID} = ? AND ${Data.MIMETYPE} = ?"
        val order = "${Data.IS_SUPER_PRIMARY} DESC, ${Data.IS_PRIMARY} DESC, ${Data._ID}"
        return resolver.query(Data.CONTENT_URI, columns, filter, arrayOf(rawId.toString(), aggregateId.toString(), mime), order)
            ?.use { rows ->
                buildList {
                    while (rows.moveToNext()) {
                        val id = rows.getLong(0)
                        if (id > 0 && !rows.isNull(1)) {
                            val value = rows.getString(2)?.takeIf(String::isNotBlank) ?: continue
                            add(Field(id, rows.getLong(1), value))
                        }
                    }
                }
            }.orEmpty()
    }

    fun fieldUri(field: Field, rawId: Int, aggregateId: Long, mime: String): Uri? {
        if (field.id <= 0 || mime !in fieldTypes ||
            AtomicContactWrites(context).revision(rawId)?.aggregate != aggregateId) return null
        // AOSP field pickers return Data/#. Do not fall back to sharing the entire aggregate.
        val uri = ContentUris.withAppendedId(Data.CONTENT_URI, field.id)
        val columns = arrayOf(Data._ID, Data.RAW_CONTACT_ID, Data.CONTACT_ID, Data.MIMETYPE, Data.DATA_VERSION, Data.DATA1)
        val matches = resolver.query(uri, columns, null, null, null)?.use { row ->
            row.moveToFirst() && row.getLong(0) == field.id && row.getInt(1) == rawId && row.getLong(2) == aggregateId &&
                row.getString(3) == mime && !row.isNull(4) && row.getLong(4) == field.version &&
                row.getString(5) == field.value && !row.moveToNext()
        } == true
        return uri.takeIf { matches }
    }

    companion object {
        fun readResult(uri: Uri, fieldType: String?): Intent? {
            if (uri.scheme != "content" || uri.authority != ContactsContract.AUTHORITY ||
                uri.query != null || uri.fragment != null) return null
            val path = uri.pathSegments
            val valid = when (fieldType) {
                Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE -> path.size == 2 && path[0] == "data"
                null -> path.size == 4 && path[0] == "contacts" && path[1] == "lookup" && path[2].isNotBlank()
                else -> false
            }
            if (!valid || (path.last().toLongOrNull() ?: 0) <= 0) return null
            // Intentionally no write, prefix, persistable, or ClipData grant.
            return Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
