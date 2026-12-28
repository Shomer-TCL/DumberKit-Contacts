package com.shomer.contacts.dialogs

import com.shomer.contacts.helpers.visibleContactSourcesWithLocal
import android.view.KeyEvent
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.reddit.indicatorfastscroll.FastScrollItemIndicator
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.contacts.Contact
import com.shomer.contacts.R
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.adapters.SelectContactsAdapter
import com.shomer.contacts.databinding.DialogSelectContactBinding
import com.shomer.contacts.dpad.installOwnedDpadDialog
import com.shomer.contacts.dpad.PickerSideNavigation
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.helpers.ContactSelection
import com.shomer.contacts.helpers.focusItem
import com.shomer.contacts.helpers.focusedAdapterPosition
import java.util.Locale

class SelectContactsDialog(
    val activity: SimpleActivity, initialContacts: ArrayList<Contact>, val allowSelectMultiple: Boolean, val showOnlyContactsWithNumber: Boolean,
    selectContacts: ArrayList<Contact>? = null, val verifiedListSnapshot:Boolean=false, val callback: (addedContacts: ArrayList<Contact>, removedContacts: ArrayList<Contact>) -> Unit
) {
    private var dialog: AlertDialog? = null
    private val binding = DialogSelectContactBinding.inflate(activity.layoutInflater)
    private var initiallySelectedContacts = ArrayList<Contact>()
    private var visibleContacts = ArrayList<Contact>()
    private var selectionSubmitted = false

    init {
        var allContacts = ArrayList(initialContacts)
        if (selectContacts == null) {
            if(!verifiedListSnapshot) {
                val contactSources = activity.visibleContactSourcesWithLocal()
                allContacts = allContacts.filter { contactSources.contains(it.source) } as ArrayList<Contact>
            }

            if (showOnlyContactsWithNumber) {
                allContacts = allContacts.filter { it.phoneNumbers.isNotEmpty() }.toMutableList() as ArrayList<Contact>
            }

            initiallySelectedContacts = allContacts.filter { it.starred == 1 } as ArrayList<Contact>
        } else {
            initiallySelectedContacts = ArrayList(selectContacts)
        }
        visibleContacts = allContacts

        // if selecting multiple contacts is disabled, react on first contact click and dismiss the dialog
        val contactClickCallback: ((Contact) -> Unit)? = if (allowSelectMultiple) {
            null
        } else { contact ->
            val showing = dialog?.takeIf { it.isShowing }
            if (showing != null && !selectionSubmitted && !activity.isFinishing && !activity.isDestroyed) {
                selectionSubmitted = true
                showing.dismiss()
                callback(arrayListOf(contact), arrayListOf())
            }
        }

        binding.apply {
            selectContactList.adapter = SelectContactsAdapter(
                activity, allContacts, initiallySelectedContacts, allowSelectMultiple,
                selectContactList, contactClickCallback
            )

            if (root.context.areSystemAnimationsEnabled) {
                selectContactList.scheduleLayoutAnimation()
            }

            selectContactList.beVisibleIf(allContacts.isNotEmpty())
            selectContactPlaceholder.beVisibleIf(allContacts.isEmpty())
        }

        setupFastscroller(allContacts)

        // keypad phones: Save / Cancel are the green check and red cross on the right instead of buttons at the bottom
        // of a long list (Back cancels too); picking a single contact needs no Save
        setupSideActions()
        val builder = activity.getAlertDialogBuilder()

        builder.apply {
            activity.setupDialogStuff(binding.root, this) { alertDialog ->
                dialog = alertDialog
                binding.root.post {
                    if (!alertDialog.isShowing || !binding.root.isAttachedToWindow) return@post
                    if (allContacts.isEmpty()) {
                        // An empty list has no first row. Put keypad users on the safe exit, not Save.
                        binding.selectContactCancel.requestFocusFromTouch()
                    } else {
                        binding.selectContactList.focusItem(0)
                    }
                }
                installOwnedDpadDialog(alertDialog, activity, onOtherKey = ::handleSideKeys)
            }
        }
    }

    private var lastListPosition = 0

    private fun setupSideActions() {
        binding.apply {
            selectContactSave.beVisibleIf(allowSelectMultiple && visibleContacts.isNotEmpty())
            selectContactSave.applyColorFilter(ContextCompat.getColor(activity, R.color.dpad_save_green))
            selectContactCancel.applyColorFilter(ContextCompat.getColor(activity, R.color.dpad_cancel_red))
            listOf(selectContactSave, selectContactCancel).forEach { it.applyDpadFocusHighlight() }

            selectContactSave.setOnClickListener {
                dialogConfirmed()
                dialog?.dismiss()
            }
            selectContactCancel.setOnClickListener { dialog?.dismiss() }
        }
    }

    /** Move toward the visible side actions, then back to the same list row. */
    private fun handleSideKeys(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false
        val list = binding.selectContactList
        val step = PickerSideNavigation.step(
            physicalLeft = keyCode == KeyEvent.KEYCODE_DPAD_LEFT,
            rtl = binding.root.layoutDirection == View.LAYOUT_DIRECTION_RTL,
            inList = list.hasFocus(),
            onAction = binding.selectContactSave.isFocused || binding.selectContactCancel.isFocused,
            hasRows = visibleContacts.isNotEmpty(),
        )
        if (step == PickerSideNavigation.Step.PASS) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (step) {
                PickerSideNavigation.Step.TO_ACTION -> {
                    lastListPosition = list.focusedAdapterPosition().coerceAtLeast(0)
                    val target = if (allowSelectMultiple && visibleContacts.isNotEmpty())
                        binding.selectContactSave else binding.selectContactCancel
                    target.requestFocus()
                }
                PickerSideNavigation.Step.TO_LIST -> list.focusItem(lastListPosition)
                else -> Unit
            }
        }
        return true
    }

    private fun dialogConfirmed() {
        if (selectionSubmitted || dialog?.isShowing != true || visibleContacts.isEmpty() || activity.isFinishing || activity.isDestroyed) return
        val adapter = binding.selectContactList.adapter as? SelectContactsAdapter ?: return
        selectionSubmitted = true
        val (added, removed) = ContactSelection.diffVisible(initiallySelectedContacts, adapter.getSelectedItems(), visibleContacts) {
            it.id to it.isPrivate()
        }
        ensureBackgroundThread { callback(added, removed) }
    }

    private fun setupFastscroller(allContacts: ArrayList<Contact>) {
        // the letter bar only works by touch
        binding.letterFastscroller.beGone()
        binding.letterFastscrollerThumb.beGone()
        val adjustedPrimaryColor = activity.getProperPrimaryColor()
        binding.apply {
            letterFastscroller.textColor = root.context.getProperTextColor().getColorStateList()
            letterFastscroller.pressedTextColor = adjustedPrimaryColor
            letterFastscrollerThumb.fontSize = root.context.getTextSize()
            letterFastscrollerThumb.textColor = adjustedPrimaryColor.getContrastColor()
            letterFastscrollerThumb.thumbColor = adjustedPrimaryColor.getColorStateList()
            letterFastscrollerThumb.setupWithFastScroller(letterFastscroller)
        }

        binding.letterFastscroller.setupWithRecyclerView(binding.selectContactList, { position ->
            try {
                val name = allContacts[position].getNameToDisplay()
                val character = if (name.isNotEmpty()) name.substring(0, 1) else ""
                FastScrollItemIndicator.Text(character.normalizeString().uppercase(Locale.getDefault()))
            } catch (e: Exception) {
                FastScrollItemIndicator.Text("")
            }
        })
    }
}
