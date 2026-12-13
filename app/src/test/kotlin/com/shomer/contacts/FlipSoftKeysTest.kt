package com.shomer.contacts

import android.Manifest
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import com.shomer.contacts.activities.EditContactActivity
import com.shomer.contacts.activities.MainActivity
import com.shomer.contacts.activities.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * TCL Flip 2 (240x320, Android 11): every screen shows the soft-key bar, the right soft key goes back.
 * Writes a picture of each screen to the folder in system property shots.dir (if set).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w240dp-h320dp-mdpi")
class FlipSoftKeysTest {

    @Before fun permissions() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(
            Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS
        )
    }

    private fun shot(a: Activity, name: String) {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val dir = System.getProperty("shots.dir")
        if (dir != null) {
            val view = a.window.decorView
            view.measure(
                View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY)
            )
            view.layout(0, 0, 240, 320)
            val bmp = Bitmap.createBitmap(240, 320, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            File(dir).mkdirs()
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        // AFTER-ONLY
        val bar = a.findViewById<View>(R.id.dpad_softkey_bar)
        assertEquals("$name: soft-key bar", View.VISIBLE, bar?.visibility)
        assertEquals("$name: right label", "Back", a.findViewById<TextView>(R.id.dpad_softkey_right).text.toString())
        // END AFTER-ONLY
    }

    private fun <T : Activity> open(c: Class<T>): T = Robolectric.buildActivity(c).setup().get()

    @Test fun main() = shot(open(MainActivity::class.java), "contacts-list")
    @Test fun settings() = shot(open(SettingsActivity::class.java), "settings")
    @Test fun newContact() = shot(open(EditContactActivity::class.java), "new-contact")

    // AFTER-ONLY
    private fun key(a: Activity, action: Int, code: Int, down: Long, repeat: Int = 0) {
        val t = SystemClock.uptimeMillis()
        a.window.callback.dispatchKeyEvent(KeyEvent(down, t, action, code, repeat))
    }

    @Test fun menuLabelOnlyWhereLeftKeyOpensMenu() {
        assertEquals("Menu", open(MainActivity::class.java).findViewById<TextView>(R.id.dpad_softkey_left).text.toString())
        assertEquals("", open(SettingsActivity::class.java).findViewById<TextView>(R.id.dpad_softkey_left).text.toString())
    }

    @Test fun rightSoftKeyGoesBack() {
        val a = open(SettingsActivity::class.java)
        val pressedAt = SystemClock.uptimeMillis()
        key(a, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SOFT_RIGHT, pressedAt)
        assertTrue("an orphan release must not go Back", !a.isFinishing)
        key(a, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT, pressedAt)
        key(a, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_RIGHT, pressedAt, repeat = 1)
        assertTrue("not on key down", !a.isFinishing)
        key(a, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SOFT_RIGHT, pressedAt)
        assertTrue("finished on key up", a.isFinishing)
    }

    @Test fun barAddedOncePerScreen() {
        val controller = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        controller.pause().resume()
        controller.pause().resume()
        val content = controller.get().findViewById<android.view.ViewGroup>(android.R.id.content)
        var bars = 0
        fun count(v: View) {
            if (v.id == R.id.dpad_softkey_bar) bars++
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) count(v.getChildAt(i))
        }
        count(content)
        assertEquals(1, bars)
    }
    // END AFTER-ONLY
}
