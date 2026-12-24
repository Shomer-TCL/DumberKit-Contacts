package com.shomer.contacts.extensions

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import androidx.core.app.AlarmManagerCompat
import androidx.core.content.FileProvider
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.WorkManager
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import com.shomer.contacts.BuildConfig
import com.shomer.contacts.R
import com.shomer.contacts.helpers.AUTOMATIC_BACKUP_REQUEST_CODE
import com.shomer.contacts.helpers.Config
import com.shomer.contacts.helpers.AutomaticBackupPlan
import com.shomer.contacts.helpers.ContactsBackupWorker
import com.shomer.contacts.receivers.AutomaticBackupReceiver
import org.joda.time.DateTime
import java.io.File

val Context.config: Config get() = Config.newInstance(applicationContext)
fun Context.getCachePhotoUri(file: File = getCachePhoto()) = FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.provider", file)

@SuppressLint("UseCompatLoadingForDrawables")
fun Context.getPackageDrawable(packageName: String): Drawable {
    return resources.getDrawable(
        when (packageName) {
            TELEGRAM_PACKAGE -> R.drawable.ic_telegram_rect_vector
            SIGNAL_PACKAGE -> R.drawable.ic_signal_rect_vector
            WHATSAPP_PACKAGE -> R.drawable.ic_whatsapp_rect_vector
            VIBER_PACKAGE -> R.drawable.ic_viber_rect_vector
            else -> R.drawable.ic_threema_rect_vector
        }, theme
    )
}

fun Context.getAutomaticBackupIntent(): PendingIntent {
    val intent = Intent(this, AutomaticBackupReceiver::class.java)
    return PendingIntent.getBroadcast(this, AUTOMATIC_BACKUP_REQUEST_CODE, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

fun Context.scheduleNextAutomaticBackup() {
    if (config.autoBackup) {
        val backupAtMillis = AutomaticBackupPlan.next(DateTime.now()).millis
        val pendingIntent = getAutomaticBackupIntent()
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            AlarmManagerCompat.setAndAllowWhileIdle(alarmManager, AlarmManager.RTC_WAKEUP, backupAtMillis, pendingIntent)
        } catch (e: Exception) {
            pendingIntent.cancel()
            showErrorToast(e)
        }
    }
}

private fun Context.findAutomaticBackupIntent(): PendingIntent? = PendingIntent.getBroadcast(
    this, AUTOMATIC_BACKUP_REQUEST_CODE, Intent(this, AutomaticBackupReceiver::class.java),
    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
)

/**
 * Sets the daily alarm again every time, and makes a backup now if the last one was missed. That an intent for the
 * alarm still exists says nothing: Android keeps it after a Force stop, which removes the alarm itself. An alarm that
 * is due but not delivered yet isn't lost either, that day's backup is then the missed one.
 */
fun Context.ensureAutomaticBackupScheduled() {
    checkAndBackupContactsOnBoot()
}

fun Context.cancelScheduledAutomaticBackup() {
    val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
    findAutomaticBackupIntent()?.let { pending ->
        alarmManager.cancel(pending)
        pending.cancel()
    }
    WorkManager.getInstance(applicationContext).cancelUniqueWork(ContactsBackupWorker.WORK_NAME)
}

fun Context.checkAndBackupContactsOnBoot(): Operation? {
    if (!isRPlus() || !config.autoBackup) return null
    if (AutomaticBackupPlan.isMissed(config.lastAutoBackupTime, DateTime.now())) return backupContacts()
    scheduleNextAutomaticBackup()
    return null
}

/** Enqueue a durable job rather than running provider I/O in a broadcast receiver. */
fun Context.backupContacts(): Operation? {
    if (!isRPlus() || !config.autoBackup) return null
    scheduleNextAutomaticBackup()
    return WorkManager.getInstance(applicationContext).enqueueUniqueWork(
        ContactsBackupWorker.WORK_NAME,
        ExistingWorkPolicy.KEEP,
        OneTimeWorkRequestBuilder<ContactsBackupWorker>().build()
    )
}
