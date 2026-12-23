package com.shomer.contacts.activities

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.KeyEvent
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.getColoredDrawableWithColor
import org.fossify.commons.extensions.getProperTextColor
import com.shomer.contacts.R
import com.shomer.contacts.dpad.OkHold
import com.shomer.contacts.helpers.ContactPrefill
import com.shomer.contacts.helpers.LOCATION_CONTACTS_TAB
import com.shomer.contacts.helpers.LOCATION_FAVORITES_TAB

open class SimpleActivity : BaseSimpleActivity() {
    private val okHold = OkHold()

    override fun onCreate(savedInstanceState: Bundle?) {
        // before the content: Android 8 and 9 have no pre-create callback
        com.shomer.contacts.helpers.TclMenuBar.beforeContent(this)
        super.onCreate(savedInstanceState)
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
            if (old !== new) okHold.disarm()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) okHold.disarm()
    }

    override fun onPause() {
        okHold.disarm()
        super.onPause()
    }

    // every screen: OK clicks on release, held OK runs the focused row's long-click (its actions) once
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (okHold.handle(event, currentFocus)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun getAppIconIDs() = arrayListOf(
        R.mipmap.ic_launcher_red,
        R.mipmap.ic_launcher_pink,
        R.mipmap.ic_launcher_purple,
        R.mipmap.ic_launcher_deep_purple,
        R.mipmap.ic_launcher_indigo,
        R.mipmap.ic_launcher_blue,
        R.mipmap.ic_launcher_light_blue,
        R.mipmap.ic_launcher_cyan,
        R.mipmap.ic_launcher_teal,
        R.mipmap.ic_launcher,
        R.mipmap.ic_launcher_light_green,
        R.mipmap.ic_launcher_lime,
        R.mipmap.ic_launcher_yellow,
        R.mipmap.ic_launcher_amber,
        R.mipmap.ic_launcher_orange,
        R.mipmap.ic_launcher_deep_orange,
        R.mipmap.ic_launcher_brown,
        R.mipmap.ic_launcher_blue_grey,
        R.mipmap.ic_launcher_grey_black
    )

    override fun getAppLauncherName() = getString(R.string.app_launcher_name)

    override fun getRepositoryName() = "Contacts"

    protected fun getPhoneNumberFromIntent(intent: Intent): String? = ContactPrefill.phone(intent)

    protected fun getEmailFromIntent(intent: Intent): String? = ContactPrefill.email(intent)

    protected fun getTabIcon(position: Int): Drawable {
        val drawableId = when (position) {
            LOCATION_CONTACTS_TAB -> org.fossify.commons.R.drawable.ic_person_vector
            LOCATION_FAVORITES_TAB -> org.fossify.commons.R.drawable.ic_star_vector
            else -> org.fossify.commons.R.drawable.ic_people_vector
        }

        return resources.getColoredDrawableWithColor(drawableId, getProperTextColor())
    }

    protected fun getTabLabel(position: Int): String {
        val stringId = when (position) {
            LOCATION_CONTACTS_TAB -> org.fossify.commons.R.string.contacts_tab
            LOCATION_FAVORITES_TAB -> org.fossify.commons.R.string.favorites_tab
            else -> org.fossify.commons.R.string.groups_tab
        }

        return resources.getString(stringId)
    }
}
