package com.shomer.contacts.helpers

import android.content.Context
import android.os.CancellationSignal
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.Future
import java.util.concurrent.ScheduledFuture
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.shomer.contacts.R
import com.shomer.contacts.App
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.Executors

internal enum class ImportPhase {
    PREPARING, QUEUED, READING, WRITING, DONE, INVALID_FILE, CANNOT_START, CANCELED;
    val active get() = when (this) {
        PREPARING, QUEUED, READING, WRITING -> true
        DONE, INVALID_FILE, CANNOT_START, CANCELED -> false
    }
}

internal data class ImportStatus(
    val id: String,
    val phase: ImportPhase,
    val total: Int = 0,
    val checkpoint: ImportCheckpoint = ImportCheckpoint(),
    val target: PinnedLocalAccount? = null,
) {
    val active get() = phase.active

    fun describe(context: Context): String {
        val counts = context.getString(
            R.string.vcard_import_counts, checkpoint.imported, checkpoint.failed, checkpoint.uncertain, checkpoint.duplicates,
        )
        return when (phase) {
            ImportPhase.PREPARING, ImportPhase.READING -> context.getString(R.string.vcard_import_reading)
            ImportPhase.QUEUED -> context.getString(R.string.vcard_import_queued)
            ImportPhase.WRITING -> context.getString(R.string.vcard_import_progress, checkpoint.next, total, counts)
            ImportPhase.DONE -> context.getString(R.string.vcard_import_finished, counts)
            ImportPhase.INVALID_FILE -> context.getString(R.string.vcard_import_invalid_file)
            ImportPhase.CANCELED -> context.getString(R.string.contacts_import_preparation_canceled)
            ImportPhase.CANNOT_START -> context.getString(R.string.vcard_import_cannot_start, counts)
        }
    }
}

/** One confirmed import at a time. The Activity observes it; it does not own it. */
internal class VCardImportJobs(private val app: App) {
    companion object {
        const val KEY_JOB = "vcard_import_id"

        fun get(context: Context): VCardImportJobs = (context.applicationContext as App).vCardImportJobs
    }

    private val preferences = app.getSharedPreferences("vcard_import_job", Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()
    private val directory = File(app.noBackupFilesDir, "vcard-import")
    @Volatile private var latest = load()
    private val changes = MutableLiveData<ImportStatus?>(latest)
    val updates: LiveData<ImportStatus?> = changes
    private class Preparation(val initial: ImportStatus) {
        val signal = CancellationSignal()
        @Volatile var task: Future<*>? = null
        @Volatile var timeout: ScheduledFuture<*>? = null
    }
    private val preparationPool = ThreadPoolExecutor(0, 2, 30, TimeUnit.SECONDS, SynchronousQueue())
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private val canceller = ThreadPoolExecutor(0, 2, 30, TimeUnit.SECONDS,
        SynchronousQueue(), ThreadPoolExecutor.DiscardPolicy())
    @Volatile private var preparing: Preparation? = null

    fun current(): ImportStatus? = latest

    /** A null ID means there is already an active job. Called after confirmation. */
    @Synchronized
    fun start(openInput: (CancellationSignal) -> InputStream?): String? {
        if (preparing != null || latest?.active == true) return null
        val target = runCatching { PinnedLocalAccount.device(app) }.getOrNull() ?: return null
        val id = UUID.randomUUID().toString()
        val state = Preparation(ImportStatus(id, ImportPhase.PREPARING, target = target))
        preparing = state
        latest = state.initial
        display(state.initial)
        try {
            state.task = preparationPool.submit {
                try {
                    synchronized(this) {
                        if (preparing !== state) return@submit
                        save(state.initial)
                    }
                    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Import storage unavailable")
                    withStagedVCard(directory, { openInput(state.signal) }) { temp ->
                        synchronized(this) {
                            if (preparing !== state) throw IOException("Preparation canceled")
                            if (!temp.renameTo(file(id))) throw IOException("Cannot prepare import")
                            save(state.initial.copy(phase = ImportPhase.QUEUED))
                            preparing = null
                            state.timeout?.cancel(false)
                        }
                    }
                    executor.execute { enqueue(id) }
                } catch (_: Exception) {
                    finishPreparation(state, ImportPhase.INVALID_FILE)
                    file(id).delete()
                }
            }
            state.timeout = watchdog.schedule({
                finishPreparation(state, ImportPhase.CANNOT_START, stopIo = true)
            }, 45, TimeUnit.SECONDS)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            finishPreparation(state, ImportPhase.CANNOT_START)
        }
        return id
    }

    fun cancelPreparation(id: String) {
        preparing?.takeIf { it.initial.id == id }?.let {
            finishPreparation(it, ImportPhase.CANCELED, stopIo = true)
        }
    }

    @Synchronized
    private fun finishPreparation(state: Preparation, phase: ImportPhase, stopIo: Boolean = false) {
        if (preparing !== state) return
        preparing = null
        state.timeout?.cancel(false)
        if (stopIo) {
            state.task?.cancel(true)
            canceller.execute { state.signal.cancel() }
        }
        val terminal = state.initial.copy(phase = phase)
        runCatching { save(terminal) }.onFailure {
            latest = terminal
            display(terminal)
        }
    }

    /** Restore a durable job after process death; a canceled or incomplete copy cannot reach the writer. */
    fun recover() {
        executor.execute {
            synchronized(this) {
                if (preparing != null) return@execute
                val saved = latest
                if (saved?.phase == ImportPhase.PREPARING) {
                    runCatching { save(saved.copy(phase = ImportPhase.CANNOT_START)) }
                } else if (saved?.active == true) {
                    enqueue(saved.id)
                }
                val keep = latest?.takeIf { it.active }?.let { file(it.id).name }
                directory.listFiles()?.forEach { if (it.isFile && it.name != keep) it.delete() }
            }
        }
    }

    private fun enqueue(id: String) {
        val request = OneTimeWorkRequestBuilder<VCardImportWorker>()
            .setInputData(workDataOf(KEY_JOB to id))
            .build()
        // KEEP avoids duplicate workers when the app reopens after enqueueing.
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork("vcard-import-$id", ExistingWorkPolicy.KEEP, request)
                .result.get()
        }
        // Leave a failed enqueue durable and queued; the next app launch can enqueue it again.
    }

