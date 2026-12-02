package com.shomer.contacts.fragments

import android.content.Context
import android.util.AttributeSet
import org.fossify.commons.helpers.TAB_GROUPS
import com.shomer.contacts.activities.MainActivity
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.databinding.FragmentGroupsBinding
import com.shomer.contacts.databinding.FragmentLayoutBinding
import com.shomer.contacts.dialogs.CreateNewGroupDialog

class GroupsFragment(context: Context, attributeSet: AttributeSet) : MyViewPagerFragment<MyViewPagerFragment.FragmentLayout>(context, attributeSet) {

    private lateinit var binding: FragmentGroupsBinding

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentGroupsBinding.bind(this)
        innerBinding = FragmentLayout(FragmentLayoutBinding.bind(binding.root))
    }

    override fun fabClicked() {
        finishActMode()
        showNewGroupsDialog()
    }

    override fun placeholderClicked() {
        showNewGroupsDialog()
    }

    private fun showNewGroupsDialog() {
        CreateNewGroupDialog(activity as SimpleActivity) { newGroup ->
            (activity as? MainActivity)?.apply {
                focusGroupAfterRefresh = newGroup.title
                refreshContacts(TAB_GROUPS)
            }
        }
    }
}
