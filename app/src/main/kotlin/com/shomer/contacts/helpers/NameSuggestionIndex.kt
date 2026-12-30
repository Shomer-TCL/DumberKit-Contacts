package com.shomer.contacts.helpers

import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.models.contacts.Contact
import java.util.IdentityHashMap

/** One lightweight immutable label index for all three editor name fields. */
class NameSuggestionIndex(rows: List<Contact>, name: (Contact) -> String) {
    private data class Entry(val row: Contact,val label:String,val normalized:String)
    private val entries=rows.map { row -> name(row).let { Entry(row,it,it.normalizeString()) } }
    private val labels=IdentityHashMap<Contact,String>(entries.size).apply { this@NameSuggestionIndex.entries.forEach { put(it.row,it.label) } }

    fun label(row: Contact)=labels[row].orEmpty()

    fun find(query:String):List<Contact> {
        if(query.isBlank()) return emptyList()
        val normalized=query.normalizeString()
        val prefix=ArrayList<Contact>(35)
        val contains=ArrayList<Contact>(35)
        for(entry in entries) {
            if(entry.normalized.startsWith(normalized,true)) {
                prefix.add(entry.row)
                if(prefix.size==35) break
            } else if(contains.size<35 && entry.normalized.contains(normalized,true)) contains.add(entry.row)
        }
        return prefix+contains.take(35-prefix.size)
    }
}
