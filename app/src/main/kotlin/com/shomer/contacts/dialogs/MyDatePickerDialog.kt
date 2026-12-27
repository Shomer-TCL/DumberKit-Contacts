package com.shomer.contacts.dialogs

import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.isDynamicTheme
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.helpers.isSPlus
import com.shomer.contacts.databinding.DialogDatePickerBinding
import java.time.LocalDate
import com.shomer.contacts.helpers.ContactDateInput
import com.shomer.contacts.helpers.YEARLESS_CONTACT_DATE_YEAR
import com.shomer.contacts.helpers.ContactDateDigits
import com.shomer.contacts.helpers.contactDateWithYear
import com.shomer.contacts.helpers.resolveContactDateInput
import java.util.Calendar
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import com.shomer.contacts.helpers.isDpadDarkTheme
import android.os.SystemClock
import android.view.KeyEvent
import com.shomer.contacts.dpad.installOwnedDpadDialog
import com.shomer.contacts.dpad.isFreshContactPress
import android.view.View
import android.view.ViewGroup
import android.widget.NumberPicker
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.extensions.getProperPrimaryColor
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.theme.shomerLook


class MyDatePickerDialog(val activity: BaseSimpleActivity, val defaultDate: String, val callback: (dateTag: String) -> Unit) {
    // the day / month / year columns take their text colors from this theme, light or dark like the app
    private val binding = DialogDatePickerBinding.inflate(
        LayoutInflater.from(
            ContextThemeWrapper(
                activity,
                if (activity.isDpadDarkTheme()) org.fossify.commons.R.style.MyDialogTheme_Dark else org.fossify.commons.R.style.MyDialogTheme
            )
        )
    )

    private val dateDigits = ContactDateDigits<NumberPicker>()

