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

        if (sources.isEmpty() || folderPath.isBlank() || filename == null ||
            !app.hasPermission(PERMISSION_READ_CONTACTS)) return@withContext failed()

        var stage: File? = null
        try {
            val contacts = withTimeoutOrNull(COLLECT_TIMEOUT_MS) { collectContacts(app, sources) }
                ?: return@withContext failed()
            if (contacts.isEmpty()) return@withContext Result.success() // Nothing saved; don't advance timestamp.
            if (!destinationStillCurrent(app, folderPath, filenamePattern, sources)) return@withContext Result.success()
            val temporary = File.createTempFile("contacts-backup-", ".vcf", app.cacheDir)
            stage = temporary
            val exported = withTimeoutOrNull(EXPORT_TIMEOUT_MS) { stageExport(app, temporary, contacts) }
            if (exported != VcfExporter.ExportResult.EXPORT_OK) return@withContext failed()
            ensureActive()
            if (!destinationStillCurrent(app, folderPath, filenamePattern, sources)) return@withContext Result.success()

            val folder = File(folderPath)
            val path = File(folder, filename).absolutePath
            if (app.hasProperStoredFirstParentUri(path)) {
                val name = AutomaticBackupPlan.nextDocumentName(filename) {
                    app.getDoesFilePathExist(File(folder, it).absolutePath)
                }
                val parent = app.createDocumentUriUsingFirstParentTreeUri(folder.absolutePath)
                val resolver = app.contentResolver
                val uri = DocumentsContract.createDocument(resolver, parent, "text/x-vcard", name)
                    ?: throw IOException("Backup document was not created")
                var published = false
                try {
                    val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open backup document")
                    output.use { stream -> temporary.inputStream().use { input -> input.copyTo(stream) } }
                    ensureActive()
                    if (!destinationStillCurrent(app, folderPath, filenamePattern, sources)) return@withContext Result.success()
                    published = true
                } finally {
                    if (!published) runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                }
            } else {
                AutomaticBackupPlan.publishLocal(folder, filename) { pending ->
                    temporary.copyTo(pending, overwrite = true)
                    ensureActive()
                    if (!destinationStillCurrent(app, folderPath, filenamePattern, sources)) {
                        throw CancellationException("Backup destination changed")
                    }
                }
            }
            config.lastAutoBackupTime = DateTime.now().millis
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed()
        } finally {
            stage?.delete()
        }
    }

    private fun destinationStillCurrent(app: Context, folder: String, pattern: String, sources: Set<String>): Boolean =
        app.config.run {
            autoBackup && autoBackupFolder == folder && autoBackupFilename == pattern &&
                autoBackupContactSources == sources
        }

    private fun failed(): Result {
        applicationContext.toast(org.fossify.commons.R.string.exporting_failed)
        return Result.failure()
    }

    private suspend fun collectContacts(app: Context, sources: Set<String>): ArrayList<Contact> =
        suspendCancellableCoroutine { continuation ->
            val delivered = AtomicBoolean(false)
            ContactsHelper(app).getContactsToExport(selectedContactSources = sources) { contacts ->
                if (delivered.compareAndSet(false, true) && continuation.isActive) {
                    continuation.resume(ArrayList(contacts))
                }
            }
        }

    private suspend fun stageExport(app: Context, path: File, contacts: ArrayList<Contact>): VcfExporter.ExportResult =
        suspendCancellableCoroutine { continuation ->
            val delivered = AtomicBoolean(false)
            val stream = path.outputStream()
            try {
                VcfExporter().exportContacts(app, stream, contacts, false) {
                    if (delivered.compareAndSet(false, true) && continuation.isActive) continuation.resume(it)
                }
            } catch (e: Exception) {
                runCatching { stream.close() }
                if (delivered.compareAndSet(false, true) && continuation.isActive) continuation.resumeWithException(e)
            }
        }

    internal companion object {
        const val WORK_NAME = "contacts-automatic-backup"
        private const val COLLECT_TIMEOUT_MS = 45_000L
        private const val EXPORT_TIMEOUT_MS = 180_000L
    }
}
