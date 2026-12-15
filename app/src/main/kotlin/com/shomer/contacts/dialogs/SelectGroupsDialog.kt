package com.shomer.contacts.dialogs

import com.shomer.contacts.dpad.installOwnedDpadDialog
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.models.contacts.Group
import org.fossify.commons.views.MyAppCompatCheckbox
import com.shomer.contacts.R
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.databinding.DialogSelectGroupsBinding
import com.shomer.contacts.databinding.ItemCheckboxBinding
import com.shomer.contacts.databinding.ItemTextviewBinding

class SelectGroupsDialog internal constructor(
    val activity: SimpleActivity,
    selectedGroups: ArrayList<Group>,
    loadGroups: ((ArrayList<Group>) -> Unit) -> Unit,
    val callback: (newGroups: ArrayList<Group>) -> Unit
) {
    constructor(activity: SimpleActivity, selectedGroups: ArrayList<Group>, callback: (ArrayList<Group>) -> Unit) :
        this(activity, selectedGroups, { loaded -> ContactsHelper(activity).getStoredGroups { loaded(it) } }, callback)

    private val initialGroupIds = selectedGroups.mapTo(HashSet()) { it.id }
    private val binding = DialogSelectGroupsBinding.inflate(activity.layoutInflater)
    private val checkboxes = ArrayList<MyAppCompatCheckbox>()
    private var groups = ArrayList<Group>()
    private var dialog: AlertDialog? = null
    private var initialized = false

    init {
        loadGroups {
            val snapshot = ArrayList(it)
            activity.runOnUiThread {
                if (!initialized && !activity.isFinishing && !activity.isDestroyed) {
                    initialized = true
                    groups = snapshot
                    initDialog()
                }
            }
        }
    }

    private fun initDialog() {
        groups.sortedBy { it.title }.forEach {
            addGroupCheckbox(it)
        }

        addCreateNewGroupButton()

        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok) { dialog, which -> dialogConfirmed() }
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this) { alertDialog ->
                    installOwnedDpadDialog(alertDialog, activity)
                    dialog = alertDialog
                }
            }
    }

    private fun addGroupCheckbox(group: Group, checked: Boolean = group.id in initialGroupIds) {
        ItemCheckboxBinding.inflate(activity.layoutInflater, null, false).apply {
            checkboxes.add(itemCheckbox)
            itemCheckboxHolder.setOnClickListener {
                itemCheckbox.toggle()
            }

            itemCheckbox.apply {
                isChecked = checked
                text = group.title
                tag = group.id
                setColors(activity.getProperTextColor(), activity.getProperPrimaryColor(), activity.getProperBackgroundColor())
            }
            binding.dialogGroupsHolder.addView(this.root)
        }
    }

    private fun addCreateNewGroupButton() {
        val newGroup = Group(0, activity.getString(R.string.create_new_group))
        ItemTextviewBinding.inflate(activity.layoutInflater, null, false).itemTextview.apply {
            text = newGroup.title
            tag = newGroup.id
            setTextColor(activity.getProperTextColor())
            binding.dialogGroupsHolder.addView(this)
            setOnClickListener {
                CreateNewGroupDialog(activity, ::addCreatedGroup)
            }
        }
    }

    internal fun addCreatedGroup(group: Group) {
        if (dialog?.isShowing != true || activity.isFinishing || activity.isDestroyed) return
        groups.add(group)
        binding.dialogGroupsHolder.removeViewAt(binding.dialogGroupsHolder.childCount - 1)
        addGroupCheckbox(group, checked = true)
        addCreateNewGroupButton()
    }

    private fun dialogConfirmed() {
        val selectedGroups = ArrayList<Group>()
        checkboxes.filter { it.isChecked }.forEach {
            val groupId = it.tag as Long
            groups.firstOrNull { it.id == groupId }?.apply {
                selectedGroups.add(this)
            }
        }

        callback(selectedGroups)
    }
}
