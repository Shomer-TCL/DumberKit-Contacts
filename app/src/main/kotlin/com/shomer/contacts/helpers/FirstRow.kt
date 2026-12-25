package com.shomer.contacts.helpers

import android.view.View
import android.view.ViewGroup

/** The first row of this part of the contact form. Opening a saved contact empties the form, so a part it has nothing for gets a new row. */
internal fun ViewGroup.firstRow(newRow: (ViewGroup) -> View): View = getChildAt(0) ?: newRow(this).also { addView(it) }
