package com.shomer.contacts.helpers

import android.content.Context
import android.net.Uri
import com.shomer.contacts.App
import com.shomer.contacts.BuildConfig

/** Process generation: a committed mutation invalidates even when no Activity owns the list. */
object ContactsChanges {
    @Volatile private var app: App? = null
    internal fun attach(application:App) { app=application }
    @Volatile var pending = false
        set(value) {
            field=value
            if(value) app?.let { it.contactLists.invalidate(); notifyCompanion(it) }
        }

    internal val companionUri:Uri
        get()=Uri.parse("content://${BuildConfig.APPLICATION_ID}.contactsprovider/contacts")

    /** Wake verified companions to re-query; no names, numbers, contact IDs or policy payload. */
    internal fun notifyCompanion(context:Context) {
        runCatching { context.contentResolver.notifyChange(companionUri,null) }
    }
}