    fun file(id: String): File = File(directory, "${UUID.fromString(id)}.vcf")

    /** Commit before exposing a checkpoint. If disk refuses it, don't write any more contacts. */
    @Synchronized
    fun save(value: ImportStatus, publish: Boolean = true) {
        val cp = value.checkpoint
        val persisted = preferences.edit()
            .putString("id", value.id).putString("phase", value.phase.name).putInt("total", value.total)
            .putInt("next", cp.next).putInt("imported", cp.imported).putInt("failed", cp.failed)
            .putInt("uncertain", cp.uncertain).putBoolean("writing", cp.writing).putInt("duplicates", cp.duplicates)
            .putBoolean("target_pinned", value.target != null).putString("target_name", value.target?.name)
            .putString("target_type", value.target?.type).commit()
        if (!persisted) throw IOException("Could not save import checkpoint")
        latest = value
        if (publish) changes.postValue(value)
    }

    fun display(status: ImportStatus) {
        changes.postValue(status)
    }

    private fun load(): ImportStatus? {
        val id = preferences.getString("id", null) ?: return null
        val known = runCatching {
            require(UUID.fromString(id).toString() == id)
            val phase = ImportPhase.valueOf(preferences.getString("phase", "").orEmpty())
            val total = preferences.getInt("total", 0)
            val checkpoint = ImportCheckpoint(
                preferences.getInt("next", 0), preferences.getInt("imported", 0), preferences.getInt("failed", 0),
                preferences.getInt("uncertain", 0), preferences.getBoolean("writing", false),
                preferences.getInt("duplicates", 0),
            )
            require(total <= MAX_VCARD_IMPORT_CONTACTS && checkpoint.isConsistent(total))
            val target = if (preferences.getBoolean("target_pinned", false))
                PinnedLocalAccount(preferences.getString("target_name", null), preferences.getString("target_type", null)) else null
            ImportStatus(id, if (phase.active && target == null) ImportPhase.CANNOT_START else phase,
                total, if (phase.active && target == null) checkpoint.onRestart() else checkpoint, target)
        }
        // Stop corrupted jobs. Do not resume from an untrusted index or leave the UI blocked.
        return known.getOrElse { ImportStatus("", ImportPhase.CANNOT_START) }
    }
}
