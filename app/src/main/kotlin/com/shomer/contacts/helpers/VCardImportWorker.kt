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
import java.io.IOException

/** Android can run this after leaving the screen or restarting the app process. */
class VCardImportWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val jobs = VCardImportJobs.get(context)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    override fun doWork(): Result {
        val id = inputData.getString(VCardImportJobs.KEY_JOB) ?: return Result.failure()
        var status = jobs.current()?.takeIf { it.id == id && it.active } ?: return Result.success()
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
            try {
                setForegroundAsync(foreground).get()
            } catch (e: java.util.concurrent.ExecutionException) {
                logImportFailure("foreground", e.cause ?: e)
                // Some OS versions temporarily refuse foreground work in the background.
                // Retain the private stage and exact checkpoint for bounded retry.
                if (isStopped || runAttemptCount < 3) return Result.retry()
                return finish(status.copy(phase = ImportPhase.CANNOT_START))
            }
            if (isStopped) return Result.retry()

            val importer = VcfImporter(applicationContext)
            val files: List<java.io.File>
            val partCounts: List<Int>
            try {
                files = jobs.partFiles(status)
                // Verify and parse every part before the first provider write.
                // Only one part is held in memory at a time.
                partCounts = files.map {
                    if (isStopped) return Result.retry()
                    visitStagedVCards(it) { _, _ -> if (isStopped) return Result.retry() }
                        .also { count -> require(count in 1..MAX_VCARD_IMPORT_CONTACTS) }
                }
            } catch (e: Exception) {
                logImportFailure("read", e)
                if (isStopped || Thread.currentThread().isInterrupted) return Result.retry()
                return finish(status.copy(phase = ImportPhase.INVALID_FILE))
            }
            val total = partCounts.sum()
            if ((status.total != 0 && status.total != total) || !status.checkpoint.isConsistent(total)) {
                return finish(status.copy(phase = ImportPhase.INVALID_FILE))
            }
            val target = status.target?.takeIf { it == PinnedLocalAccount.device(applicationContext) }
                ?: return finish(status.copy(phase = ImportPhase.CANNOT_START))
            status = status.copy(phase = ImportPhase.WRITING, total = total)
            jobs.save(status)
            var lastUpdate = 0L
            var offset = 0
            for ((partIndex, file) in files.withIndex()) {
                if (isStopped) return Result.retry()
                val count = partCounts[partIndex]
                val end = offset + count
                if (status.checkpoint.next < end) {
                    val visited = visitStagedVCards(file) { index, card ->
                        if (isStopped) return Result.retry()
                        if (index >= count) return finish(status.copy(phase = ImportPhase.INVALID_FILE))
                        if (offset + index < status.checkpoint.next) return@visitStagedVCards
                        if (PinnedLocalAccount.device(applicationContext) != target)
                            return finish(status.copy(phase = ImportPhase.CANNOT_START))
                        status = status.copy(checkpoint = status.checkpoint.begin())
                        jobs.save(status, publish = false)
                        val outcome = try {
                            importer.insert(card, target)
                        } catch (e: Exception) {
                            logImportFailure("insert", e)
                            ImportOutcome.UNCERTAIN
                        }
                        status = status.copy(checkpoint = status.checkpoint.finish(outcome))
                        jobs.save(status, publish = false)
                        if (outcome == ImportOutcome.IMPORTED) ContactsChanges.pending = true
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastUpdate >= 350L || status.checkpoint.next == end) {
                            lastUpdate = now
                            jobs.display(status)
                            runCatching { notifications.notify(NOTIFICATION_ID, notification(status)) }
                        }
                    }
                    if (visited != count) return finish(status.copy(phase = ImportPhase.INVALID_FILE))
                }
                offset = end
            }
            return finish(status.copy(phase = ImportPhase.DONE))
        } catch (e: IOException) {
            logImportFailure("checkpoint", e)
            // Do not proceed after a failed checkpoint. A rescheduled worker
            // will resume from the last durable record and skip an uncertain write.
            return Result.retry()
        } catch (e: Exception) {
            logImportFailure("import", e)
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
        jobs.discardStage(status.id)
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
