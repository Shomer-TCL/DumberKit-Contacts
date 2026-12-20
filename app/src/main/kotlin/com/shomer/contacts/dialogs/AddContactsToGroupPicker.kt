package com.shomer.contacts.dialogs

import android.app.Activity
import com.shomer.contacts.R
import org.fossify.commons.models.RadioItem
import org.fossify.commons.models.contacts.Group

/** Give the radio dialog local row indices, never truncated provider IDs or ID sentinels. */
internal fun showAddContactsToGroupPicker(
    activity: Activity,
    groups: List<Group>,
    onExisting: (Long) -> Unit,
    onCreate: () -> Unit,
) {
    val choices = groups.mapNotNull { group -> group.id?.let { it to group.title } }
    val items = choices.mapIndexedTo(ArrayList()) { index, (_, title) -> RadioItem(index, title) }
    items.add(RadioItem(choices.size, activity.getString(R.string.create_new_group)))
    DpadRadioGroupDialog(activity, items) { value ->
        val index = value as? Int ?: return@DpadRadioGroupDialog
        if (index == choices.size) onCreate() else choices.getOrNull(index)?.let { onExisting(it.first) }
    }
}
