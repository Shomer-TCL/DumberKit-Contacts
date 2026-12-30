package com.shomer.contacts.helpers

import org.fossify.commons.extensions.normalizePhoneNumber
import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.helpers.getProperText
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.contacts.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],manifest=Config.NONE)
class ContactSearchIndexTest {
    private fun row(id:Int, name:String, source:String="") = Contact(id=id,contactId=id,
        source=source,firstName=name,surname="Family ${id % 29}",nickname="Námé ${id%11}",
        phoneNumbers=arrayListOf(PhoneNumber("202555%04d".format(id),2,"","202555%04d".format(id))),
        emails=arrayListOf(Email("index$id@example.test",1,"")),
        addresses=arrayListOf(Address("Máin Street ${id%53}",1,"")),
        notes="Nóté ${id%31}",organization=Organization("Café ${id%17}","Engineer"),
        websites=arrayListOf("https://example.test/$id"),IMs=arrayListOf(IM("handle$id",1,"")))

    /** Old per-keystroke logic is the oracle, including ranking and normalization. */
    private fun legacy(rows:List<Contact>, q:String):List<Contact> {
        val normalize=q.normalizeString()==q
        val phoneQuery=ContactsListState.phoneQuery(q)?.normalizePhoneNumber()?.takeIf { it.isNotEmpty() }
        val digits=ContactsListState.t9Digits(q)
        val preferred=ArrayList<Contact>()
        val other=ArrayList<Contact>()
        for(c in rows) {
            val name=ListOrdering.name(c,false)
            val proper=getProperText(name,normalize)
            val t9=name.toT9()
            val prefix=digits!=null && t9.startsWith(digits)
            val match=prefix || digits!=null && t9.split('0').any { it.startsWith(digits) }
            if(proper.contains(q,true) || match ||
                getProperText(c.nickname,normalize).contains(q,true) ||
                phoneQuery!=null && c.phoneNumbers.any { it.normalizedNumber.contains(phoneQuery,true) } ||
                c.emails.any { it.value.contains(q,true) } ||
                c.addresses.any { getProperText(it.value,normalize).contains(q,true) } ||
                c.IMs.any { it.value.contains(q,true) } ||
                getProperText(c.notes,normalize).contains(q,true) ||
                getProperText(c.organization.company,normalize).contains(q,true) ||
                getProperText(c.organization.jobPosition,normalize).contains(q,true) ||
                c.websites.any { it.contains(q,true) }) {
                val first=proper.startsWith(q,true) || name.contains(q,true) || prefix || digits==null && t9.startsWith(q)
                (if(first) preferred else other).add(c)
            }
        }
        return preferred+other
    }

    @Test fun fiveThousandRowsIndexedOnceAcrossRepeatedMixedQueries() {
        val names=listOf("Émile","משה","שלמה","Yitzchak","Ana","Ana María","ישראל","")
        val rows=(1..5000).map { row(it,names[it%names.size]) }
        var namesEvaluated=0
        val start=System.nanoTime()
        val index=ContactSearchIndex(rows) { namesEvaluated++; ListOrdering.name(it,false) }
        val buildNanos=System.nanoTime()-start
        val queries=listOf("","2","3","4","56","202","2025550400","２０２５５５０４００","(202) 555-0400",
            "Émile","Emile","ana","מש","737","Café","Cafe","main","note","example","handle25","no-result")
        val referenceStart=System.nanoTime()
        val reference=queries.map { legacy(rows,it) }
        val referenceNanos=System.nanoTime()-referenceStart
        val indexedStart=System.nanoTime()
        val indexed=queries.map { index.find(rows,it) }
        val indexedNanos=System.nanoTime()-indexedStart
        assertEquals(rows.size,namesEvaluated)
        reference.zip(indexed).forEach { (old,new) -> assertNotNull(new); assertEquals(old.size,new!!.size); old.zip(new).forEach { assertSame(it.first,it.second) } }
        println("SEARCH_BENCHMARK synthetic_rows=${rows.size} queries=${queries.size} index_build_ns=$buildNanos legacy_ns=$referenceNanos indexed_ns=$indexedNanos")
    }

    @Test fun sharedEditorIndexRanksPrefixesAndKeepsThirtyFiveCapAcrossFields() {
        val people=(1..200).map { row(it,if(it%2==0) "Émile" else "Other Emile") }
        var reads=0
        val index=NameSuggestionIndex(people) { reads++; ListOrdering.name(it,false) }
        repeat(8) {
            val result=index.find("Emile")
            assertEquals(35,result.size)
            assertTrue(result.all { it.firstName=="Émile" })
        }
        assertEquals(200,reads)
        assertTrue(index.find("").isEmpty())
        assertTrue(index.find("No such name").isEmpty())
    }

    @Test fun sharedIndexKeepsSubsetOrderAndExactNamespaces() {
        val system=row(7,"Echo")
        val privateRow=row(7,"Echo",SMT_PRIVATE)
        val another=row(8,"Echo")
        val rows=listOf(system,privateRow,another)
        val index=ContactSearchIndex(rows) { ListOrdering.name(it,false) }
        val reordered=listOf(another,privateRow,system)
        val found=index.find(reordered,"Echo")!!
        reordered.zip(found).forEach { assertSame(it.first,it.second) }
        assertNull(index.find(listOf(system.copy()),"Echo"))
        assertNull(index.find(reordered,"Echo") { true })
    }
}