    init {
        activity.getAlertDialogBuilder()
            .setPositiveButton(org.fossify.commons.R.string.ok, null)
            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
            .apply {
                activity.setupDialogStuff(binding.root, this) { alertDialog ->
                    val today = LocalDate.now()
                    val initial = resolveContactDateInput(defaultDate, today)
                    var datedYear = if (initial.hideYear) today.year else initial.date.year
                    binding.hideYear.isChecked = initial.hideYear
                    binding.hideYear.setOnCheckedChangeListener { _, hideYear ->
                        val date = pickerDate()
                        if (hideYear) datedYear = date.year
                        val minYear = Calendar.getInstance().apply { timeInMillis = binding.datePicker.minDate }.get(Calendar.YEAR)
                        val maxYear = Calendar.getInstance().apply { timeInMillis = binding.datePicker.maxDate }.get(Calendar.YEAR)
                        showDate(contactDateWithYear(date, if (hideYear) YEARLESS_CONTACT_DATE_YEAR else datedYear, minYear, maxYear))
                        updateYearColumnEnabled(hideYear)
                        dateDigits.clear()
                    }

                    if (activity.isDynamicTheme() && isSPlus()) {
                        val dialogBackgroundColor = activity.getColor(org.fossify.commons.R.color.you_dialog_background_color)
                        binding.dialogHolder.setBackgroundColor(dialogBackgroundColor)
                        binding.datePicker.setBackgroundColor(dialogBackgroundColor)
                    }

                    showDate(initial.date)
                    updateYearColumnEnabled(initial.hideYear)
                    setupKeypadInput(alertDialog)
                    alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        if (!alertDialog.isShowing || activity.isFinishing || activity.isDestroyed) return@setOnClickListener
                        val tag = ContactDateInput(pickerDate(), binding.hideYear.isChecked).tag()
                        alertDialog.dismiss()
                        callback(tag)
                    }
                }
            }
    }

    /**
     * Keypad phones: each column gets the focus highlight, the first one is focused on open, and digits can be typed
     * into the focused column (e.g. 1985 in the year column, 15 for the day, 8 for August).
     */
    private fun setupKeypadInput(alertDialog: AlertDialog) {
        activeColumns().forEach { it.applyDpadFocusHighlight() }
        binding.hideYear.applyDpadFocusHighlight()
        if (!activity.isDynamicTheme()) {
            val backgroundColor = activity.shomerLook().card
            binding.dialogHolder.setBackgroundColor(backgroundColor)
            binding.datePicker.setBackgroundColor(backgroundColor)
            binding.hideYear.setColors(activity.getProperTextColor(), activity.getProperPrimaryColor(), backgroundColor)
        }

        binding.datePicker.post {
            if (alertDialog.isShowing && binding.datePicker.isAttachedToWindow) {
                activeColumns().firstOrNull()?.requestFocusFromTouch()
            }
        }

        installOwnedDpadDialog(alertDialog, activity) owned@{ keyCode, event ->
            // left/right walk one row: day → month → year → hide year → Cancel → OK (up/down change the values)
            if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                val columns = activeColumns()
                val chain = columns + listOfNotNull(
                    binding.hideYear,
                    alertDialog.getButton(AlertDialog.BUTTON_NEGATIVE),
                    alertDialog.getButton(AlertDialog.BUTTON_POSITIVE)
                ).filter { it.isShown }
                val focus = alertDialog.currentFocus
                val focused = focusedColumn(focus) ?: focus
                val index = if (focused == null) -1 else chain.indexOf(focused)
                if (index != -1) {
                    dateDigits.clear()
                    val next = if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) index + 1 else index - 1
                    chain.getOrNull(next)?.requestFocus()
                    return@owned true
                }
            }

            if (event.action == KeyEvent.ACTION_DOWN &&
                (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
                // The spinner applies this adjustment itself; end any partially typed value first.
                dateDigits.clear()
            }

            val digit = keyCode - KeyEvent.KEYCODE_0
            val column = focusedColumn(alertDialog.currentFocus)?.takeIf { it.isEnabled }
            if (digit !in 0..9 || column == null || fieldOf(column) == null) return@owned false
            if (!isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) return@owned true

            applyTypedValue(column, dateDigits.append(column, digit, SystemClock.uptimeMillis()))
            true
        }
    }

    private fun applyTypedValue(column: NumberPicker, typedDigits: String) {
        val picker = binding.datePicker
        var year = picker.year
        var month = picker.month
        var day = picker.dayOfMonth
        val typed = typedDigits.toIntOrNull() ?: return

        when (fieldOf(column)) {
            DateField.YEAR -> {
                if (typedDigits.length < 4) {
                    return
                }
                year = typed.coerceIn(column.minValue, column.maxValue)
                dateDigits.clear()
            }

            DateField.MONTH -> {
                if (typed in 1..12) {
                    month = typed - 1
                }
                if (typedDigits.length >= 2 || typed > 1) {
                    dateDigits.clear()
                }
            }

            DateField.DAY -> {
                if (typed in 1..31) {
                    day = typed
                }
                if (typedDigits.length >= 2 || typed > 3) {
                    dateDigits.clear()
                }
            }
            null -> return
        }

        val maxDay = Calendar.getInstance().apply { set(year, month, 1) }.getActualMaximum(Calendar.DAY_OF_MONTH)
        picker.updateDate(year, month, day.coerceAtMost(maxDay))
    }

    private fun activeColumns(): List<NumberPicker> = binding.datePicker.findNumberPickers().filter { it.isEnabled }

    private fun focusedColumn(focus: View?): NumberPicker? {
        var view = focus
        while (view != null && view !== binding.datePicker) {
            if (view is NumberPicker) return view
            view = view.parent as? View
        }
        return null
    }

    private fun updateYearColumnEnabled(hideYear: Boolean) {
        binding.datePicker.findNumberPickers().firstOrNull { fieldOf(it) == DateField.YEAR }?.isEnabled = !hideYear
    }

    private fun pickerDate(): LocalDate = binding.datePicker.let { LocalDate.of(it.year, it.month + 1, it.dayOfMonth) }

    private fun showDate(date: LocalDate) = binding.datePicker.updateDate(date.year, date.monthValue - 1, date.dayOfMonth)


    private enum class DateField { YEAR, MONTH, DAY }

    private fun fieldOf(column: NumberPicker): DateField? = when (runCatching {
        column.resources.getResourceEntryName(column.id).substringAfterLast('_')
    }.getOrNull()) {
        "year" -> DateField.YEAR
        "month" -> DateField.MONTH
        "day" -> DateField.DAY
        else -> null // Let an unknown OEM/locale picker use its native key handling.
    }

    private fun View.findNumberPickers(): List<NumberPicker> {
        val result = ArrayList<NumberPicker>()
        fun collect(view: View) {
            if (view is NumberPicker) {
                result.add(view)
            } else if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    collect(view.getChildAt(i))
                }
            }
        }
        collect(this)
        return result.filter { it.isShown }.sortedBy { IntArray(2).also { pos -> it.getLocationOnScreen(pos) }[0] }
    }

}
