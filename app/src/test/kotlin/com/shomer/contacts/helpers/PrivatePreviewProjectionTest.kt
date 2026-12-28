package com.shomer.contacts.helpers

import android.app.Application
import org.fossify.commons.databases.ContactsDatabase
import org.fossify.commons.helpers.FIRST_CONTACT_ID
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.helpers.SORT_BY_FIRST_NAME
import org.fossify.commons.helpers.getEmptyLocalContact
import org.fossify.commons.models.PhoneNumber
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=Application::class)
class PrivatePreviewProjectionTest {
    @Test fun deniedSystemReadKeepsPrivateRowsWithoutPhotosAndSearchLoadsDetailsOnlyOnDemand() {
        val app=RuntimeEnvironment.getApplication()
        val policy=ListPolicy(false,false,true,emptySet(),SORT_BY_FIRST_NAME,false,false,false,"",false,Locale.US)
        val worker=Executors.newSingleThreadExecutor()
        try {
            worker.submit {
                val db=ContactsDatabase.getInstance(app)
                val id=FIRST_CONTACT_ID+45
                try {
                    val original=getEmptyLocalContact().apply {
                        this.id=id
                        firstName="Synthetic private"
                        photo=ByteArray(100_000) { 0x7f }
                        notes="Synthetic note searchable only in complete corpus"
                        phoneNumbers=arrayListOf(PhoneNumber("2025550100",2,"","2025550100"))
                    }
                    db.ContactsDao().insertOrUpdate(original)
                    val preview=FastListReader.read(app,policy,1L)
                    val row=preview.rows.single { it.id==id }
                    assertFalse(preview.full)
                    assertEquals(SMT_PRIVATE,row.source)
                    assertEquals("Synthetic private",row.firstName)
                    assertEquals("2025550100",row.phoneNumbers.single().value)
                    assertNull(row.photo)
                    assertEquals("",row.notes)
                    assertTrue(preview.rows.all { it.isPrivate() })
                    assertTrue(preview.revisions.isEmpty())
                    val full=FastListReader.read(app,policy,1L,true)
                    assertTrue(full.full)
                    assertEquals(original.notes,full.rows.single { it.id==id }.notes)
                    assertNull(full.rows.single { it.id==id }.photo)
                    assertTrue(FastListReader.read(app,policy.copy(ignored=setOf(SMT_PRIVATE)),1L).rows.isEmpty())
                } finally {
                    db.ContactsDao().deleteContactId(id)
                }
            }.get(30,TimeUnit.SECONDS)
        } finally { worker.shutdownNow() }
    }
}
