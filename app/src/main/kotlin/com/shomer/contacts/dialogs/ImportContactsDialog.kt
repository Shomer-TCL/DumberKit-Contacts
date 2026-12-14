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
import com.shomer.contacts.helpers.ContactSetSelection
import com.shomer.contacts.helpers.ImportStatus
import com.shomer.contacts.helpers.VCardImportJobs
import org.fossify.commons.extensions.toast
import java.io.InputStream

/** No vCard data is read until the user confirms. */
internal class ImportContactsDialog private constructor(
    activity: SimpleActivity,
    message: Int,
    callback: (refreshView: Boolean) -> Unit,
    start: (VCardImportJobs) -> String?,
) {
    constructor(activity: SimpleActivity, openInput: (CancellationSignal) -> InputStream?, callback: (Boolean) -> Unit) :
        this(activity, R.string.vcard_import_confirm, callback, { it.start(openInput) })

    constructor(activity: SimpleActivity, selection: ContactSetSelection, callback: (Boolean) -> Unit) :
        this(activity, R.string.contacts_set_confirm, callback, { it.startSet(selection) })

    init {
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.vcard_import_title)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val jobs = VCardImportJobs.get(activity)
                val id = start(jobs)
                if (id == null && jobs.current()?.active != true) {
                    activity.toast(R.string.contacts_import_no_local_target)
                    callback(false)
                } else {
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
            .create()
        dialog.show()
        installOwnedDpadDialog(dialog, activity)
        // First focus Cancel when no button has been focused yet.
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.requestFocus()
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
        .setNegativeButton(R.string.contacts_import_cancel_preparation, null)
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
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.let { button ->
            val preparing = visible?.phase == ImportPhase.PREPARING
            val retry = visible?.active == true && visible.queueUnavailable
            val shown = preparing || retry
            if (!shown && button.hasFocus()) dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.requestFocus()
            button.visibility = if (shown) android.view.View.VISIBLE else android.view.View.GONE
            button.setText(if (retry) R.string.vcard_import_retry_queue else R.string.contacts_import_cancel_preparation)
            button.setOnClickListener {
                val current = jobs.current()?.takeIf { it.id == visible?.id } ?: return@setOnClickListener
                if (retry && current.active) jobs.retryQueue(current.id)
                else if (preparing && current.phase == ImportPhase.PREPARING) jobs.cancelPreparation(current.id)
            }
        }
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
