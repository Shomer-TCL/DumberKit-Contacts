package com.shomer.contacts.dialogs

import android.app.Activity
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.widget.GridLayout
import android.widget.ScrollView
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.views.MyTextView
import com.shomer.contacts.R
import com.shomer.contacts.dpad.isFreshContactPress
import com.shomer.contacts.dpad.LetterKeyCycle
import com.shomer.contacts.dpad.installOwnedDpadDialog
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.helpers.ContactJumpLetters

private const val COLUMNS = 7
private const val DPAD_OTHER_LETTER = ContactJumpLetters.OTHER

// keypad digits and their letters, like on the phone keys
private val KEY_LETTERS = mapOf(
    KeyEvent.KEYCODE_2 to "ABC", KeyEvent.KEYCODE_3 to "DEF", KeyEvent.KEYCODE_4 to "GHI", KeyEvent.KEYCODE_5 to "JKL",
    KeyEvent.KEYCODE_6 to "MNO", KeyEvent.KEYCODE_7 to "PQRS", KeyEvent.KEYCODE_8 to "TUV", KeyEvent.KEYCODE_9 to "WXYZ",
    KeyEvent.KEYCODE_0 to DPAD_OTHER_LETTER, KeyEvent.KEYCODE_1 to DPAD_OTHER_LETTER
)

/**
 * A–Z grid for jumping in the contact list. Letters no contact starts with are greyed out and skipped by the arrows;
 * the digit keys jump to their first letter (2 = A, B, C…), pressing the same key again moves to the next one.
 */
class DpadLetterDialog(
    val activity: Activity,
    availableLetters: Set<String>,
    currentLetter: String?,
    val callback: (letter: String) -> Unit
) {
    private var dialog: AlertDialog? = null
    private val cells = LinkedHashMap<String, MyTextView>()
    private val digitCycle = LetterKeyCycle()

    init {
        val letters = ContactJumpLetters.grid(availableLetters)
        val textColor = activity.getProperTextColor()
        val cellHeight = activity.resources.getDimensionPixelSize(R.dimen.dpad_letter_cell_height)
        val grid = GridLayout(activity).apply {
            columnCount = COLUMNS
            val padding = activity.resources.getDimensionPixelSize(org.fossify.commons.R.dimen.activity_margin)
            setPadding(padding, padding, padding, padding)
        }

        letters.forEach { letter ->
            val enabled = letter in availableLetters
            val cell = MyTextView(activity).apply {
                text = letter
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTextColor(textColor)
                isFocusable = enabled
                isClickable = enabled
                alpha = if (enabled) 1f else 0.3f
                if (enabled) {
                    applyDpadFocusHighlight()
                    setOnClickListener { select(letter) }
                }
            }

            val params = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0
                height = cellHeight
            }
            grid.addView(cell, params)
            cells[letter] = cell
        }

        // no buttons: Back closes the dialog
        val builder = activity.getAlertDialogBuilder()

        val scroll = ScrollView(activity).apply {
            isFocusable = false
            addView(grid, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        activity.setupDialogStuff(scroll, builder, R.string.dpad_jump_to_letter) { alertDialog ->
            dialog = alertDialog
            installOwnedDpadDialog(alertDialog, activity, onOtherKey = ::handleDigit)
            val start = cells[currentLetter]?.takeIf { it.isFocusable } ?: cells.values.firstOrNull { it.isFocusable }
            grid.post {
                if (alertDialog.isShowing && grid.isAttachedToWindow) start?.requestFocusFromTouch()
            }
        }
    }

    private fun handleDigit(keyCode: Int, event: KeyEvent): Boolean {
        val group = KEY_LETTERS[keyCode]
        val fresh = isFreshContactPress(event.action, event.repeatCount, event.isCanceled)
        if (group == null) {
            if (fresh) digitCycle.reset()
            return false
        }
        if (fresh) {
            val targets = cells.filter { (letter, cell) ->
                cell.isFocusable && (letter == group || letter in group.chunked(1))
            }
            val focused = targets.keys.firstOrNull { cells[it]?.isFocused == true }
            digitCycle.next(keyCode, targets.keys.toList(), focused)?.let { cells[it]?.requestFocus() }
        }
        return true
    }

    private fun select(letter: String) {
        val showing = dialog?.takeIf { it.isShowing } ?: return
        dialog = null
        showing.dismiss()
        if (!activity.isFinishing && !activity.isDestroyed) callback(letter)
    }
}
