package com.shomer.contacts.helpers

import android.content.ContentProviderOperation
import android.content.Context
import android.os.Build
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.*
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import android.provider.ContactsContract.RawContacts
import org.fossify.commons.models.contacts.Contact
import java.io.ByteArrayOutputStream

/** Exact OS local destination, not an account guessed from a label. */
internal data class PinnedLocalAccount(val name: String?, val type: String?) {
    init { require((name == null) == (type == null) && name?.isBlank() != true && type?.isBlank() != true) }

    fun selector(): Pair<String, Array<String>> =
        if (name == null) ("account_name IS NULL AND account_type IS NULL AND data_set IS NULL" to emptyArray())
        else ("account_name = ? AND account_type = ? AND data_set IS NULL" to arrayOf(name, requireNotNull(type)))

    companion object {
        fun device(context: Context): PinnedLocalAccount = if (Build.VERSION.SDK_INT >= 30)
            PinnedLocalAccount(RawContacts.getLocalAccountName(context), RawContacts.getLocalAccountType(context))
        else PinnedLocalAccount(null, null)
    }
}

/** The identity receipt, raw contact, fields, and any local group are one provider transaction. */
internal class PinnedContactImport(private val context: Context, private val target: PinnedLocalAccount) {
    private val resolver get() = context.contentResolver
    private val receiptMime = "vnd.android.cursor.item/vnd.com.shomer.contacts.import_receipt"

