package com.shomer.contacts.helpers

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class ContactEntryPolicyTest {
    @Test fun supportedPublicReferencesRemainAvailable() {
        assertTrue(isPublicContactReference("content", "com.android.contacts", listOf("contacts", "23")))
        assertTrue(isPublicContactReference("content", "com.android.contacts", listOf("contacts", "lookup", "opaque")))
        assertTrue(isPublicContactReference("content", "com.android.contacts", listOf("contacts", "lookup", "opaque", "987")))
        assertTrue(isPublicContactReference("content", "com.android.contacts", listOf("raw_contacts", "4")))
        assertTrue(isPublicContactReference("content", "contacts", listOf("people", "12")))
    }

    @Test fun incompletePrivateAndForeignReferencesAreNotPublic() {
        assertFalse(isPublicContactReference("content", "com.android.contacts", emptyList()))
        assertFalse(isPublicContactReference("content", "com.android.contacts", listOf("contacts", "lookup")))
        assertFalse(isPublicContactReference("content", "com.android.contacts", listOf("contacts", "lookup", "local_1000001")))
        assertFalse(isPublicContactReference("content", "com.android.contacts", listOf("contacts", "-4")))
        assertFalse(isPublicContactReference("content", "another.provider", listOf("contacts", "23")))
        assertFalse(isPublicContactReference("file", "com.android.contacts", listOf("contacts", "23")))
    }

    @Test fun onlyPublicEntryComponentsAreExported() {
        val manifest = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml")).first { it.isFile }
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifest)
        val nodes = document.getElementsByTagName("activity")
        val activities = (0 until nodes.length).map { nodes.item(it) as Element }.associateBy { it.getAttribute("android:name") }
        listOf("EditContactActivity", "ViewContactActivity").forEach { name ->
            val internal = activities.getValue(".activities.$name")
            val external = activities.getValue(".activities.External$name")
            assertEquals("false", internal.getAttribute("android:exported"))
            assertEquals(0, internal.getElementsByTagName("intent-filter").length)
            assertEquals("true", external.getAttribute("android:exported"))
            assertTrue(external.getElementsByTagName("intent-filter").length > 0)
        }
    }

    @Test fun latestDetailRequestOwnsResult() {
        val load = ContactLoadGeneration()
        val old = load.next()
        val latest = load.next()
        assertFalse(load.isCurrent(old))
        assertTrue(load.isCurrent(latest))
    }
}
