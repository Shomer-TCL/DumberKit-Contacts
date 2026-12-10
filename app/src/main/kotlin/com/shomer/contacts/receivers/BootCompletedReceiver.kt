package com.shomer.contacts.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.shomer.contacts.extensions.checkAndBackupContactsOnBoot

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Repairs the alarm and enqueues any overdue work; no provider reads here.
        if (intent.action in BOOT_ACTIONS) enqueueBackupWork(context::checkAndBackupContactsOnBoot)
    }

    private companion object {
        val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON", "com.htc.intent.action.QUICKBOOT_POWERON"
        )
    }
}
