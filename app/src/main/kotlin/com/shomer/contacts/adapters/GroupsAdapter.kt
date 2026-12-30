package com.shomer.contacts.adapters

import android.content.ContentUris
import android.provider.ContactsContract
import android.util.TypedValue
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import com.qtalk.recyclerviewfastscroller.RecyclerViewFastScroller
import org.fossify.commons.adapters.MyRecyclerViewAdapter
import com.shomer.contacts.dpad.showOwnedDpadConfirmation
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getTextSize
import org.fossify.commons.extensions.groupsDB
import org.fossify.commons.extensions.highlightTextPart
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.SimpleContactsHelper
import org.fossify.commons.helpers.TAB_GROUPS
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.contacts.Group
import org.fossify.commons.views.MyRecyclerView
import com.shomer.contacts.R
import com.shomer.contacts.activities.MainActivity
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.databinding.ItemGroupBinding
import com.shomer.contacts.dialogs.RenameGroupDialog
import com.shomer.contacts.extensions.config
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.theme.shomerLook
import com.shomer.contacts.theme.applyShomerCard
import com.shomer.contacts.helpers.ContactChangeBatch
import com.shomer.contacts.helpers.GroupSelectionKeys
import com.shomer.contacts.helpers.dpadPopupMenu
import com.shomer.contacts.interfaces.RefreshContactsListener

