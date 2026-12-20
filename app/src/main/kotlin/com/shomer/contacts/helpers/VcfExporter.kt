package com.shomer.contacts.helpers

import android.content.Context
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Im
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import androidx.core.net.toUri
import ezvcard.VCard
import ezvcard.VCardVersion
import ezvcard.property.*
import ezvcard.util.PartialDate
import org.fossify.commons.extensions.getDateTimeFromDateString
import org.fossify.commons.extensions.toast
import org.fossify.commons.models.contacts.Contact
import java.io.OutputStream
import java.time.LocalDate

class VcfExporter {
    enum class ExportResult {
        EXPORT_FAIL, EXPORT_OK, EXPORT_PARTIAL
    }

    fun exportContacts(
        context: Context,
        outputStream: OutputStream?,
        contacts: ArrayList<Contact>,
        showExportingToast: Boolean,
        version: VCardVersion = VCardVersion.V4_0,
        callback: (result: ExportResult) -> Unit,
    ) {
        if (showExportingToast && outputStream != null) {
            context.toast(org.fossify.commons.R.string.exporting)
        }
        val result = writeVCardStream(outputStream, version, contacts) { prepare(context, it) }
        callback(when (result) {
            VCardWriteResult.OK -> ExportResult.EXPORT_OK
            VCardWriteResult.PARTIAL -> ExportResult.EXPORT_PARTIAL
            VCardWriteResult.FAIL -> ExportResult.EXPORT_FAIL
        })
    }

