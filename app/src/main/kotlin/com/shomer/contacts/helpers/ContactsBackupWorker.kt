package com.shomer.contacts.helpers

import android.content.Context
import android.provider.ContactsContract.RawContacts
import android.provider.DocumentsContract
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.shomer.contacts.extensions.config
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.fossify.commons.extensions.createDocumentUriUsingFirstParentTreeUri
import org.fossify.commons.extensions.getDoesFilePathExist
import org.fossify.commons.extensions.hasPermission
import org.fossify.commons.extensions.hasProperStoredFirstParentUri
import org.fossify.commons.helpers.isRPlus
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.PERMISSION_READ_CONTACTS
import org.fossify.commons.models.contacts.Contact
import org.joda.time.DateTime
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ContactsBackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext
        val config = app.config
        if (!isRPlus() || !config.autoBackup) return@withContext Result.success()
        val leftOut = config.autoBackupLeftOut
        val folderPath = config.autoBackupFolder
        val filenamePattern = config.autoBackupFilename
        val filename = AutomaticBackupPlan.filename(filenamePattern, DateTime.now())

        if (folderPath.isBlank() || filename == null ||
            !app.hasPermission(PERMISSION_READ_CONTACTS)) return@withContext failed("folder, name or contacts permission")

        var parts = emptyList<BackupPart>()
        try {
            val contacts = withTimeoutOrNull(COLLECT_TIMEOUT_MS) { collectContacts(app) }
                ?: return@withContext failed("reading the contacts took too long")
            val selection = ExportAccounts.allExcept(app, contacts, leftOut)
            if (selection.isEmpty()) {
                // Nothing to save is fine on an empty phone, or when everything there was left out on purpose.
                val missed = leftOut.isEmpty() && contactsOnPhone(app) > 0
                return@withContext if (missed) failed("no contacts were read") else Result.success()
            }
            if (!destinationStillCurrent(app, folderPath, filenamePattern, leftOut)) return@withContext Result.success()
            val folder = File(folderPath)
            val path = File(folder, filename).absolutePath
            val parent = if (app.hasProperStoredFirstParentUri(path))
                app.createDocumentUriUsingFirstParentTreeUri(folder.absolutePath) else null
            val occupied = if (parent != null) ContactBackupParts.existingNames(app, parent)
                else folder.list()?.toSet().orEmpty()
            parts = ContactBackupParts.stage(app, filename, selection) { it in occupied }
            val allowed = {
                ensureActive()
                app.hasPermission(PERMISSION_READ_CONTACTS) && destinationStillCurrent(app, folderPath, filenamePattern, leftOut)
            }
            if (parent != null) ContactBackupParts.writeTree(app, parent, parts, allowed)
            else ContactBackupParts.writeLocal(folder, parts, allowed)
            config.lastAutoBackupTime = DateTime.now().millis
            config.automaticBackupProblem = false
            Log.i(TAG, "saved ${selection.size} contacts")
            BackupFailureNotice.clear(app)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Without the message: it can quote contact data.
            failed("${e.javaClass.name} at ${e.stackTrace.take(6).joinToString(" < ")}")
        } finally {
            parts.forEach { it.file.delete() }
        }
    }

    private fun destinationStillCurrent(app: Context, folder: String, pattern: String, leftOut: Set<String>): Boolean =
        app.config.run {
            autoBackup && autoBackupFolder == folder && autoBackupFilename == pattern &&
                autoBackupLeftOut == leftOut
        }

    /** The owner relies on these backups, so a failed one is told, not only marked in Settings. */
    private fun failed(reason: String): Result {
        Log.w(TAG, "backup failed: $reason")
        applicationContext.config.automaticBackupProblem = true
        BackupFailureNotice.show(applicationContext)
        return Result.failure()
    }

    private fun contactsOnPhone(app: Context): Int =
        app.contentResolver.query(RawContacts.CONTENT_URI, arrayOf(RawContacts._ID), "${RawContacts.DELETED} = 0", null, null)
            ?.use { it.count } ?: 0

    private suspend fun collectContacts(app: Context): ArrayList<Contact> =
        suspendCancellableCoroutine { continuation ->
            val delivered = AtomicBoolean(false)
            app.getAllContactsWithLocal { contacts ->
                if (delivered.compareAndSet(false, true) && continuation.isActive) {
                    continuation.resume(ArrayList(contacts))
                }
            }
        }

    internal companion object {
        const val WORK_NAME = "contacts-automatic-backup"
        private const val TAG = "ContactsBackup"
        private const val COLLECT_TIMEOUT_MS = 45_000L
    }
}
