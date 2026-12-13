package com.shomer.contacts.helpers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.shomer.contacts.R
import com.shomer.contacts.activities.SettingsActivity
import org.fossify.commons.helpers.ContactsHelper
import java.io.IOException

/** Android can run this after leaving the screen or restarting the app process. */
class VCardImportWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val jobs = VCardImportJobs.get(context)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    override fun doWork(): Result {
        val id = inputData.getString(VCardImportJobs.KEY_JOB) ?: return Result.failure()
        var status = jobs.current()?.takeIf { it.id == id && it.active } ?: return Result.success()
        val file = jobs.file(id)
        try {
            status = status.copy(phase = ImportPhase.READING, checkpoint = status.checkpoint.onRestart())
            jobs.save(status)
            notifications.createNotificationChannel(
                NotificationChannel(CHANNEL, applicationContext.getString(R.string.vcard_import_title), NotificationManager.IMPORTANCE_LOW),
            )
            val foreground = if (Build.VERSION.SDK_INT >= 29) {
                ForegroundInfo(NOTIFICATION_ID, notification(status), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                ForegroundInfo(NOTIFICATION_ID, notification(status))
            }
            setForegroundAsync(foreground).get()
            if (isStopped) return Result.retry()

            val importer = VcfImporter(applicationContext)
            val contacts = try { importer.read(file) } catch (_: Exception) {
                return finish(status.copy(phase = ImportPhase.INVALID_FILE))
            }
            if (contacts.isEmpty() || contacts.size > MAX_VCARD_IMPORT_CONTACTS ||
                (status.total != 0 && status.total != contacts.size) || !status.checkpoint.isConsistent(contacts.size)
            ) {
                return finish(status.copy(phase = ImportPhase.INVALID_FILE))
            }
            val target = status.target?.takeIf { it == PinnedLocalAccount.device(applicationContext) }
                ?: return finish(status.copy(phase = ImportPhase.CANNOT_START))
            status = status.copy(phase = ImportPhase.WRITING, total = contacts.size)
            jobs.save(status)
            var lastUpdate = 0L
            for (index in status.checkpoint.next until contacts.size) {
                if (isStopped) return Result.retry()
                if (PinnedLocalAccount.device(applicationContext) != target)
                    return finish(status.copy(phase = ImportPhase.CANNOT_START))
                status = status.copy(checkpoint = status.checkpoint.begin())
                jobs.save(status, publish = false)
                val outcome = try {
                    importer.insert(contacts[index], target)
                } catch (_: Exception) {
                    ImportOutcome.UNCERTAIN
                }
                status = status.copy(checkpoint = status.checkpoint.finish(outcome))
                jobs.save(status, publish = false)
                if (outcome == ImportOutcome.IMPORTED) ContactsChanges.pending = true
                val now = SystemClock.elapsedRealtime()
                if (now - lastUpdate >= 350L || status.checkpoint.next == contacts.size) {
                    lastUpdate = now
                    jobs.display(status)
                    runCatching { notifications.notify(NOTIFICATION_ID, notification(status)) }
                }
            }
            return finish(status.copy(phase = ImportPhase.DONE))
        } catch (_: IOException) {
            // Do not proceed after a failed checkpoint. A rescheduled worker
            // will resume from the last durable record and skip an uncertain write.
            return Result.retry()
        } catch (_: Exception) {
            if (isStopped) return Result.retry()
            return try {
                finish(status.copy(phase = ImportPhase.CANNOT_START, checkpoint = status.checkpoint.onRestart()))
            } catch (_: IOException) {
                Result.retry()
            }
        }
    }

    private fun finish(status: ImportStatus): Result {
        jobs.save(status)
        jobs.file(status.id).delete()
        runCatching { notifications.notify(RESULT_ID, notification(status)) }
        return if (status.phase == ImportPhase.DONE && status.checkpoint.imported + status.checkpoint.duplicates > 0) Result.success() else Result.failure()
    }

    private fun notification(status: ImportStatus): Notification {
        val app = applicationContext
        val open = PendingIntent.getActivity(
            app, 0,
            Intent(app, SettingsActivity::class.java).putExtra(SettingsActivity.SHOW_VCARD_IMPORT, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(app, CHANNEL)
            .setContentTitle(app.getString(R.string.vcard_import_title))
            .setContentText(status.describe(app))
            .setStyle(NotificationCompat.BigTextStyle().bigText(status.describe(app)))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOnlyAlertOnce(true)
            .setOngoing(status.active)
            .setAutoCancel(!status.active)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .apply {
                if (status.active) setProgress(status.total, status.checkpoint.next, status.total == 0)
            }
            .build()
    }

    private companion object {
        const val CHANNEL = "vcard_import"
        const val NOTIFICATION_ID = 431
        const val RESULT_ID = 432
    }
}