    internal fun prepare(context: Context, contact: Contact): PreparedVCard {
        var omitted = false
        val card = VCard()

        val formattedName = arrayOf(
            contact.prefix,
            contact.firstName,
            contact.middleName,
            contact.surname,
            contact.suffix
        )
            .filter { it.isNotEmpty() }
            .joinToString(separator = " ")
        card.formattedName = FormattedName(formattedName.ifBlank {
            contact.organization.company.ifBlank {
                contact.nickname.ifBlank { contact.phoneNumbers.firstOrNull()?.value ?: contact.emails.firstOrNull()?.value.orEmpty() }
            }
        })

        StructuredName().apply {
            prefixes.add(contact.prefix)
            given = contact.firstName
            additionalNames.add(contact.middleName)
            family = contact.surname
            suffixes.add(contact.suffix)
            card.structuredName = this
        }

        if (contact.nickname.isNotEmpty()) {
            card.setNickname(contact.nickname)
        }

        contact.phoneNumbers.forEach {
            val phoneNumber = Telephone(it.value)
            // HOME and FAX are separate vCard type values, never one semicolon-containing value.
            val type = getPhoneNumberTypeLabel(it.type, it.label)
            val types = if (it.type == Phone.TYPE_FAX_HOME || it.type == Phone.TYPE_FAX_WORK) type.split(';') else listOf(type)
            types.filter(String::isNotBlank).forEach(phoneNumber.parameters::addType)
            if (it.isPrimary) {
                // ez-vcard writes this per version: TYPE=pref in vCard 3, PREF=1 in vCard 4
                phoneNumber.pref = 1
            }
            card.addTelephoneNumber(phoneNumber)
        }

        contact.emails.forEach {
            val email = Email(it.value)
            email.parameters.addType(getEmailTypeLabel(it.type, it.label))
            card.addEmail(email)
        }

        contact.events.forEach { event ->
            if (event.type == Event.TYPE_ANNIVERSARY || event.type == Event.TYPE_BIRTHDAY) {
                val dateTime = runCatching { event.value.getDateTimeFromDateString(false) }.getOrNull()
                if (dateTime == null) {
                    omitted = true
                    return@forEach
                }
                if (event.value.startsWith("--")) {
                    val partial = PartialDate.builder()
                        .month(dateTime.monthOfYear)
                        .date(dateTime.dayOfMonth)
                        .build()

                    if (event.type == Event.TYPE_BIRTHDAY) {
                        card.birthdays.add(Birthday(partial))
                    } else {
                        card.anniversaries.add(Anniversary(partial))
                    }
                } else {
                    val date = LocalDate
                        .of(dateTime.year, dateTime.monthOfYear, dateTime.dayOfMonth)

                    if (event.type == Event.TYPE_BIRTHDAY) {
                        card.birthdays.add(Birthday(date))
                    } else {
                        card.anniversaries.add(Anniversary(date))
                    }
                }
            }
        }

        contact.addresses.forEach {
            val address = Address()
            if (
                listOf(
                    it.country,
                    it.region,
                    it.city,
                    it.postcode,
                    it.pobox,
                    it.street,
                    it.neighborhood
                )
                    // DumberKit: the separate parts whenever there are any, the formatted address only
                    // without them (Fossify wrote it alone when all parts were filled in)
                    .any { it.isNotEmpty() }
            ) {
                address.country = it.country
                address.region = it.region
                address.locality = it.city
                address.postalCode = it.postcode
                address.poBox = it.pobox
                address.streetAddress = it.street
                address.extendedAddress = it.neighborhood
            } else {
                address.streetAddress = it.value
            }
            address.parameters.addType(getAddressTypeLabel(it.type, it.label))
            card.addAddress(address)
        }

        contact.IMs.forEach {
            val impp = when (it.type) {
                Im.PROTOCOL_AIM -> Impp.aim(it.value)
                Im.PROTOCOL_YAHOO -> Impp.yahoo(it.value)
                Im.PROTOCOL_MSN -> Impp.msn(it.value)
                Im.PROTOCOL_ICQ -> Impp.icq(it.value)
                Im.PROTOCOL_SKYPE -> Impp.skype(it.value)
                Im.PROTOCOL_GOOGLE_TALK -> Impp(HANGOUTS, it.value)
                Im.PROTOCOL_QQ -> Impp(QQ, it.value)
                Im.PROTOCOL_JABBER -> Impp(JABBER, it.value)
                else -> Impp(it.label, it.value)
            }

            card.addImpp(impp)
        }

        if (contact.notes.isNotEmpty()) {
            card.addNote(contact.notes)
        }

        if (contact.organization.isNotEmpty()) {
            val organization = Organization()
            organization.values.add(contact.organization.company)
            card.organization = organization
            card.titles.add(Title(contact.organization.jobPosition))
        }

        contact.websites.forEach {
            card.addUrl(it)
        }

        if (contact.photoUri.isNotBlank() || contact.photo != null) {
            val embedded = try {
                val uri = contact.photoUri.toUri()
                val bytes = context.contentResolver.openInputStream(uri)?.let { readExportPhoto(it) }
                val type = bytes?.let { exportPhotoType(it, context.contentResolver.getType(uri)) }
                if (type != null && bytes != null) Photo(bytes, type) else null
            } catch (_: Exception) {
                null
            }
            val photo = embedded ?: contact.photo?.let { bitmap ->
                runCatching {
                    val out = java.io.ByteArrayOutputStream()
                    if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out) ||
                        out.size() > 1024 * 1024) null else Photo(out.toByteArray(), ezvcard.parameter.ImageType.JPEG)
                }.getOrNull()
            }
            if (photo == null) omitted = true else card.addPhoto(photo)
        }

        if (contact.groups.isNotEmpty()) {
            val groupList = Categories()
            contact.groups.forEach {
                groupList.values.add(it.title)
            }

            card.categories = groupList
        }

        return PreparedVCard(card, omitted)
    }

    private fun getPhoneNumberTypeLabel(type: Int, label: String) = when (type) {
        Phone.TYPE_MOBILE -> CELL
        Phone.TYPE_HOME -> HOME
        Phone.TYPE_WORK -> WORK
        Phone.TYPE_MAIN -> MAIN
        Phone.TYPE_FAX_WORK -> WORK_FAX
        Phone.TYPE_FAX_HOME -> HOME_FAX
        Phone.TYPE_PAGER -> PAGER
        Phone.TYPE_OTHER -> OTHER
        else -> label
    }

    private fun getEmailTypeLabel(type: Int, label: String) = when (type) {
        Email.TYPE_HOME -> HOME
        Email.TYPE_WORK -> WORK
        Email.TYPE_MOBILE -> MOBILE
        Email.TYPE_OTHER -> OTHER
        else -> label
    }

    private fun getAddressTypeLabel(type: Int, label: String) = when (type) {
        StructuredPostal.TYPE_HOME -> HOME
        StructuredPostal.TYPE_WORK -> WORK
        StructuredPostal.TYPE_OTHER -> OTHER
        else -> label
    }
}
