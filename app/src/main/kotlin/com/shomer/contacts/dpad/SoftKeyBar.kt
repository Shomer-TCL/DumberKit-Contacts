package com.shomer.contacts.dpad

import android.app.Activity
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.shomer.contacts.R
import com.shomer.contacts.theme.shomerLook
import com.shomer.contacts.activities.EditContactActivity
import com.shomer.contacts.activities.GroupContactsActivity
import com.shomer.contacts.activities.MainActivity
import com.shomer.contacts.activities.SplashActivity
import com.shomer.contacts.activities.ViewContactActivity

/*
 * TCL Flip 2: every screen gets a soft-key label bar at the bottom and the right soft key goes back.
 * The left soft key already opens the menu on the screens that have one (isMenuKey); there the bar says "Menu".
 */

private val MENU_SCREENS = setOf(
    MainActivity::class.java, GroupContactsActivity::class.java,
    EditContactActivity::class.java, ViewContactActivity::class.java
)

/** True for screens whose own key handling opens a menu on the left soft key. */
fun hasSoftKeyMenu(activity: Activity) = MENU_SCREENS.any { it.isInstance(activity) }

/** Adds the bar and the right-soft-key Back once per screen. Safe to call on every resume. */
fun installSoftKeys(activity: Activity) {
    if (activity is SplashActivity) {
        return
    }
    val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
    if (content.findViewById<View>(R.id.dpad_softkey_bar) != null) {
        return
    }

    // wrap whatever the screen put into its content in a column with the bar under it
    val children = (0 until content.childCount).map { content.getChildAt(it) }
    if (children.isEmpty()) {
        return
    }
    content.removeAllViews()
    val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val body = FrameLayout(activity)
    children.forEach { body.addView(it) }
    column.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    column.addView(
        softKeyBar(activity, if (hasSoftKeyMenu(activity)) activity.getString(R.string.dpad_key_menu) else "",
            activity.getString(R.string.dpad_key_back)),
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    )
    content.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

    val window = activity.window
    val original = window.callback
    if (original !is SoftKeyCallback) {
        window.callback = SoftKeyCallback(activity, original)
    }
}

private fun softKeyBar(activity: Activity, left: String, right: String): View {
    val dp = activity.resources.displayMetrics.density
    fun label(text: String, gravity: Int, id: Int) = TextView(activity).apply {
        this.id = id
        this.text = text
        this.gravity = gravity or Gravity.CENTER_VERTICAL
        setTextColor(activity.shomerLook().barText)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        paint.isFakeBoldText = true
        isSingleLine = true
    }
    return LinearLayout(activity).apply {
        id = R.id.dpad_softkey_bar
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(activity.shomerLook().bar)
        setPadding((8 * dp).toInt(), (2 * dp).toInt(), (8 * dp).toInt(), (2 * dp).toInt())
        minimumHeight = (32 * dp).toInt()
        isFocusable = false
        addView(label(left, Gravity.START, R.id.dpad_softkey_left), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        addView(label(right, Gravity.END, R.id.dpad_softkey_right), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    }
}

/** Right soft key = Back, acted on when the key comes up (like the Menu key) so the next screen never sees it. */
class SoftKeyCallback(private val activity: Activity, private val inner: Window.Callback) : Window.Callback by inner {
    private val backPress = ReleaseKeyPress()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (!hasFocus) backPress.cancel()
        inner.onWindowFocusChanged(hasFocus)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_SOFT_RIGHT) {
            if (backPress.handle(event)) {
                if (activity is ComponentActivity) {
                    activity.onBackPressedDispatcher.onBackPressed()
                } else {
                    @Suppress("DEPRECATION")
                    activity.onBackPressed()
                }
            }
            return true
        }
        return inner.dispatchKeyEvent(event)
    }
}
