package com.shomer.contacts

import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import com.shomer.contacts.activities.SettingsActivity
import com.shomer.contacts.views.DpadColorPickerScrollView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.fossify.commons.R as CommonsR

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w240dp-h320dp-mdpi")
class ColorPickerBackKeyTest {
    @Test fun shadeIgnoresOrphanAndCancelledBackButHandlesCompleteBack() {
        val activity = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val picker = activity.layoutInflater.inflate(R.layout.dialog_color_picker, null) as DpadColorPickerScrollView
        activity.setContentView(picker)
        val hue = picker.findViewById<View>(CommonsR.id.color_picker_hue)
        val square = picker.findViewById<View>(CommonsR.id.color_picker_square)
        assertTrue(hue.requestFocusFromTouch())
        val time = SystemClock.uptimeMillis()
        fun dispatch(action: Int, key: Int, press: Long = time, flags: Int = 0) {
            picker.dispatchKeyEvent(KeyEvent(press, time + 3, action, key, 0, 0, 0, 0, flags))
        }
        dispatch(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
        dispatch(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(square.hasFocus())
        dispatch(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)
        assertTrue("orphan Back must leave shade active", square.hasFocus())
        dispatch(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, time + 1)
        dispatch(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, time + 1, KeyEvent.FLAG_CANCELED)
        assertTrue("cancelled Back must leave shade active", square.hasFocus())
        dispatch(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, time + 2)
        dispatch(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, time + 2)
        assertTrue("completed Back must return to hue", hue.hasFocus())
    }
}
