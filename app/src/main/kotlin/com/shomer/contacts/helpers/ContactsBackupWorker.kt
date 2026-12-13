package com.shomer.contacts.helpers

import android.content.Context
import android.provider.DocumentsContract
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
import org.fossify.commons.helpers.ContactsHelper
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
        val sources = config.autoBackupContactSources.toSet()
        val folderPath = config.autoBackupFolder
        val filenamePattern = config.autoBackupFilename
        val filename = AutomaticBackupPlan.filename(filenamePattern, DateTime.now())

        if (sources.isEmpty()) return@withContext Result.success() // Legacy name-only selection needs approval again.
        if (folderPath.isBlank() || filename == null ||
            !app.hasPermission(PERMISSION_READ_CONTACTS)) return@withContext failed()

        var parts = emptyList<BackupPart>()
        try {
            val contacts = withTimeoutOrNull(COLLECT_TIMEOUT_MS) { collectContacts(app) }
                ?: return@withContext failed()
            val selection = ExportAccounts.filter(app, contacts, sources)
            if (selection.isEmpty()) return@withContext Result.success()
            if (!destinationStillCurrent(app, folderPath, filenamePattern, sources)) return@withContext Result.success()
            val folder = File(folderPath)
            val path = File(folder, filename).absolutePath
            val parent = if (app.hasProperStoredFirstParentUri(path))
                app.createDocumentUriUsingFirstParentTreeUri(folder.absolutePath) else null
            val occupied = if (parent != null) ContactBackupParts.existingNames(app, parent)
                else folder.list()?.toSet().orEmpty()
            parts = ContactBackupParts.stage(app, filename, selection) { it in occupied }
            val allowed = {
                ensureActive()
                app.hasPermission(PERMISSION_READ_CONTACTS) && destinationStillCurrent(app, folderPath, filenamePattern, sources)
            }
            if (parent != null) ContactBackupParts.writeTree(app, parent, parts, allowed)
            else ContactBackupParts.writeLocal(folder, parts, allowed)
            config.lastAutoBackupTime = DateTime.now().millis
            config.automaticBackupProblem = false
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed()
        } finally {
            parts.forEach { it.file.delete() }
        }
    }

    private fun destinationStillCurrent(app: Context, folder: String, pattern: String, sources: Set<String>): Boolean =
        app.config.run {
            autoBackup && autoBackupFolder == folder && autoBackupFilename == pattern &&
                autoBackupContactSources == sources
        }

    private fun failed(): Result {
        applicationContext.config.automaticBackupProblem = true
        return Result.failure()
    }

    private suspend fun collectContacts(app: Context): ArrayList<Contact> =
        suspendCancellableCoroutine { continuation ->
            val delivered = AtomicBoolean(false)
            ContactsHelper(app).getContacts(true, false, hashSetOf()) { contacts ->
                if (delivered.compareAndSet(false, true) && continuation.isActive) {
                    continuation.resume(ArrayList(contacts))
                }
            }
        }

    internal companion object {
        const val WORK_NAME = "contacts-automatic-backup"
        private const val COLLECT_TIMEOUT_MS = 45_000L
    }
}
