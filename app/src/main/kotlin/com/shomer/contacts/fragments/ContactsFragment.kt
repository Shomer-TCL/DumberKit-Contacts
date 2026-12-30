package com.shomer.contacts.fragments

import android.content.Context
import android.content.Intent
import android.util.AttributeSet
import org.fossify.commons.extensions.areSystemAnimationsEnabled
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.models.contacts.Contact
import com.shomer.contacts.activities.EditContactActivity
import com.shomer.contacts.activities.InsertOrEditContactActivity
import com.shomer.contacts.activities.MainActivity
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.adapters.ContactsAdapter
import com.shomer.contacts.databinding.FragmentContactsBinding
import com.shomer.contacts.databinding.FragmentLettersLayoutBinding
import com.shomer.contacts.extensions.config
import com.shomer.contacts.extensions.viewContact
import com.shomer.contacts.helpers.LOCATION_CONTACTS_TAB
import com.shomer.contacts.helpers.LOCATION_INSERT_OR_EDIT
import com.shomer.contacts.interfaces.RefreshContactsListener

class ContactsFragment(context: Context, attributeSet: AttributeSet) : MyViewPagerFragment<MyViewPagerFragment.LetterLayout>(context, attributeSet) {

    private lateinit var binding: FragmentContactsBinding

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentContactsBinding.bind(this)
        innerBinding = LetterLayout(FragmentLettersLayoutBinding.bind(binding.root))
    }

    override fun fabClicked() {
        activity?.hideKeyboard()
        Intent(context, EditContactActivity::class.java).apply {
            context.startActivity(this)
        }
    }

    override fun placeholderClicked() {
        if (activity is MainActivity) {
            (activity as MainActivity).showFilterDialog()
        } else if (activity is InsertOrEditContactActivity) {
            (activity as InsertOrEditContactActivity).showFilterDialog()
        }
    }

    fun setupContactsAdapter(contacts: List<Contact>, publishRows: Boolean, prepared:Boolean=false) {
        if (publishRows) setupViewVisibility(contacts.isNotEmpty())
        val currAdapter = innerBinding.fragmentList.adapter

        if (currAdapter == null || forceListRedraw) {
            forceListRedraw = false
            val location = if(activity is InsertOrEditContactActivity) LOCATION_INSERT_OR_EDIT else LOCATION_CONTACTS_TAB

            ContactsAdapter(
                activity = activity as SimpleActivity,
                contactItems = if (publishRows) contacts.toMutableList() else mutableListOf(),
                refreshListener = activity as RefreshContactsListener,
                location = location,
                removeListener = null,
                recyclerView = innerBinding.fragmentList,
                enableDrag = false,
                itemClick = {
                    (activity as RefreshContactsListener).contactClicked(it as Contact)
                },
                profileIconClick = if(activity is InsertOrEditContactActivity) null else ({ item: Any ->
                    val contact=item as Contact
                    val owner=activity
                    if(owner is MainActivity) owner.withCurrentContacts(listOf(contact)) { rows -> owner.openVerifiedView(rows.single()) }
                    else owner?.viewContact(contact)
                })
            ).apply {
                innerBinding.fragmentList.adapter = this
            }

            // The keypad list is ready as soon as its rows bind; no entrance animation.
        } else {
            (currAdapter as ContactsAdapter).apply {
                startNameWithSurname = context.config.startNameWithSurname
                showPhoneNumbers = context.config.showPhoneNumbers
                showContactThumbnails = context.config.showContactThumbnails
                if (publishRows) if(prepared) replacePreparedRows(contacts) else updateItems(contacts)
            }
        }
    }
}
