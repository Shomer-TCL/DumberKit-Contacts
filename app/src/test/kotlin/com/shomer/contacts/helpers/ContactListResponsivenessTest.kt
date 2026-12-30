package com.shomer.contacts.helpers

import org.fossify.commons.helpers.*
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.Email
import org.fossify.commons.models.contacts.Organization
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],manifest=Config.NONE)
class ContactListResponsivenessTest {
    private fun policy(sorting:Int=SORT_BY_FIRST_NAME,surname:Boolean=false,merge:Boolean=false)=
        ListPolicy(true,true,true,emptySet(),sorting,surname,false,merge,"",false,Locale.getDefault())
    private fun row(id:Int,given:String,surname:String="",source:String="",aggregate:Int=id)=
        Contact(id=id,contactId=aggregate,firstName=given,surname=surname,source=source,
            phoneNumbers=arrayListOf(PhoneNumber("202555${id.toString().padStart(4,'0')}",2,"","202555${id.toString().padStart(4,'0')}")))

    @Test fun warmSnapshotNeverSurvivesDifferentGenerationPermissionSourceOrExpiry() {
        val cache=WarmListState<String>()
        val p=policy()
        cache.store(7,p,10,"preview")
        assertEquals("preview",cache.get(7,p,11))
        fun miss(epoch:Long=7,policy:ListPolicy=p,now:Long=11) {
            cache.store(7,p,10,"preview")
            assertNull(cache.get(epoch,policy,now))
        }
        miss(epoch=8)
        miss(policy=p.copy(read=false))
        miss(policy=p.copy(accounts=false))
        miss(policy=p.copy(unlocked=false))
        miss(policy=p.copy(ignored=setOf(":")))
        miss(policy=p.copy(numbersOnly=true))
        miss(policy=p.copy(surnameFirst=true))
        miss(policy=p.copy(merge=true))
        miss(policy=p.copy(locale=Locale("he")))
        miss(now=9)
        miss(now=120_010)
        cache.store(7,p,10,"preview")
        cache.expire(7,120_010)
        assertNull(cache.get(7,p,12))
        cache.store(9,p,50,"new")
        cache.expire(7,999999)
        assertEquals("new",cache.get(9,p,51))
        cache.clear()
        assertNull(cache.get(9,p,52))
    }

    @Test fun activeCompleteIndexStillRequiresExactGenerationAndPolicyAfterWarmExpiry() {
        val cache=WarmListState<String>()
        val p=policy()
        cache.store(7,p,10,"indexed")
        assertEquals("indexed",cache.get(7,p,500_000,active=true))
        assertNull(cache.get(8,p,500_000,active=true))
        cache.store(8,p,10,"indexed")
        assertNull(cache.get(8,p.copy(read=false),500_000,active=true))
        cache.store(8,p,10,"indexed")
        assertNull(cache.get(8,p,500_000,active=false))
    }

    @Test fun pickerProjectionFiltersPrivateAndMissingFieldsWithoutCopyingRowsOrSearchKeys() {
        val public=row(5,"Public").apply { starred=1 }
        val privateRow=row(5,"Private",source=SMT_PRIVATE).apply { starred=1 }
        val noPhone=row(6,"No phone").apply { phoneNumbers.clear() }
        val rows=arrayListOf(public,privateRow,noPhone)
        val snapshot=ListPreview(7,policy(),true,rows,emptyList(),emptyMap(),
            rows.associateBy { it.listIdentity() },emptyList(),listOf(1,2,3),
            listOf(privateRow,public),listOf(2,1),"")
        val subset=snapshot.subset { c ->
            ContactPickerPolicy.canShow(true,c.isPrivate(),android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                c.phoneNumbers.isNotEmpty(),c.emails.isNotEmpty())
        }
        assertEquals(listOf(public),subset.rows)
        assertSame(public,subset.rows.single())
        assertEquals(listOf(1),subset.contactsSignature)
        assertEquals(listOf(public),subset.favorites)
        assertFalse(subset.rowsByIdentity.containsKey(privateRow.listIdentity()))
        assertSame(snapshot.searchIndex,subset.searchIndex)
        assertTrue(subset.searchIndex.find(subset.rows,"Private")!!.isEmpty())
    }

