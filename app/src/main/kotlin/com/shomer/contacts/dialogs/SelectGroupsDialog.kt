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
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.helpers.preserveInvisibleSelection

class SelectGroupsDialog internal constructor(
    val activity: SimpleActivity,
    selectedGroups: ArrayList<Group>,
    loadGroups: ((ArrayList<Group>) -> Unit) -> Unit,
    val callback: (newGroups: ArrayList<Group>) -> Unit
) {
    constructor(activity: SimpleActivity, selectedGroups: ArrayList<Group>, callback: (ArrayList<Group>) -> Unit) :
        this(activity, selectedGroups, { loaded -> ContactsHelper(activity).getStoredGroups { loaded(it) } }, callback)

    private val originalSelection = selectedGroups.map { it.copy() }
    private val initialGroupIds = originalSelection.mapTo(HashSet()) { it.id }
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
                    groups = snapshot.filterTo(ArrayList()) { it.id != null }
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
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this) { alertDialog ->
                    installOwnedDpadDialog(alertDialog, activity)
                    dialog = alertDialog
                    alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { dialogConfirmed() }
                    binding.root.post {
                        if (alertDialog.isShowing && binding.root.isAttachedToWindow) {
                            binding.dialogGroupsHolder.getChildAt(0)?.requestFocusFromTouch()
                        }
                    }
                }
            }
    }

    private fun addGroupCheckbox(group: Group, checked: Boolean = group.id in initialGroupIds) {
        ItemCheckboxBinding.inflate(activity.layoutInflater, null, false).apply {
            checkboxes.add(itemCheckbox)
            itemCheckboxHolder.isFocusable = true
            itemCheckboxHolder.applyDpadFocusHighlight()
            itemCheckboxHolder.setOnClickListener {
                itemCheckbox.toggle()
            }

            itemCheckbox.apply {
                isChecked = checked
                isFocusable = false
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
            isFocusable = true
            applyDpadFocusHighlight()
            binding.dialogGroupsHolder.addView(this)
            setOnClickListener {
                CreateNewGroupDialog(activity, ::addCreatedGroup)
            }
        }
    }

    internal fun addCreatedGroup(group: Group) {
        if (dialog?.isShowing != true || activity.isFinishing || activity.isDestroyed || group.id == null ||
            groups.any { it.id == group.id }) return
        groups.add(group)
        binding.dialogGroupsHolder.removeViewAt(binding.dialogGroupsHolder.childCount - 1)
        addGroupCheckbox(group, checked = true)
        addCreateNewGroupButton()
    }

    private fun dialogConfirmed() {
        val showing = dialog?.takeIf { it.isShowing } ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        val visibleSelection = checkboxes.filter { it.isChecked }.mapNotNull { box ->
            val groupId = box.tag as? Long ?: return@mapNotNull null
            groups.firstOrNull { it.id == groupId }
        }
        val selected = preserveInvisibleSelection(originalSelection, groups, visibleSelection) { it.id }
        dialog = null
        showing.dismiss()
        callback(selected)
    }
}
