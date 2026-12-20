package com.shomer.contacts.dialogs

import android.app.Activity
import org.fossify.commons.models.RadioItem

/** Keep the existing composer addresses and reject selections after their displayed owner changes. */
internal fun showDetailEmailPicker(activity: Activity, addresses: List<String>,
    stillCurrent: () -> Boolean, onAddress: (String) -> Unit) {
    fun choose(address: String) {
        if (!activity.isFinishing && !activity.isDestroyed && stillCurrent()) onAddress(address)
    }
    val direct = addresses.singleOrNull()
    if (direct != null) {
        choose(direct)
    } else if (addresses.isNotEmpty()) {
        val choices = addresses.mapIndexedTo(ArrayList()) { index, address -> RadioItem(index, address, address) }
        DpadRadioGroupDialog(activity, choices) { selected -> (selected as? String)?.let(::choose) }
    }
}