    fun insert(contact: Contact, categories: List<String>, receipt: String): ImportOutcome {
        check(PinnedLocalAccount.device(context) == target) { "Local contacts account changed" }
        val (accountWhere, accountArgs) = target.selector()
        val priorRows = checkNotNull(resolver.query(Data.CONTENT_URI, arrayOf(Data.RAW_CONTACT_ID),
            "${Data.MIMETYPE} = ? AND ${Data.DATA1} = ?", arrayOf(receiptMime, receipt), null)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    check(size < 64)
                    add(cursor.getLong(0))
                }
            }
        }
        val old = priorRows.any { id ->
            checkNotNull(resolver.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID),
                "${RawContacts._ID} = ? AND $accountWhere AND ${RawContacts.DELETED} = 0",
                arrayOf(id.toString(), *accountArgs), null)).use { it.moveToFirst() }
        }
        if (old) return ImportOutcome.DUPLICATE
        val ops = ArrayList<ContentProviderOperation>()
        var estimatedBytes = 0L
        ops += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
            .withValue(RawContacts.ACCOUNT_NAME, target.name).withValue(RawContacts.ACCOUNT_TYPE, target.type)
            .withValue(RawContacts.DATA_SET, null).build()
        // Platform/provider default-account substitution is not evidence of a local write.
        ops += ContentProviderOperation.newAssertQuery(RawContacts.CONTENT_URI)
            .withSelection("${RawContacts._ID} = ? AND $accountWhere AND ${RawContacts.DELETED} = 0",
                arrayOf("", *accountArgs)).withSelectionBackReference(0, 0).withExpectedCount(1).build()
        fun add(mime: String, vararg values: Pair<String, Any?>) {
            require(ops.size < 160)
            val op = ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0).withValue(Data.MIMETYPE, mime)
            values.forEach { (column, value) ->
                estimatedBytes += when (value) {
                    is String -> value.length.toLong() * 2 + 64
                    is ByteArray -> value.size.toLong() + 64
                    else -> 64
                }
                require(estimatedBytes <= 380_000L)
                op.withValue(column, value)
            }
            ops += op.build()
        }
        add(StructuredName.CONTENT_ITEM_TYPE, StructuredName.PREFIX to contact.prefix, StructuredName.GIVEN_NAME to contact.firstName,
            StructuredName.MIDDLE_NAME to contact.middleName, StructuredName.FAMILY_NAME to contact.surname, StructuredName.SUFFIX to contact.suffix)
        if (contact.nickname.isNotBlank()) add(Nickname.CONTENT_ITEM_TYPE, Nickname.NAME to contact.nickname)
        contact.phoneNumbers.forEach { add(Phone.CONTENT_ITEM_TYPE, Phone.NUMBER to it.value, Phone.TYPE to it.type,
            Phone.LABEL to it.label, Data.IS_PRIMARY to if (it.isPrimary) 1 else 0) }
        contact.emails.forEach { add(Email.CONTENT_ITEM_TYPE, Email.ADDRESS to it.value, Email.TYPE to it.type, Email.LABEL to it.label) }
        contact.addresses.forEach { add(StructuredPostal.CONTENT_ITEM_TYPE, StructuredPostal.FORMATTED_ADDRESS to it.value,
            StructuredPostal.TYPE to it.type, StructuredPostal.LABEL to it.label, StructuredPostal.STREET to it.street,
            StructuredPostal.POBOX to it.pobox, StructuredPostal.NEIGHBORHOOD to it.neighborhood, StructuredPostal.CITY to it.city,
            StructuredPostal.REGION to it.region, StructuredPostal.POSTCODE to it.postcode, StructuredPostal.COUNTRY to it.country) }
        contact.events.forEach { add(Event.CONTENT_ITEM_TYPE, Event.START_DATE to it.value, Event.TYPE to it.type) }
        contact.IMs.forEach { add(Im.CONTENT_ITEM_TYPE, Im.DATA to it.value, Im.PROTOCOL to it.type, Im.CUSTOM_PROTOCOL to it.label) }
        contact.websites.forEach { add(Website.CONTENT_ITEM_TYPE, Website.URL to it) }
        if (contact.notes.isNotBlank()) add(Note.CONTENT_ITEM_TYPE, Note.NOTE to contact.notes)
        if (contact.organization.isNotEmpty()) add(Organization.CONTENT_ITEM_TYPE, Organization.COMPANY to contact.organization.company,
            Organization.TITLE to contact.organization.jobPosition)
        contact.photo?.let { bitmap ->
            val out = ByteArrayOutputStream()
            if (bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out))
                add(Photo.CONTENT_ITEM_TYPE, Photo.PHOTO to out.toByteArray())
            else return ImportOutcome.FAILED
        }
        for (title in categories.distinct()) {
            require(ops.size < 158 && title.length <= 256)
            val hits = checkNotNull(resolver.query(Groups.CONTENT_URI, arrayOf(Groups._ID),
                "${Groups.TITLE} = ? AND ${Groups.DELETED} = 0 AND $accountWhere",
                arrayOf(title, *accountArgs), null)).use { cursor ->
                buildList { while (size < 2 && cursor.moveToNext()) add(cursor.getLong(0)) }
            }
            if (hits.size > 1) return ImportOutcome.FAILED
            val membership = ContentProviderOperation.newInsert(Data.CONTENT_URI)
                .withValueBackReference(Data.RAW_CONTACT_ID, 0).withValue(Data.MIMETYPE, GroupMembership.CONTENT_ITEM_TYPE)
            if (hits.isEmpty()) {
                val index = ops.size
                ops += ContentProviderOperation.newInsert(Groups.CONTENT_URI)
                    .withValue(Groups.TITLE, title).withValue(Groups.ACCOUNT_NAME, target.name)
                    .withValue(Groups.ACCOUNT_TYPE, target.type).withValue(Groups.DATA_SET, null)
                    .withValue(Groups.GROUP_VISIBLE, 1).build()
                ops += ContentProviderOperation.newAssertQuery(Groups.CONTENT_URI)
                    .withSelection("${Groups._ID} = ? AND $accountWhere AND ${Groups.DELETED} = 0",
                        arrayOf("", *accountArgs)).withSelectionBackReference(0, index).withExpectedCount(1).build()
                membership.withValueBackReference(GroupMembership.GROUP_ROW_ID, index)
            } else {
                val group = hits.single()
                ops += ContentProviderOperation.newAssertQuery(Groups.CONTENT_URI)
                    .withSelection("${Groups._ID} = ? AND $accountWhere AND ${Groups.DELETED} = 0",
                        arrayOf(group.toString(), *accountArgs)).withExpectedCount(1).build()
                membership.withValue(GroupMembership.GROUP_ROW_ID, group)
            }
            ops += membership.build()
        }
        add(receiptMime, Data.DATA1 to receipt)
        val result = resolver.applyBatch(ContactsContract.AUTHORITY, ops)
        return if (result.size == ops.size && result[0].uri != null && result[1].count == 1)
            ImportOutcome.IMPORTED else ImportOutcome.UNCERTAIN
    }
}
