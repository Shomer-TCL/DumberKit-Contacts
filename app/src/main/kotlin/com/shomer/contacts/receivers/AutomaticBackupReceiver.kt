package com.shomer.contacts.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Operation
import com.shomer.contacts.extensions.backupContacts

class AutomaticBackupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        enqueueBackupWork(context::backupContacts)
    }
}


// Keep only the asynchronous WorkManager database enqueue under the broadcast's
// lifetime. The export itself runs as a durable worker outside the receiver limit.
internal fun BroadcastReceiver.enqueueBackupWork(enqueue: () -> Operation?) {
    val pending = goAsync()
    try {
        val operation = enqueue()
        if (operation == null) {
            pending.finish()
        } else {
            operation.result.addListener({ pending.finish() }, Runnable::run)
        }
    } catch (_: RuntimeException) {
        pending.finish()
    }
}
