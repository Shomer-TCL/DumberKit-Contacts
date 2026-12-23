package com.shomer.contacts.dialogs

import com.shomer.contacts.helpers.getContactSourcesWithLocal
import androidx.appcompat.app.AlertDialog
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.adapters.FilterContactSourcesAdapter
import com.shomer.contacts.databinding.DialogFilterContactSourcesBinding
import com.shomer.contacts.dpad.installOwnedDpadDialog
import com.shomer.contacts.extensions.config
import com.shomer.contacts.helpers.ContactSourceFilterState
import com.shomer.contacts.helpers.ExportAccounts
import com.shomer.contacts.helpers.focusItem
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.models.contacts.ContactSource

class FilterContactSourcesDialog(val activity: SimpleActivity, private val callback: () -> Unit) {
    private val binding = DialogFilterContactSourcesBinding.inflate(activity.layoutInflater)
    private var adapter: FilterContactSourcesAdapter? = null
    private var dialog: AlertDialog? = null
    private var ignoredState: ContactSourceFilterState? = null
    private var counts: Map<String, Int>? = null
    private var sources = emptyList<ContactSource>()
    private var dismissed = false

    init {
        activity.getContactSourcesWithLocal { available ->
            val snapshot = available.map { it.copy() }
            activity.runOnUiThread {
                if (!dismissed && !activity.isFinishing && !activity.isDestroyed && adapter == null) {
                    showSources(snapshot)
                }
            }
        }

        ContactsHelper(activity).getContacts(getAll = true) { contacts ->
            val completedCounts = contacts.groupingBy { if (it.isPrivate()) SMT_PRIVATE else it.source }.eachCount()
            activity.runOnUiThread {
                if (!dismissed && !activity.isFinishing && !activity.isDestroyed) {
                    counts = completedCounts
                    updateCounts()
                }
            }
        }
    }

    private fun key(source: ContactSource): String =
        if (source.type == SMT_PRIVATE) SMT_PRIVATE else source.getFullIdentifier()

    private fun showSources(snapshot: List<ContactSource>) {
        sources = snapshot
        val state = ContactSourceFilterState(sources.mapTo(HashSet(), ::key), activity.config.ignoredContactSources)
        ignoredState = state
        val selected = sources.filter { key(it) in state.initiallyVisible }.map(ExportAccounts::key)
        val created = FilterContactSourcesAdapter(activity, sources, selected, exactOnly = true)
        adapter = created
        binding.filterContactSourcesList.adapter = created
        updateCounts()

        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok) { _, _ -> confirmContactSources() }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this) { alert ->
                    dialog = alert
                    alert.setOnDismissListener { dismissed = true }
                    installOwnedDpadDialog(alert, activity)
                    val list = binding.filterContactSourcesList
                    list.post {
                        if (alert.isShowing && list.adapter === created && created.itemCount > 0) list.focusItem(0)
                    }
                }
            }
    }

    private fun updateCounts() {
        val loaded = counts ?: return
        val names = sources.groupingBy { if (it.type == SMT_PRIVATE) SMT_PRIVATE else it.name }.eachCount()
        // Fossify exposes the provider's name, not type, on Contact. An
        // account-name collision is not evidence for either row's exact count.
        val byKey = sources.mapNotNull { source ->
            val countKey = if (source.type == SMT_PRIVATE) SMT_PRIVATE else source.name
            if (names[countKey] == 1) ExportAccounts.key(source) to (loaded[countKey] ?: 0)
            else null
        }.toMap()
        adapter?.showCounts(byKey)
    }

    private fun confirmContactSources() {
        val state = ignoredState ?: return
        val choices = adapter?.getSelectedContactSources()?.mapTo(HashSet(), ::key) ?: return
        val old = activity.config.ignoredContactSources
        val new = state.save(old, choices)
        if (new != old) {
            activity.config.ignoredContactSources = new
            callback()
        }
        dialog?.dismiss()
    }
}
