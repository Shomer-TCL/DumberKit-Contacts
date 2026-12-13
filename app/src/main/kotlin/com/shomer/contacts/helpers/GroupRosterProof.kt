package com.shomer.contacts.helpers

import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.GroupMembership
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.Groups
import org.fossify.commons.databases.ContactsDatabase
import org.fossify.commons.extensions.hasContactPermissions
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.models.contacts.Contact
import java.security.MessageDigest
import java.util.concurrent.Callable

/** A fixed-size comparison token; no names, numbers or mail addresses go into saved instance state. */
internal data class GroupRosterProof private constructor(val groupId: Long, val digest: String) {
    data class Member(
        val rawId: Int,
        val aggregateId: Int,
        val privateStore: Boolean,
        val name: String,
        val phones: List<Pair<String, Boolean>>,
        val emails: List<String>
    )

    companion object {
        fun restore(groupId: Long, digest: String): GroupRosterProof? =
            if (groupId > 0 && digest.length == 64 && digest.all { it in '0'..'9' || it in 'a'..'f' })
                GroupRosterProof(groupId, digest) else null

        fun capture(groupId: Long, members: List<Member>): GroupRosterProof? {
            if (groupId <= 0 || members.isEmpty() || members.any { it.rawId <= 0 }) return null
            val sorted = members.sortedWith(compareBy({ it.privateStore }, { it.rawId }))
            if (sorted.zipWithNext().any { (a, b) -> a.privateStore == b.privateStore && a.rawId == b.rawId }) return null
            val digest = MessageDigest.getInstance("SHA-256")
            fun number(value: Int) {
                digest.update((value ushr 24).toByte())
                digest.update((value ushr 16).toByte())
                digest.update((value ushr 8).toByte())
                digest.update(value.toByte())
            }
            fun string(value: String) {
                val encoded = value.toByteArray(Charsets.UTF_8)
                number(encoded.size)
                digest.update(encoded)
            }
            number(sorted.size)
            for (member in sorted) {
                number(member.rawId)
                number(member.aggregateId)
                digest.update(if (member.privateStore) 1.toByte() else 0.toByte())
                string(member.name)
                number(member.phones.size)
                for ((phone, primary) in member.phones) {
                    string(phone)
                    digest.update(if (primary) 1.toByte() else 0.toByte())
                }
                number(member.emails.size)
                member.emails.forEach(::string)
            }
            val hex = "0123456789abcdef"
            val output = buildString(64) {
                for (byte in digest.digest()) {
                    append(hex[(byte.toInt() ushr 4) and 15])
                    append(hex[byte.toInt() and 15])
                }
            }
            return GroupRosterProof(groupId, output)
        }
    }
}

internal fun groupProof(id: Long, members: List<Contact>): GroupRosterProof? = GroupRosterProof.capture(id, members.map {
    GroupRosterProof.Member(it.id, it.contactId, it.isPrivate(), it.getNameToDisplay(),
        it.phoneNumbers.map { phone -> phone.value to phone.isPrimary }, it.emails.map { address -> address.value })
})

/** Never redirect the write to a new aggregate after refresh, or update a departed system group member. */
internal fun Context.updateGroupMemberRingtone(groupId: Long, contact: Contact, path: String): Boolean {
    if (contact.isPrivate()) {
        val db = ContactsDatabase.getInstance(applicationContext) ?: return false
        return db.runInTransaction(Callable {
            val current = ContactsHelper(this).getContactWithId(contact.id, true) ?: return@Callable false
            if (current.groups.none { it.id == groupId } ||
                groupProof(groupId, listOf(current)) != groupProof(groupId, listOf(contact))) return@Callable false
            check(updateContactRingtone(current, path))
            true
        })
    }
    if (!hasContactPermissions() || contact.contactId <= 0) return false
    val expected = AtomicContactWrites(this).revision(contact.id) ?: return false
    if (expected.aggregate != contact.contactId.toLong()) return false
    val operations = groupRingtoneOperations(groupId, expected, path) ?: return false
    return contentResolver.applyBatch(ContactsContract.AUTHORITY, operations).getOrNull(3)?.count == 1
}

internal fun groupRingtoneOperations(groupId: Long, expected: ContactRevision, path: String): ArrayList<ContentProviderOperation>? {
    val aggregate = expected.aggregate?.takeIf { it > 0 } ?: return null
    if (groupId <= 0 || expected.account.privateStore) return null
    val (where, args) = expected.selector()
    val (accountWhere, accountArgs) = expected.account.selector()
    val assertGroup = ContentProviderOperation.newAssertQuery(Groups.CONTENT_URI)
        .withSelection("${Groups._ID} = ? AND ${Groups.DELETED} = 0 AND $accountWhere",
            arrayOf(groupId.toString(), *accountArgs)).withExpectedCount(1).build()
    val assertRaw = ContentProviderOperation.newAssertQuery(ContactsContract.RawContacts.CONTENT_URI)
        .withSelection(where, args).withExpectedCount(1).build()
    val assertMembership = ContentProviderOperation.newAssertQuery(Data.CONTENT_URI)
        .withSelection("${Data.RAW_CONTACT_ID} = ? AND ${Data.MIMETYPE} = ? AND ${GroupMembership.GROUP_ROW_ID} = ?",
            arrayOf(expected.rawId.toString(), GroupMembership.CONTENT_ITEM_TYPE, groupId.toString()))
        .withExpectedCount(1).build()
    val setRingtone = ContentProviderOperation.newUpdate(ContentUris.withAppendedId(Contacts.CONTENT_URI, aggregate))
        .withValue(Contacts.CUSTOM_RINGTONE, path).withExpectedCount(1).build()
    return arrayListOf(assertGroup, assertRaw, assertMembership, setRingtone)
}
