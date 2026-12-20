package com.shomer.contacts.helpers

import ezvcard.Ezvcard
import ezvcard.property.Birthday
import ezvcard.property.Telephone
import ezvcard.util.PartialDate
import ezvcard.util.TelUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.URI
import java.time.LocalDate

class VCardFieldsTest {
    @Test fun acceptsVCard4TelephoneUriWithoutTextAndPreservesExtension() {
        val card = Ezvcard.parse("BEGIN:VCARD\nVERSION:4.0\nFN:Test\nTEL;VALUE=uri:tel:+1-212-555-0110;ext=42\nEND:VCARD\n").first()
        assertNull(card.telephoneNumbers.single().text)
        assertEquals("+1-212-555-0110;42", VCardFields.telephone(card.telephoneNumbers.single()))
        assertEquals("555-0100", VCardFields.telephone(Telephone(" 555-0100 ")))
        assertNull(VCardFields.telephone(Telephone(" ")))
    }

    @Test fun reconstructsLocalTelephoneWithGlobalPhoneContext() {
        assertEquals("+1-212555-0100", VCardFields.telephone(Telephone(TelUri.parse("tel:555-0100;phone-context=+1-212"))))
    }

    @Test fun skipsIncompleteAndUnrepresentableDatesWithoutDroppingContact() {
        assertNull(VCardFields.date(Birthday("some day")))
        assertNull(VCardFields.date(Birthday(PartialDate.builder().year(2000).month(1).build())))
        assertEquals("--02-29", VCardFields.date(Birthday(PartialDate.builder().month(2).date(29).build())))
        assertEquals("2000-01-02", VCardFields.date(Birthday(LocalDate.of(2000, 1, 2))))
    }

    @Test fun keepsPlusInMessagingHandlesAndSkipsUrisWithoutProtocol() {
        assertEquals("xmpp" to "a+b@example.test", VCardFields.im(URI("xmpp:a+b%40example.test")))
        assertNull(VCardFields.im(URI("relative-handle")))
    }

    @Test fun prefIsNeverTreatedAsATypeAndDuplicateGroupTitlesAreCollapsed() {
        assertEquals(listOf("CELL", "FAX"), VCardFields.types(listOf(" PREF ", "CELL", "Pref=1", "FAX", "")))
        assertEquals(listOf("Team", "Family"), VCardFields.groups(listOf("Team", " Team ", "", "Family", "Team")))
    }
}
