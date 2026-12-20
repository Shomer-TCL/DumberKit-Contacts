package com.shomer.contacts.dialogs

import android.app.Activity
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.RadioItem

internal fun showDetailTextNumberPicker(activity: Activity, numbers: List<PhoneNumber>,
    stillCurrent: () -> Boolean, onNumber: (String) -> Unit) {
    fun choose(number: String) {
        if (!activity.isFinishing && !activity.isDestroyed && stillCurrent()) onNumber(number)
    }

    val direct = numbers.singleOrNull() ?: numbers.filter { it.isPrimary }.singleOrNull()
    if (direct != null) {
        choose(direct.value)
    } else if (numbers.isNotEmpty()) {
        val items = numbers.mapIndexedTo(ArrayList()) { index, phone -> RadioItem(index, phone.value, phone.value) }
        DpadRadioGroupDialog(activity, items) { selected -> (selected as? String)?.let(::choose) }
    }
}
