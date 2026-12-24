package com.shomer.contacts.helpers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.shomer.contacts.R
import com.shomer.contacts.activities.SettingsActivity

/** Says that the automatic backup failed. It stays until a backup is made or the owner dismisses it. */
internal object BackupFailureNotice {
    private const val CHANNEL = "automatic_backup"
    private const val ID = 433

    fun show(app: Context) {
        val notifications = app.getSystemService(NotificationManager::class.java)
        val title = app.getString(R.string.contacts_backup_failed_title)
        val text = app.getString(R.string.contacts_backup_failed_text)
        val open = PendingIntent.getActivity(
            app, ID, Intent(app, SettingsActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching {
            notifications.createNotificationChannel(NotificationChannel(CHANNEL,
                app.getString(R.string.contacts_backup_channel), NotificationManager.IMPORTANCE_DEFAULT))
            notifications.notify(ID, NotificationCompat.Builder(app, CHANNEL)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build())
        }
    }

    fun clear(app: Context) = app.getSystemService(NotificationManager::class.java).cancel(ID)
}
