package com.shomer.contacts.dialogs

import android.Manifest
import android.content.Context
import android.content.DialogInterface
import android.content.pm.PackageManager
import android.os.Build
import android.os.CancellationSignal
import com.shomer.contacts.helpers.ImportPhase
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import com.shomer.contacts.R
import com.shomer.contacts.dpad.installOwnedDpadDialog
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.helpers.ImportStatus
import com.shomer.contacts.helpers.VCardImportJobs
import org.fossify.commons.dialogs.ConfirmationDialog
import java.io.InputStream

/** No source data is read until the user confirms. */
class ImportContactsDialog(
    private val activity: SimpleActivity,
    openInput: (CancellationSignal) -> InputStream?,
    private val callback: (refreshView: Boolean) -> Unit,
) {
    init {
        ConfirmationDialog(activity, activity.getString(R.string.vcard_import_confirm)) {
            val jobs = VCardImportJobs.get(activity)
            val id = jobs.start(openInput)
            if (id != null) {
                val observer = object : Observer<ImportStatus?> {
                    override fun onChanged(value: ImportStatus?) {
                        if (value?.id != id || value.active) return
                        jobs.updates.removeObserver(this)
                        callback(value.checkpoint.imported > 0 || value.checkpoint.uncertain > 0)
                    }
                }
                jobs.updates.observe(activity, observer)
            }
            showVCardImportStatus(activity, id)
            if (id != null) maybeAskForImportNotifications(activity)
        }
    }
}

internal fun showVCardImportStatus(
    activity: SimpleActivity,
    jobId: String? = null,
    importAnother: (() -> Unit)? = null,
) {
    val jobs = VCardImportJobs.get(activity)
    val dialog = AlertDialog.Builder(activity)
        .setTitle(R.string.vcard_import_title)
        .setMessage(R.string.vcard_import_reading)
        .setPositiveButton(android.R.string.ok, null)
        .setNegativeButton(R.string.contacts_import_cancel_preparation) { _, _ ->
            jobs.current()?.takeIf { it.phase == ImportPhase.PREPARING && (jobId == null || it.id == jobId) }
                ?.let { jobs.cancelPreparation(it.id) }
        }
        .apply {
            if (importAnother != null) setNeutralButton(R.string.vcard_import_another) { _, _ -> importAnother() }
        }
        .create()
    val lifecycle = object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) {
            dialog.dismiss()
        }
    }
    val observer = Observer<ImportStatus?> { status ->
        val visible = status?.takeIf { jobId == null || it.id == jobId }
        dialog.setMessage(visible?.describe(activity) ?: activity.getString(R.string.vcard_import_reading))
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.isEnabled = visible?.active == false
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.visibility =
            if (visible?.phase == ImportPhase.PREPARING) android.view.View.VISIBLE else android.view.View.GONE
    }
    dialog.setOnDismissListener {
        jobs.updates.removeObserver(observer)
        activity.lifecycle.removeObserver(lifecycle)
    }
    dialog.show()
    installOwnedDpadDialog(dialog, activity)
    activity.lifecycle.addObserver(lifecycle)
    jobs.updates.observe(activity, observer)
}

private fun maybeAskForImportNotifications(activity: SimpleActivity) {
    if (Build.VERSION.SDK_INT < 33 ||
        activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    ) return
    val prefs = activity.getSharedPreferences("vcard_import_ui", Context.MODE_PRIVATE)
    if (!prefs.getBoolean("asked_for_progress_notifications", false)) {
        prefs.edit().putBoolean("asked_for_progress_notifications", true).apply()
        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 431)
    }
}
