package com.shomer.contacts.helpers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.ContactsContract.CommonDataKinds
import android.provider.ContactsContract.CommonDataKinds.Im
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import ezvcard.Ezvcard
import ezvcard.VCard
import org.fossify.commons.extensions.getCachePhoto
import org.fossify.commons.extensions.groupsDB
import org.fossify.commons.extensions.normalizePhoneNumber
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.DEFAULT_MIMETYPE
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.contacts.Address
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.Email
import org.fossify.commons.models.contacts.Event
import org.fossify.commons.models.contacts.Group
import org.fossify.commons.models.contacts.IM
import org.fossify.commons.models.contacts.Organization
import com.shomer.contacts.extensions.getCachePhotoUri
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/** Converts and writes one contact at a time, without retaining an Activity. */
internal class VcfImporter(private val context: Context) {
    fun read(file: File): List<VCard> = file.inputStream().use { Ezvcard.parse(it).all() }

    fun insert(ezContact: VCard, targetContactSource: String): Boolean {
        val structuredName = ezContact.structuredName
        val prefix = structuredName?.prefixes?.firstOrNull() ?: ""
        val firstName = structuredName?.given ?: ""
        val middleName = structuredName?.additionalNames?.firstOrNull() ?: ""
        val surname = structuredName?.family ?: ""
        val suffix = structuredName?.suffixes?.firstOrNull() ?: ""
        val nickname = ezContact.nickname?.values?.firstOrNull() ?: ""
        var photoUri = ""

        val phoneNumbers = ArrayList<PhoneNumber>()
        ezContact.telephoneNumbers.forEach {
            val number = VCardFields.telephone(it) ?: return@forEach
            val typeValues = it.types.map { type -> type.value }
            val types = VCardFields.types(typeValues)
            val fax = types.any { type -> type.equals(FAX, ignoreCase = true) }
            val typeName = types.firstOrNull { type -> !type.equals(FAX, ignoreCase = true) }
                ?: if (fax) FAX else CELL
            val type = getPhoneNumberTypeId(typeName, if (fax) FAX else null)
            val label = if (type == Phone.TYPE_CUSTOM) typeName else ""

            // vCard 4 marks it with PREF=1, vCard 3 with a plain PREF among the types.
            val preferred = it.pref == 1 || typeValues.any { value ->
                value.equals(PREF, ignoreCase = true) || value.equals("PREF=1", ignoreCase = true)
            }
            phoneNumbers.add(
                PhoneNumber(
                    value = number,
                    type = type,
                    label = label,
                    normalizedNumber = number.normalizePhoneNumber(),
                    isPrimary = preferred
                )
            )
        }

        val emails = ArrayList<Email>()
        ezContact.emails.forEach {
            val email = it.value?.takeIf(String::isNotBlank) ?: return@forEach
            val type = getEmailTypeId(VCardFields.types(it.types.map { type -> type.value }).firstOrNull() ?: HOME)
            val label = if (type == CommonDataKinds.Email.TYPE_CUSTOM) {
                it.types.firstOrNull()?.value ?: ""
            } else {
                ""
            }

            if (email.isNotEmpty()) {
                emails.add(Email(email, type, label))
            }
        }

        val addresses = ArrayList<Address>()
        ezContact.addresses.forEach {
            var address = it.streetAddress ?: ""
            val type = getAddressTypeId(VCardFields.types(it.types.map { type -> type.value }).firstOrNull() ?: HOME)
            val label = if (type == StructuredPostal.TYPE_CUSTOM) {
                it.types.firstOrNull()?.value ?: ""
            } else {
                ""
            }
            val country = it.country ?: ""
            val region = it.region ?: ""
            val city = it.locality ?: ""
            val postcode = it.postalCode ?: ""
            val pobox = it.poBox ?: ""
            val street = it.streetAddress ?: ""
            val neighborhood = it.extendedAddress ?: ""

            if (it.locality?.isNotEmpty() == true) {
                address += " ${it.locality} "
            }

            if (it.region?.isNotEmpty() == true) {
                if (address.isNotEmpty()) {
                    address = "${address.trim()}, "
                }
                address += "${it.region} "
            }

            if (it.postalCode?.isNotEmpty() == true) {
                address += "${it.postalCode} "
            }

            if (it.country?.isNotEmpty() == true) {
                address += "${it.country} "
            }

            address = address.trim()
            if (address.isEmpty()) address = listOf(pobox, neighborhood).filter(String::isNotBlank).joinToString(", ")
            if (address.isNotEmpty()) {
                addresses.add(
                    Address(
                        value = address,
                        type = type,
                        label = label,
                        country = country,
                        region = region,
                        city = city,
                        postcode = postcode,
                        pobox = pobox,
                        street = street,
                        neighborhood = neighborhood
                    )
                )
            }
        }

        val events = ArrayList<Event>()
        ezContact.anniversaries.forEach { event ->
            VCardFields.date(event)?.let { events.add(Event(it, CommonDataKinds.Event.TYPE_ANNIVERSARY)) }
        }
        ezContact.birthdays.forEach { event ->
            VCardFields.date(event)?.let { events.add(Event(it, CommonDataKinds.Event.TYPE_BIRTHDAY)) }
        }

        val starred = 0
        val contactId = 0
        val notes = ezContact.notes.firstOrNull()?.value ?: ""
        val groups = getContactGroups(ezContact)
        val company = ezContact.organization?.values?.firstOrNull() ?: ""
        val jobPosition = ezContact.titles?.firstOrNull()?.value ?: ""
        val organization = Organization(company, jobPosition)
        val websites = ArrayList(ezContact.urls.mapNotNull { it.value?.takeIf(String::isNotBlank) })
        val photoData = ezContact.photos.firstOrNull()?.data
        val photo = photoData?.let(::decodeContactPhoto)
        val thumbnailUri = savePhoto(photo)
        if (thumbnailUri.isNotEmpty()) {
            photoUri = thumbnailUri
        }

        val ringtone = null

        val IMs = ArrayList<IM>()
        ezContact.impps.forEach {
            val (typeString, value) = VCardFields.im(it.uri) ?: return@forEach
            val type = when {
                it.isAim -> Im.PROTOCOL_AIM
                it.isYahoo -> Im.PROTOCOL_YAHOO
                it.isMsn -> Im.PROTOCOL_MSN
                it.isIcq -> Im.PROTOCOL_ICQ
                it.isSkype -> Im.PROTOCOL_SKYPE
                typeString.equals(HANGOUTS, true) -> Im.PROTOCOL_GOOGLE_TALK
                typeString.equals(QQ, true) -> Im.PROTOCOL_QQ
                typeString.equals(JABBER, true) -> Im.PROTOCOL_JABBER
                else -> Im.PROTOCOL_CUSTOM
            }

            val label = if (type == Im.PROTOCOL_CUSTOM) typeString else ""
            val IM = IM(value, type, label)
            IMs.add(IM)
        }

        val contact = Contact(
            id = 0,
            prefix = prefix,
            firstName = firstName,
            middleName = middleName,
            surname = surname,
            suffix = suffix,
            nickname = nickname,
            photoUri = photoUri,
            phoneNumbers = phoneNumbers,
            emails = emails,
            addresses = addresses,
            events = events,
            source = targetContactSource,
            starred = starred,
            contactId = contactId,
            thumbnailUri = thumbnailUri,
            photo = photo,
            notes = notes,
            groups = groups,
            organization = organization,
            websites = websites,
            IMs = IMs,
            mimetype = DEFAULT_MIMETYPE,
            ringtone = ringtone
        )

        // if there is no N and ORG fields at the given contact, only FN, treat it as an organization
        if (
            contact.getNameToDisplay().isEmpty()
            && contact.organization.isEmpty()
            && ezContact.formattedName?.value?.isNotEmpty() == true
        ) {
            contact.organization.company = ezContact.formattedName.value
            contact.mimetype = CommonDataKinds.Organization.CONTENT_ITEM_TYPE
        }

        if (contact.isABusinessContact()) {
            contact.mimetype = CommonDataKinds.Organization.CONTENT_ITEM_TYPE
        }

        return ContactsHelper(context).insertContact(contact)
    }