class GroupsAdapter(
    activity: SimpleActivity, var groups: ArrayList<Group>, val refreshListener: RefreshContactsListener?, recyclerView: MyRecyclerView,
    itemClick: (Any) -> Unit
) : MyRecyclerViewAdapter(activity, recyclerView, itemClick), RecyclerViewFastScroller.OnPopupTextUpdate {

    private val groupRecycler = recyclerView
    private val selectionKeys = GroupSelectionKeys()
    private fun selectionKey(group: Group) = selectionKeys.key(group.id)

    private var textToHighlight = ""
    var showContactThumbnails = activity.config.showContactThumbnails
    var fontSize = activity.getTextSize()

    init {
        setupDragListener(true)
    }

    override fun getActionMenuId() = R.menu.cab_groups

    override fun prepareActionMode(menu: Menu) {
        menu.apply {
            findItem(R.id.cab_rename).isVisible = isOneItemSelected()
        }
    }

    override fun actionItemPressed(id: Int) {
        if((activity as? MainActivity)?.currentListUsable()==false) return
        if (selectedKeys.isEmpty()) {
            return
        }

        when (id) {
            R.id.cab_rename -> renameGroup()
            R.id.cab_select_all -> selectAll()
            R.id.cab_delete -> askConfirmDelete()
        }
    }

    override fun getSelectableItemCount() = groups.size

    override fun getIsItemSelectable(position: Int) = groups.getOrNull(position)?.id != null

    override fun getItemSelectionKey(position: Int) = groups.getOrNull(position)?.let(::selectionKey)

    override fun getItemKeyPosition(key: Int) = groups.indexOfFirst { selectionKey(it) == key }

    override fun onActionModeCreated() {}

    override fun onActionModeDestroyed() {}

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        return createViewHolder(ItemGroupBinding.inflate(layoutInflater, parent, false).root)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.itemView.setTag(R.id.dpad_contact_binding, Any())
        val group = groups[position]
        holder.bindView(group, true, true) { itemView, layoutPosition ->
            setupView(itemView, group)
        }

        // keypad phones: holding OK shows the group's actions (instead of the touch multi-select mode)
        holder.itemView.setOnLongClickListener {
            showGroupActions(it, group)
            true
        }
        bindViewHolder(holder)
        (activity as? MainActivity)?.noteVisibleListRow(groupRecycler)
    }

    override fun getItemCount() = groups.size

    private fun getItemWithKey(key: Int): Group? = groups.firstOrNull { selectionKey(it) == key }

    fun updateItems(newItems: ArrayList<Group>, highlightText: String = "") {
        if (newItems != groups) {
            finishActMode()
            selectionKeys.clear()
            groups = newItems
            textToHighlight = highlightText
            notifyDataSetChanged()
        } else if (textToHighlight != highlightText) {
            textToHighlight = highlightText
            notifyDataSetChanged()
        }
    }

    private fun showGroupActions(anchor: View, group: Group) {
        if((activity as? MainActivity)?.currentListUsable()==false) return
        if (group.id == null) return
        val openedBinding = anchor.getTag(R.id.dpad_contact_binding) ?: return
        activity.dpadPopupMenu(anchor).apply {
            menu.add(0, R.id.cab_rename, 0, org.fossify.commons.R.string.rename)
            menu.add(0, R.id.cab_delete, 1, org.fossify.commons.R.string.delete)
            setOnMenuItemClickListener { item ->
                if (activity.isFinishing || activity.isDestroyed || !anchor.isAttachedToWindow ||
                    groupRecycler.adapter !== this@GroupsAdapter || anchor.getTag(R.id.dpad_contact_binding) !== openedBinding ||
                    groups.none { it === group }) return@setOnMenuItemClickListener false
                when (item.itemId) {
                    R.id.cab_rename -> RenameGroupDialog(activity, group) {
                        refreshListener?.refreshContacts(TAB_GROUPS)
                    }

                    R.id.cab_delete -> askConfirmDelete(group)
                }
                true
            }
            show()
        }
    }

    private fun askConfirmDelete(group: Group) {
        val question = String.format(resources.getString(org.fossify.commons.R.string.deletion_confirmation), "\"${group.title}\"")
        confirmDeleteGroups(question, listOf(group))
    }

    private fun renameGroup() {
        val group = getItemWithKey(selectedKeys.first()) ?: return
        RenameGroupDialog(activity, group) {
            finishActMode()
            refreshListener?.refreshContacts(TAB_GROUPS)
        }
    }

    private fun askConfirmDelete() {
        val selected = getSelectedItems()
        val first = selected.firstOrNull() ?: return
        val count = selected.size
        val label = if (count == 1) {
            "\"${first.title}\""
        } else {
            resources.getQuantityString(R.plurals.delete_groups, count, count)
        }
        val question = String.format(resources.getString(org.fossify.commons.R.string.deletion_confirmation), label)
        confirmDeleteGroups(question, selected)
    }

    private fun confirmDeleteGroups(question: String, selected: List<Group>) {
        val batch = ContactChangeBatch(selected.map { it.copy() })
        showOwnedDpadConfirmation(activity, question) {
            if (!batch.begin()) return@showOwnedDpadConfirmation
            ensureBackgroundThread {
                val result = batch.apply { group ->
                    val id = group.id ?: return@apply false
                    if (group.isPrivateSecretGroup()) {
                        activity.groupsDB.deleteGroupId(id)
                        activity.groupsDB.getGroups().none { it.id == id }
                    } else {
                        val uri = ContentUris.withAppendedId(ContactsContract.Groups.CONTENT_URI, id)
                        activity.contentResolver.delete(uri, null, null) > 0
                    }
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (result.failed > 0) activity.toast(R.string.group_delete_incomplete)
                    finishActMode()
                    (activity as? MainActivity)?.focusGroupAfterRefresh = Long.MIN_VALUE
                    refreshListener?.refreshContacts(TAB_GROUPS)
                }
            }
        }
    }

    private fun getSelectedItems() = groups.filter { group -> selectionKey(group)?.let(selectedKeys::contains) == true }

    private fun setupView(view: View, group: Group) {
        ItemGroupBinding.bind(view).apply {
            groupFrame.isSelected = selectionKey(group)?.let(selectedKeys::contains) == true
            root.applyShomerCard()
            root.applyDpadFocusHighlight()
            val titleWithCnt = "${group.title} (${group.contactsCount})"
            val groupTitle = if (textToHighlight.isEmpty()) {
                titleWithCnt
            } else {
                titleWithCnt.highlightTextPart(textToHighlight, activity.shomerLook().match)
            }

            groupName.apply {
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize * 0.94f)
                text = groupTitle
            }

            groupTmb.beVisibleIf(showContactThumbnails)
            if (showContactThumbnails) {
                groupTmb.setImageDrawable(SimpleContactsHelper(activity).getColoredGroupIcon(group.title))
            }
        }
    }

    override fun onChange(position: Int) = groups.getOrNull(position)?.getBubbleText() ?: ""
}