    @Test fun exactSourceIdentityDoesNotTreatSameAccountNameAsSameAccount() {
        val sources=setOf(":","Account:org.example.first","Phone:Local Phone Account")
        assertTrue(FastListReader.exactSourceAllowed(EditorAccount(null,null),sources,emptySet()))
        assertFalse(FastListReader.exactSourceAllowed(EditorAccount(null,null),sources,setOf(":")))
        assertTrue(FastListReader.exactSourceAllowed(EditorAccount("Account","org.example.first"),sources,emptySet()))
        assertFalse(FastListReader.exactSourceAllowed(EditorAccount("Account","org.example.second"),sources,emptySet()))
        assertFalse(FastListReader.exactSourceAllowed(EditorAccount("Account","org.example.first"),sources,setOf("Account:org.example.first")))
        assertTrue(FastListReader.exactSourceAllowed(EditorAccount("Phone","Local Phone Account"),sources,emptySet()))
    }

    @Test fun capturedSortMatchesPinnedCommonsForFiveThousandRowsAndAllPreferences() {
        val names=listOf("Émile","E\u0301mile","Yitzchak","משה","9","", "Aab")
        val original=(1..5000).map { id ->
            row(id,names[id%names.size], if(id%7==0) "כּהן" else "Family ${id%19}").apply {
                if(id%7==0) firstName=""
                if(id%13==0) { firstName=""; surname=""; phoneNumbers.clear(); organization=Organization("Org$id","") }
                if(id%17==0) { firstName=""; surname=""; organization=Organization("",""); emails=arrayListOf(Email("name$id@example.test",0,"")) }
            }
        }
        val oldSort=Contact.sorting; val oldSurname=Contact.startWithSurname
        try {
            for(mode in listOf(SORT_BY_FIRST_NAME,SORT_BY_MIDDLE_NAME,SORT_BY_SURNAME,SORT_BY_FULL_NAME,0))
                for(desc in listOf(false,true)) for(surname in listOf(false,true)) {
                    val sorting=mode or (if(desc) SORT_DESCENDING else 0)
                    Contact.sorting=sorting; Contact.startWithSurname=surname
                    val expected=original.sorted().map { it.id }
                    val actual=ListOrdering.ordered(original,policy(sorting,surname)).map { it.id }
                    assertEquals("mode=$mode desc=$desc surname=$surname",expected,actual)
                }
        } finally { Contact.sorting=oldSort; Contact.startWithSurname=oldSurname }
    }

    @Test fun duplicateWinnerAndFallbackNamesMatchCommonsWithoutDecodedPhotos() {
        val original=listOf(row(1,"Same",aggregate=19),row(2,"same",aggregate=19).apply {
            mimetype="longer representative"; groups=arrayListOf(org.fossify.commons.models.contacts.Group(3,"Test"))
        },row(3,"").apply { organization=Organization("A Company","Role") },
            row(4,"").apply { organization=Organization("",""); emails=arrayListOf(Email("test@example.test",0,"")) })
        val oldSort=Contact.sorting; val oldSurname=Contact.startWithSurname
        try {
            Contact.sorting=SORT_BY_FIRST_NAME; Contact.startWithSurname=false
            val expected=LocalContactSource.shown(original,setOf(""),false,true)
            val actual=ListOrdering.ordered(original,policy(merge=true))
            assertEquals(expected.map { it.id },actual.map { it.id })
            assertEquals(expected.map { it.getNameToDisplay() },actual.map { ListOrdering.name(it,false) })
            assertEquals(expected.first { it.id==2 }.groups,actual.first { it.id==2 }.groups)
        } finally { Contact.sorting=oldSort; Contact.startWithSurname=oldSurname }
    }
}