    private fun getContactGroups(ezContact: VCard): ArrayList<Group> {
        val groups = ArrayList<Group>()
        if (ezContact.categories != null) {
            val groupNames = ezContact.categories.values

            if (groupNames != null) {
                val storedGroups = ContactsHelper(context).getStoredGroupsSync()

                VCardFields.groups(groupNames).forEach {
                    val groupName = it
                    val storedGroup = storedGroups.firstOrNull { it.title == groupName }

                    if (storedGroup != null) {
                        groups.add(storedGroup)
                    } else {
                        val newGroup = Group(null, groupName)
                        val id = context.groupsDB.insertOrUpdate(newGroup)
                        newGroup.id = id
                        groups.add(newGroup)
                    }
                }
            }
        }
        return groups
    }

    private fun getPhoneNumberTypeId(type: String, subtype: String?) =
        when (type.uppercase(Locale.ROOT)) {
            CELL -> Phone.TYPE_MOBILE
            HOME -> {
                if (subtype?.uppercase(Locale.ROOT) == FAX) {
                    Phone.TYPE_FAX_HOME
                } else {
                    Phone.TYPE_HOME
                }
            }

            WORK -> {
                if (subtype?.uppercase(Locale.ROOT) == FAX) {
                    Phone.TYPE_FAX_WORK
                } else {
                    Phone.TYPE_WORK
                }
            }

            MAIN -> Phone.TYPE_MAIN
            WORK_FAX -> Phone.TYPE_FAX_WORK
            HOME_FAX -> Phone.TYPE_FAX_HOME
            FAX -> Phone.TYPE_FAX_WORK
            PAGER -> Phone.TYPE_PAGER
            OTHER -> Phone.TYPE_OTHER
            else -> Phone.TYPE_CUSTOM
        }

    private fun getEmailTypeId(type: String) = when (type.uppercase(Locale.ROOT)) {
        HOME -> CommonDataKinds.Email.TYPE_HOME
        WORK -> CommonDataKinds.Email.TYPE_WORK
        MOBILE -> CommonDataKinds.Email.TYPE_MOBILE
        OTHER -> CommonDataKinds.Email.TYPE_OTHER
        else -> CommonDataKinds.Email.TYPE_CUSTOM
    }

    private fun getAddressTypeId(type: String) = when (type.uppercase(Locale.ROOT)) {
        HOME -> StructuredPostal.TYPE_HOME
        WORK -> StructuredPostal.TYPE_WORK
        OTHER -> StructuredPostal.TYPE_OTHER
        else -> StructuredPostal.TYPE_CUSTOM
    }

    private fun decodeContactPhoto(bytes: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val longestEdge = maxOf(options.outWidth, options.outHeight)
        var sampleSize = 1
        while (longestEdge / sampleSize > 512) sampleSize *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sampleSize
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun savePhoto(bitmap: Bitmap?): String {
        if (bitmap == null) return ""
        val file = context.getCachePhoto()
        try {
            val saved = FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
            if (saved) return context.getCachePhotoUri(file).toString()
        } catch (_: Exception) {
            // An unusable photo should not block the rest of the contact.
        }
        file.delete()
        return ""
    }

}
