package com.shomer.contacts.helpers

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.extensions.getAlertDialogBuilder
import com.shomer.contacts.R
import com.shomer.contacts.activities.EditContactActivity
import com.shomer.contacts.activities.SplashActivity
import com.shomer.contacts.dpad.installOwnedDialogButtons

/**
 * Only one Contacts at a time, whatever way in. Every opening from outside (the launcher, a notification, another app) is
 * a new visit, and the screens opened from it belong to it. A new visit closes every screen of the one before, in whatever
 * task it lies, so Back never comes upon an older copy. An app that still waited for a contact gets a plain "canceled".
 *
 * A contact somebody was still writing is never closed without asking: the new screen asks whether to go back to it.
 *
 * The visit's number is kept in the preferences: a screen Android brings back after it had closed this process sees that
 * its visit is over, and closes itself.
 */
object OneCopy : Application.ActivityLifecycleCallbacks {
    private const val PREFS = "one_copy"
    private const val VISIT = "visit"
    private const val STATE_VISIT = "com.shomer.contacts.VISIT"

    /** What a screen may have opened for a result, closed together with it: photo, file, folder and ringtone choosers. */
    private val RESULT_REQUESTS = listOf(1, 2, 3, 600)

    private class Page(val activity: Activity, var visit: Int, var stopped: Boolean = false) {
        val open get() = !activity.isFinishing && !activity.isDestroyed
        val unsaved get() = open && (activity as? EditContactActivity)?.hasUnsavedInput() == true
        /** The same screen, whether it was opened from here or by another app. */
        val kind = activity.javaClass.simpleName.removePrefix("External")
    }

    /** The screens open in this process, the oldest first. */
    private val live = mutableListOf<Page>()
    /** Visits of screens Android is only building again (another text size, say): they stay what they were. */
    private val rebuilding = mutableListOf<Int>()
    private var question: AlertDialog? = null
    private var asker: Activity? = null

    fun install(app: Application) = app.registerActivityLifecycleCallbacks(this)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun current(context: Context) = prefs(context).getInt(VISIT, 0)

    private fun next(context: Context): Int {
        val visit = current(context) + 1
        prefs(context).edit().putInt(VISIT, visit).apply()
        return visit
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        // only a door: the list it opens is the visit
        if (activity is SplashActivity) return

        if (savedInstanceState != null) {
            val visit = savedInstanceState.getInt(STATE_VISIT)
            if (rebuilding.remove(visit) || visit == current(activity)) {
                live += Page(activity, visit)
            } else {
                // an older copy, brought back after Android had closed this process: never shown
                activity.finish()
                activity.overridePendingTransition(0, 0)
            }
            return
        }

        // Opened from the screen in front of it, or over it: Back returns there, so it stays, as part of the same visit.
        val below = live.lastOrNull { it.open && !it.stopped && it.activity.taskId == activity.taskId }
        val page = Page(activity, below?.visit ?: 0)
        if (below == null) {
            begin(page)
            return
        }

        val older = live.filter { it.open && it.visit == page.visit && it.activity.taskId == activity.taskId }
            .dropWhile { it.kind != page.kind }
        if (older.any { it.unsaved }) page.visit = next(activity) else close(older)
        live += page
    }

    /** [entry] was opened from outside: a new visit, and the end of the one before, but not of an unsaved contact. */
    private fun begin(entry: Page) {
        val context = entry.activity
        entry.visit = next(context)
        val keep = live.filter { it.unsaved }.map { it.visit }.toSet()
        close(live.filter { it.visit !in keep })
        // older copies this process no longer knows, because Android had closed it meanwhile
        val keepTasks = live.map { it.activity.taskId }.toSet() + context.taskId
        if (Build.VERSION.SDK_INT >= 29) {
            context.getSystemService(ActivityManager::class.java)?.appTasks.orEmpty().forEach { task ->
                runCatching { if (task.taskInfo.taskId !in keepTasks) task.finishAndRemoveTask() }
            }
        }
        live += entry
    }

    private fun close(pages: List<Page>) = pages.toList().forEach { page ->
        live -= page
        RESULT_REQUESTS.forEach { runCatching { page.activity.finishActivity(it) } }
        runCatching { page.activity.finish() }
    }

    /** The unsaved contact of an earlier visit, seen from [activity]. */
    private fun waiting(activity: Activity): Page? {
        val mine = live.firstOrNull { it.activity === activity }?.visit ?: return null
        return live.lastOrNull { it.visit < mine && it.unsaved }
    }

    private fun ask(activity: Activity) {
        if (question != null || activity.isFinishing || activity.isDestroyed || waiting(activity) == null) return
        val dialog = activity.getAlertDialogBuilder()
            .setMessage(R.string.unsaved_contact_waiting)
            .setPositiveButton(R.string.unsaved_contact_go_back) { _, _ -> goBack(activity) }
            .setNegativeButton(R.string.contacts_discard_edits) { _, _ ->
                val mine = live.firstOrNull { it.activity === activity }?.visit
                if (mine != null) close(live.filter { it.visit < mine })
            }
            .setOnCancelListener { goBack(activity) }
            .setOnDismissListener { forgetQuestion() }
            .show()
        question = dialog
        asker = activity
        installOwnedDialogButtons(dialog, activity, AlertDialog.BUTTON_POSITIVE)
    }

    /** Back to the unsaved contact; what was opened over it goes, and an app waiting for its result gets "canceled". */
    private fun goBack(activity: Activity) {
        forgetQuestion()
        val draft = waiting(activity) ?: return
        val mine = live.firstOrNull { it.activity === activity }?.visit ?: return
        val visit = next(activity)
        live.filter { it.visit == draft.visit }.forEach { it.visit = visit }
        val leaving = live.filter { it.visit == mine }
        if (draft.activity.taskId != activity.taskId) {
            runCatching {
                activity.getSystemService(ActivityManager::class.java).moveTaskToFront(draft.activity.taskId, 0)
            }.onFailure { Log.w("OneCopy", "could not bring the unsaved contact to the front", it) }
        }
        close(leaving)
    }

    private fun forgetQuestion() {
        question = null
        asker = null
    }

    override fun onActivityStarted(activity: Activity) {
        live.firstOrNull { it.activity === activity }?.stopped = false
    }

    override fun onActivityResumed(activity: Activity) {
        if (waiting(activity) != null) activity.window.decorView.post { ask(activity) }
    }

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {
        live.firstOrNull { it.activity === activity }?.stopped = true
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
        live.firstOrNull { it.activity === activity }?.let { outState.putInt(STATE_VISIT, it.visit) }
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (activity.isChangingConfigurations) live.firstOrNull { it.activity === activity }?.let { rebuilding += it.visit }
        live.removeAll { it.activity === activity }
        if (asker === activity) {
            runCatching { question?.dismiss() }
            forgetQuestion()
        }
    }
}
