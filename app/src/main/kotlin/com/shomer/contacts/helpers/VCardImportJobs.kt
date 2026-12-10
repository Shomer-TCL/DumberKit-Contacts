package com.shomer.contacts.helpers

import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.shomer.contacts.R
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.Executors

internal enum class ImportPhase {
    PREPARING, QUEUED, READING, WRITING, DONE, INVALID_FILE, CANNOT_START;
    val active get() = when (this) {
        PREPARING, QUEUED, READING, WRITING -> true
        DONE, INVALID_FILE, CANNOT_START -> false
    }
}

internal data class ImportStatus(
    val id: String,
    val phase: ImportPhase,
    val total: Int = 0,
    val checkpoint: ImportCheckpoint = ImportCheckpoint(),
) {
    val active get() = phase.active

    fun describe(context: Context): String {
        val counts = context.getString(
            R.string.vcard_import_counts, checkpoint.imported, checkpoint.failed, checkpoint.uncertain,
        )
        return when (phase) {
            ImportPhase.PREPARING, ImportPhase.READING -> context.getString(R.string.vcard_import_reading)
            ImportPhase.QUEUED -> context.getString(R.string.vcard_import_queued)
            ImportPhase.WRITING -> context.getString(R.string.vcard_import_progress, checkpoint.next, total, counts)
            ImportPhase.DONE -> context.getString(R.string.vcard_import_finished, counts)
            ImportPhase.INVALID_FILE -> context.getString(R.string.vcard_import_invalid_file)
            ImportPhase.CANNOT_START -> context.getString(R.string.vcard_import_cannot_start, counts)
        }
    }
}

/** One confirmed import at a time. The Activity observes it; it does not own it. */
internal class VCardImportJobs private constructor(private val app: Context) {
    companion object {
        const val KEY_JOB = "vcard_import_id"

        @Volatile private var instance: VCardImportJobs? = null
        fun get(context: Context): VCardImportJobs = instance ?: synchronized(this) {
            instance ?: VCardImportJobs(context.applicationContext).also { instance = it }
        }
    }

    private val preferences = app.getSharedPreferences("vcard_import_job", Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()
    private val directory = File(app.noBackupFilesDir, "vcard-import")
    @Volatile private var latest = load()
    private val changes = MutableLiveData<ImportStatus?>(latest)
    val updates: LiveData<ImportStatus?> = changes
    @Volatile private var staging = false

    fun current(): ImportStatus? = latest

    /** A null ID means there is already an active job. Called after confirmation. */
    @Synchronized
    fun start(openInput: () -> InputStream?): String? {
        if (staging || latest?.active == true) return null
        val id = UUID.randomUUID().toString()
        staging = true
        executor.execute {
            val initial = ImportStatus(id, ImportPhase.PREPARING)
            try {
                save(initial)
                if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Import storage unavailable")
                withStagedVCard(directory, openInput) { temp ->
                    if (!temp.renameTo(file(id))) throw IOException("Cannot prepare import")
                }
                save(initial.copy(phase = ImportPhase.QUEUED))
            } catch (_: Exception) {
                val failed = initial.copy(phase = ImportPhase.INVALID_FILE)
                runCatching { save(failed) }.onFailure {
                    // With no writable journal, no provider writes have begun.
                    latest = failed
                    display(failed)
                }
                file(id).delete()
                return@execute
            } finally {
                staging = false
            }
            enqueue(id)
        }
        return id
    }

    /** Restore a durable job after process death; an incomplete source copy never wrote contacts. */
    fun recover() {
        executor.execute {
            val saved = latest
            if (saved?.phase == ImportPhase.PREPARING && !staging) {
                runCatching { save(saved.copy(phase = ImportPhase.CANNOT_START)) }
            } else if (saved?.active == true && !staging) {
                enqueue(saved.id)
            }
            val keep = latest?.takeIf { it.active }?.let { file(it.id).name }
            directory.listFiles()?.forEach { if (it.isFile && it.name != keep) it.delete() }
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
            .putInt("uncertain", cp.uncertain).putBoolean("writing", cp.writing).commit()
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
            )
            require(total <= MAX_VCARD_IMPORT_CONTACTS && checkpoint.isConsistent(total))
            ImportStatus(id, phase, total, checkpoint)
        }
        // Stop corrupted jobs. Do not resume from an untrusted index or leave the UI blocked.
        return known.getOrElse { ImportStatus("", ImportPhase.CANNOT_START) }
    }
}
