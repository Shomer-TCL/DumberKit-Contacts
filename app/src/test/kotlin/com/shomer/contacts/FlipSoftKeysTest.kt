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
import com.shomer.contacts.dialogs.SelectContactsDialog
import com.shomer.contacts.adapters.ViewPagerAdapter
import com.shomer.contacts.extensions.config
import com.shomer.contacts.helpers.tabsList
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
import org.robolectric.shadows.ShadowDialog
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

    @Test fun blankGroupCreationReturnsFocusToTheNameWithoutSubmitting() {
        val activity = open(EditContactActivity::class.java)
        var callbacks = 0
        com.shomer.contacts.dialogs.CreateNewGroupDialog(activity) { callbacks++ }
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        checkNotNull(dialog.findViewById<android.widget.EditText>(R.id.group_name)).setText("")
        assertGroupNameCanBeCorrected(dialog, R.id.group_name)
        assertEquals(0, callbacks)
        dialog.dismiss()
    }

    @Test fun rejectedGroupRenameReturnsFocusBeforeSubmitting() {
        val activity = open(EditContactActivity::class.java)
        var callbacks = 0
        com.shomer.contacts.dialogs.RenameGroupDialog(
            activity, org.fossify.commons.models.contacts.Group(1L, "Synthetic group")
        ) { callbacks++ }
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val input = checkNotNull(dialog.findViewById<android.widget.EditText>(R.id.rename_group_title))
        for (invalid in listOf("  ", "not/a/name")) {
            input.setText(invalid)
            assertGroupNameCanBeCorrected(dialog, R.id.rename_group_title)
        }
        assertEquals(0, callbacks)
        dialog.dismiss()
    }

    private fun assertGroupNameCanBeCorrected(dialog: androidx.appcompat.app.AlertDialog, editorId: Int) {
        val ok = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        ok.isFocusableInTouchMode = true
        assertTrue(ok.requestFocus())
        assertTrue(ok.performClick())
        assertTrue(dialog.isShowing)
        assertTrue(checkNotNull(dialog.findViewById<android.widget.EditText>(editorId)).hasFocus())
        assertTrue(ok.isEnabled)
    }

    // AFTER-ONLY
    private fun key(a: Activity, action: Int, code: Int, down: Long, repeat: Int = 0) {
        val t = SystemClock.uptimeMillis()
        a.window.callback.dispatchKeyEvent(KeyEvent(down, t, action, code, repeat))
    }

    @Test fun creatingGroupDoesNotChangeContactMembershipUntilPickerIsConfirmed() {
        val activity = open(EditContactActivity::class.java)
        val existing = org.fossify.commons.models.contacts.Group(1L, "Existing")
        val created = org.fossify.commons.models.contacts.Group(2L, "Created")
        val original = arrayListOf(existing)
        var confirmed: List<org.fossify.commons.models.contacts.Group>? = null

        fun openPicker() = com.shomer.contacts.dialogs.SelectGroupsDialog(
            activity, original, { onLoaded -> onLoaded(arrayListOf(existing)) }
        ) { confirmed = it }

        openPicker().addCreatedGroup(created)
        var dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(existing), original)
        assertEquals(null, confirmed)

        openPicker().addCreatedGroup(created)
        dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(existing), original)
        assertEquals(listOf(existing, created), confirmed)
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

    @Test fun inactiveHorizontalPressesDoNotSwitchContactTabs() {
        val activity = open(MainActivity::class.java)
        val pager = activity.findViewById<androidx.viewpager.widget.ViewPager>(R.id.view_pager)
        // MainActivity installs this adapter from a global layout callback; setup() alone
        // does not run that callback in Robolectric. Install the same real adapter here.
        val adapter = ViewPagerAdapter(activity, tabsList, activity.config.showTabs)
        pager.adapter = adapter
        val decor = activity.window.decorView
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, 240, 320)
        val count = adapter.count
        assertTrue("precondition: more than one visible tab", count > 1)
        pager.isFocusableInTouchMode = true
        pager.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        assertTrue(pager.requestFocusFromTouch())
        assertTrue(pager.isFocused)
        // Robolectric 4.13 shadows Activity.getCurrentFocus independently of the real View hierarchy.
        shadowOf(activity).setCurrentFocus(pager)
        assertTrue("precondition: Activity must report pager focus", activity.currentFocus === pager)

        val from = pager.currentItem
        val time = SystemClock.uptimeMillis()
        fun right(repeats: Int, flags: Int): Boolean {
            val down = KeyEvent(time, time, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, repeats)
            val event = KeyEvent.changeFlags(down, flags)
            assertEquals("precondition: event cancellation", (flags and KeyEvent.FLAG_CANCELED) != 0, event.isCanceled)
            return activity.dispatchKeyEvent(event)
        }
        assertTrue(right(0, KeyEvent.FLAG_CANCELED))
        assertEquals(from, pager.currentItem)
        assertTrue(right(1, 0))
        assertEquals(from, pager.currentItem)
        assertTrue(right(0, 0))
        assertEquals((from + 1) % count, pager.currentItem)
    }

    @Test fun defaultTabPickerOnlyOffersVisibleTabsAndShowsActualFallback() {
        val activity = open(SettingsActivity::class.java)
        val favorites = org.fossify.commons.helpers.TAB_FAVORITES
        val groups = org.fossify.commons.helpers.TAB_GROUPS
        activity.config.showTabs = favorites or groups
        activity.config.defaultTab = groups
        assertTrue(activity.findViewById<View>(R.id.settings_manage_shown_tabs_holder).performClick())
        val visible = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        visible.findViewById<android.widget.CompoundButton>(R.id.manage_visible_tabs_groups)!!.isChecked = false
        assertTrue(visible.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick())

        val favoritesLabel = activity.getString(org.fossify.commons.R.string.favorites_tab)
        assertEquals(favoritesLabel, activity.findViewById<TextView>(R.id.settings_default_tab).text.toString())
        assertEquals(groups, activity.config.defaultTab)
        assertTrue(activity.findViewById<View>(R.id.settings_default_tab_holder).performClick())
        val picker = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val options = picker.findViewById<android.widget.RadioGroup>(org.fossify.commons.R.id.dialog_radio_group)!!
        assertEquals(2, options.childCount)
        assertEquals(favoritesLabel, (options.getChildAt(0) as android.widget.RadioButton).text.toString())
        assertTrue((options.getChildAt(0) as android.widget.RadioButton).isChecked)
    }

    @Test fun socialPickerSortsItsRowsWithoutReorderingCallerActions() {
        val activity = open(SettingsActivity::class.java)
        val later = org.fossify.commons.models.contacts.SocialAction(1, 2, "Later", "test/type", 1L, "invalid.example")
        val earlier = org.fossify.commons.models.contacts.SocialAction(2, 1, "Earlier", "test/type", 2L, "invalid.example")
        val actions = arrayListOf(later, earlier)
        var selected: org.fossify.commons.models.contacts.SocialAction? = null
        com.shomer.contacts.dialogs.ChooseSocialDialog(activity, actions) { selected = it }
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val rows = dialog.findViewById<android.view.ViewGroup>(R.id.dialog_choose_social)!!
        val first = rows.getChildAt(0)

        assertEquals(listOf(later, earlier), actions)
        assertEquals("Earlier", first.findViewById<TextView>(R.id.item_social_label).text.toString())
        assertTrue(first.performClick())
        assertEquals(earlier, selected)
        assertTrue(!dialog.isShowing)
    }

    @Test fun invalidCustomLabelKeepsDialogOpenAndReturnsFocusToEditor() {
        val activity = open(SettingsActivity::class.java)
        val submitted = arrayListOf<String>()
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        com.shomer.contacts.dialogs.CustomLabelDialog(activity) {
            assertTrue(!dialog.isShowing)
            submitted.add(it)
        }
        dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val input = dialog.findViewById<android.widget.EditText>(R.id.custom_label_edittext)!!
        val confirm = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)

        input.setText("   ")
        confirm.isFocusableInTouchMode = true
        assertTrue("precondition: focus moved to OK", confirm.requestFocus())
        assertTrue(confirm.performClick())
        assertTrue(dialog.isShowing)
        assertTrue(submitted.isEmpty())
        assertTrue("invalid label should return focus to its editor", input.isFocused)

        input.setText("Office")
        assertTrue(confirm.performClick())
        confirm.performClick()
        assertEquals(listOf("Office"), submitted)
        assertTrue(!dialog.isShowing)
    }

    @Test fun emptyVisibleTabDraftStaysOpenUntilCorrected() {
        val activity = open(SettingsActivity::class.java)
        val original = org.fossify.commons.helpers.TAB_CONTACTS
        val corrected = org.fossify.commons.helpers.TAB_FAVORITES
        activity.config.showTabs = original
        com.shomer.contacts.dialogs.ManageVisibleTabsDialog(activity)
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val contacts = dialog.findViewById<android.widget.CompoundButton>(R.id.manage_visible_tabs_contacts)!!
        val favorites = dialog.findViewById<android.widget.CompoundButton>(R.id.manage_visible_tabs_favorites)!!
        val confirm = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)

        contacts.isChecked = false
        assertTrue(confirm.performClick())
        assertTrue(dialog.isShowing)
        assertEquals(original, activity.config.showTabs)

        favorites.isChecked = true
        assertTrue(confirm.performClick())
        assertTrue(!dialog.isShowing)
        assertEquals(corrected, activity.config.showTabs)
    }

    @Test fun emptyContactSelectionStartsOnCancelWithoutSubmitting() {
        val activity = open(SettingsActivity::class.java)
        var submitted = false
        SelectContactsDialog(activity, arrayListOf(), true, false, selectContacts = arrayListOf()) { _, _ ->
            submitted = true
        }
        val dialog = requireNotNull(ShadowDialog.getLatestDialog())
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val cancel = dialog.findViewById<View>(R.id.select_contact_cancel)
        assertEquals(View.GONE, dialog.findViewById<View>(R.id.select_contact_save).visibility)
        assertTrue("empty selection should focus the Cancel action", cancel.isFocused)
        assertTrue(cancel.performClick())
        assertTrue("Cancel closes without applying contact changes", !dialog.isShowing && !submitted)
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

    @Test fun lateGroupPickerCompletionCannotOpenADialogAfterEditorIsDestroyed() {
        val controller = Robolectric.buildActivity(EditContactActivity::class.java).setup()
        val activity = controller.get()
        var loaded: ((ArrayList<org.fossify.commons.models.contacts.Group>) -> Unit)? = null
        com.shomer.contacts.dialogs.SelectGroupsDialog(activity, arrayListOf(), { loaded = it }) {
            error("Closed picker must not confirm")
        }
        val previous = ShadowDialog.getLatestDialog()
        controller.pause().stop().destroy()
        checkNotNull(loaded).invoke(arrayListOf(org.fossify.commons.models.contacts.Group(1L, "Synthetic")))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        org.junit.Assert.assertSame(previous, ShadowDialog.getLatestDialog())
    }

    @Test fun successfulFilePickerWithNoUriShowsAnActionableErrorWithoutStartingImport() {
        val activity = open(SettingsActivity::class.java)
        activity.findViewById<View>(R.id.contacts_import_holder).performClick()
        val choices = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        choices.findViewById<android.widget.RadioButton>(0)!!.performClick()
        val picker = shadowOf(activity).nextStartedActivityForResult
        assertEquals(android.content.Intent.ACTION_GET_CONTENT, picker.intent.action)
        shadowOf(activity).receiveResult(picker.intent, Activity.RESULT_OK, android.content.Intent())
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(activity.getString(R.string.contacts_import_no_selected_file),
            org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        org.junit.Assert.assertNull(com.shomer.contacts.helpers.VCardImportJobs.get(activity).current())
    }

    @Test fun groupPickerPreservesFullIdAndSeparatesItFromTheCreateAction() {
        val activity = open(SettingsActivity::class.java)
        val groups = listOf(
            org.fossify.commons.models.contacts.Group(1L, "First group"),
            org.fossify.commons.models.contacts.Group(0x1_0000_0001L, "Large group ID"),
            org.fossify.commons.models.contacts.Group(0xFFFF_FFFFL, "Not the Create action"),
        )
        val picked = mutableListOf<Long>()
        var created = 0
        fun clickRow(position: Int) {
            com.shomer.contacts.dialogs.showAddContactsToGroupPicker(activity, groups, { picked.add(it) }) { created++ }
            val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            dialog.findViewById<android.widget.RadioButton>(position)!!.performClick()
        }

        clickRow(1)
        clickRow(2)
        clickRow(3)
        assertEquals(listOf(0x1_0000_0001L, 0xFFFF_FFFFL), picked)
        assertEquals(1, created)
    }

    @Test fun emptyPhotoPickerResultDoesNotLaunchCropOrChangeTheDraftPhoto() {
        val activity = open(EditContactActivity::class.java)
        val photo = activity.findViewById<android.widget.ImageView>(R.id.contact_photo)
        val before = photo.drawable
        activity.findViewById<View>(R.id.contact_change_photo).performClick()
        val chooser = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        chooser.findViewById<android.widget.RadioButton>(1)!!.performClick()
        val picker = shadowOf(activity).nextStartedActivityForResult
        assertEquals(android.content.Intent.ACTION_GET_CONTENT, picker.intent.action)
        shadowOf(activity).receiveResult(picker.intent, Activity.RESULT_OK, android.content.Intent())
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(activity.getString(R.string.contacts_photo_retry),
            org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        org.junit.Assert.assertNull(shadowOf(activity).nextStartedActivityForResult)
        org.junit.Assert.assertSame(before, photo.drawable)
    }

    @Test fun mergedDetailTextPickerOffersBothExactNumbersAndIgnoresAStaleChoice() {
        val activity = open(SettingsActivity::class.java)
        val own = org.fossify.commons.models.PhoneNumber("+11 123456789", 1, "", "+11123456789", false)
        val merged = org.fossify.commons.models.PhoneNumber("+22 123456789", 1, "", "+22123456789", false)
        val displayed = com.shomer.contacts.helpers.detailPhoneNumbers(listOf(own), listOf(merged))
        val choices = mutableListOf<String>()
        var stillCurrent = true

        fun openAndClickMergedRow() {
            com.shomer.contacts.dialogs.showDetailTextNumberPicker(activity, displayed, { stillCurrent }) { choices += it }
            val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
            val row = dialog.findViewById<android.widget.RadioButton>(1)!!
            assertEquals(merged.value, row.text.toString())
            row.performClick()
        }
        openAndClickMergedRow()
        stillCurrent = false
        openAndClickMergedRow()
        assertEquals(listOf(merged.value), choices)
    }

    @Test fun addNumberIntentNavigatesFromToolbarToCreateAndExistingRowsAndBack() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.GET_ACCOUNTS)
        val intent = android.content.Intent(android.content.Intent.ACTION_INSERT_OR_EDIT)
            .setType("vnd.android.cursor.item/contact")
            .putExtra(org.fossify.commons.helpers.KEY_PHONE, "2025550199")
        val controller = Robolectric.buildActivity(com.shomer.contacts.activities.InsertOrEditContactActivity::class.java, intent)
            .setup()
        val activity = controller.get()
        val pager = activity.findViewById<androidx.viewpager.widget.ViewPager>(R.id.view_pager)
        val contacts = org.fossify.commons.helpers.TAB_CONTACTS
        pager.adapter = ViewPagerAdapter(activity, arrayListOf(contacts), contacts)
        val decor = activity.window.decorView
        fun layout() {
            decor.measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY))
            decor.layout(0, 0, 240, 320)
        }
        layout()
        controller.windowFocusChanged(true)
        val menu = activity.findViewById<View>(R.id.insert_edit_menu)
        val create = activity.findViewById<View>(R.id.new_contact_holder)
        val fragment = activity.findViewById<com.shomer.contacts.fragments.ContactsFragment>(R.id.contacts_fragment)
        val list = fragment.getListView()
        fun focus(view: View) {
            assertTrue(view.requestFocusFromTouch())
            shadowOf(activity).setCurrentFocus(view)
        }
        fun press(code: Int) {
            val time = SystemClock.uptimeMillis()
            assertTrue(activity.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0)))
            val focusedAfterDown = decor.findFocus()
            assertTrue(activity.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 1)))
            assertEquals(focusedAfterDown, decor.findFocus())
            assertTrue(activity.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, code, 0)))
            assertEquals(focusedAfterDown, decor.findFocus())
            shadowOf(activity).setCurrentFocus(focusedAfterDown)
        }
        assertTrue(create.isFocusable)
        focus(menu)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(create.isFocused)
        // A slow or empty provider must leave Create usable; no invisible row is activated.
        fragment.setupContactsAdapter(emptyList(), true)
        layout()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(create.isFocused)
        val row = org.fossify.commons.models.contacts.Contact(42, firstName = "Synthetic", contactId = 42)
        fragment.setupContactsAdapter(listOf(row), true)
        layout()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val existing = list.findViewHolderForAdapterPosition(0)?.itemView
            ?: error("precondition: first synthetic contact is laid out")
        assertTrue(existing.hasFocus())
        // The focused contact is the existing-contact target, not the create action.
        val addAt = SystemClock.uptimeMillis()
        key(activity, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, addAt)
        key(activity, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, addAt)
        // The fixture deliberately injects a display-only row, not a provider contact or
        // repository-owned snapshot. The new exact-row gate must refuse it. The native
        // add_number_picker_navigation journey uses a real provider row and asserts the
        // positive existing-contact editor target and number prefill.
        org.junit.Assert.assertNull(shadowOf(activity).nextStartedActivityForResult)
        // Recheck reverse keypad navigation after the rejected synthetic selection.
        focus(existing)
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(create.isFocused)
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(menu.hasFocus())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(create.isFocused)
        // Actual Phone intent reaches the internal create editor and preserves the number.
        val pressedAt = SystemClock.uptimeMillis()
        key(activity, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, pressedAt)
        key(activity, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, pressedAt)
        val editor = shadowOf(activity).nextStartedActivityForResult.intent
        assertEquals(EditContactActivity::class.java.name, editor.component?.className)
        assertEquals(android.content.Intent.ACTION_INSERT, editor.action)
        assertEquals("2025550199", editor.getStringExtra(org.fossify.commons.helpers.KEY_PHONE))
        controller.pause().stop().destroy()
    }

    @Test fun createFromMailtoOpensOnlyTheInternalEditorWithTheAddressDraft() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.GET_ACCOUNTS)
        val intent = android.content.Intent("com.android.contacts.action.SHOW_OR_CREATE_CONTACT",
            android.net.Uri.parse("mailto:demo%2Btag@example.test?subject=sample"))
        val activity = Robolectric.buildActivity(com.shomer.contacts.activities.InsertOrEditContactActivity::class.java, intent)
            .setup().get()
        activity.findViewById<View>(R.id.new_contact_holder).performClick()
        val editor = shadowOf(activity).nextStartedActivityForResult.intent
        assertEquals(EditContactActivity::class.java.name, editor.component?.className)
        assertEquals(android.content.Intent.ACTION_INSERT, editor.action)
        assertEquals("demo+tag@example.test", editor.getStringExtra(com.shomer.contacts.helpers.KEY_EMAIL))
        org.junit.Assert.assertFalse(editor.hasExtra(org.fossify.commons.helpers.KEY_PHONE))
    }

    @Test fun contactListSettingsToggleFilterAndFormattingIndependently() {
        val activity = open(SettingsActivity::class.java)
        fun snapshot() = activity.config.let {
            com.shomer.contacts.helpers.ContactListDisplaySettings(it.showOnlyContactsWithNumbers, it.formatPhoneNumbers)
        }
        val original = snapshot()
        val format = activity.findViewById<View>(R.id.settings_format_phone_numbers_holder)
        val filter = activity.findViewById<View>(R.id.settings_show_only_contacts_with_numbers_holder)
        try {
            assertTrue(format.performClick())
            val formatted = snapshot()
            assertEquals(original.copy(formatNumbers = !original.formatNumbers), formatted)
            assertEquals(com.shomer.contacts.helpers.ContactListDisplaySettings.Change(false, true), formatted.changeFrom(original))

            assertTrue(filter.performClick())
            val filtered = snapshot()
            assertEquals(formatted.copy(onlyWithNumbers = !formatted.onlyWithNumbers), filtered)
            assertEquals(com.shomer.contacts.helpers.ContactListDisplaySettings.Change(true, false), filtered.changeFrom(formatted))
        } finally {
            activity.config.showOnlyContactsWithNumbers = original.onlyWithNumbers
            activity.config.formatPhoneNumbers = original.formatNumbers
        }
    }

    @Test fun noSocialActionsReportsWhyWithoutOpeningAnEmptyDialog() {
        val activity = open(SettingsActivity::class.java)
        val previous = ShadowDialog.getLatestDialog()
        com.shomer.contacts.dialogs.ChooseSocialDialog(activity, emptyList()) { error("No action was selected") }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        org.junit.Assert.assertSame(previous, ShadowDialog.getLatestDialog())
        assertEquals(activity.getString(R.string.contacts_no_social_actions),
            org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    @Test fun socialActionsFocusFirstRowAndCompleteOnlyOnce() {
        val activity = open(SettingsActivity::class.java)
        val first = org.fossify.commons.models.contacts.SocialAction(1, 1, "First", "synthetic/one", 1L, "app.synthetic")
        val second = org.fossify.commons.models.contacts.SocialAction(2, 2, "Second", "synthetic/two", 2L, "app.synthetic")
        val received = mutableListOf<Long>()
        com.shomer.contacts.dialogs.ChooseSocialDialog(activity, listOf(second, first)) { received += it.dataId }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val row = requireNotNull(dialog.findViewById<View>(R.id.item_social_holder))
        assertTrue(row.isFocused)
        val label = requireNotNull(row.findViewById<TextView>(R.id.item_social_label))
        assertEquals("First", label.text.toString())
        row.performClick()
        row.performClick()
        assertEquals(listOf(1L), received)
    }

    @Test fun ownedRadioChoiceDismissesBeforeDispatchAndCannotFireTwice() {
        val activity = open(SettingsActivity::class.java)
        lateinit var chooser: androidx.appcompat.app.AlertDialog
        val chosen = mutableListOf<Any>()
        com.shomer.contacts.dialogs.DpadRadioGroupDialog(activity,
            arrayListOf(org.fossify.commons.models.RadioItem(1, "Synthetic"))) { value ->
            assertTrue(!chooser.isShowing)
            chosen += value
        }
        chooser = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val row = requireNotNull(chooser.findViewById<android.widget.RadioButton>(0))
        row.performClick()
        row.performClick()
        assertEquals(listOf(1), chosen)
    }

    @Test fun dismissedRadioChoiceCannotSubmitFromItsDetachedRow() {
        val activity = open(SettingsActivity::class.java)
        var count = 0
        com.shomer.contacts.dialogs.DpadRadioGroupDialog(activity,
            arrayListOf(org.fossify.commons.models.RadioItem(1, "Synthetic"))) { count++ }
        val chooser = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val row = requireNotNull(chooser.findViewById<android.widget.RadioButton>(0))
        chooser.cancel()
        row.performClick()
        assertEquals(0, count)
    }

    @Test fun dateEditorKeepsYearlessLeapDayAndSubmitsOnlyOnceAfterDismissal() {
        val activity = open(SettingsActivity::class.java)
        val dates = mutableListOf<String>()
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        com.shomer.contacts.dialogs.MyDatePickerDialog(activity, "--02-29") {
            assertTrue(!dialog.isShowing)
            dates.add(it)
        }
        dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val ok = requireNotNull(dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE))
        ok.performClick()
        ok.performClick()
        assertEquals(listOf("--02-29"), dates)
    }

    @Test fun contactGroupPickerPreservesUnshownMembershipAndAcceptsVisibleDeselectionOnce() {
        val activity = open(EditContactActivity::class.java)
        val hidden = org.fossify.commons.models.contacts.Group(1L, "Unavailable")
        val visible = org.fossify.commons.models.contacts.Group(2L, "Visible")
        val received = mutableListOf<List<Long?>>()
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        com.shomer.contacts.dialogs.SelectGroupsDialog(activity, arrayListOf(hidden, visible),
            { loaded -> loaded(arrayListOf(visible)) }) { groups ->
            assertTrue(!dialog.isShowing)
            received.add(groups.map { it.id })
        }
        dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        val row = requireNotNull(dialog.findViewById<View>(R.id.item_checkbox_holder))
        row.performClick()
        val confirm = requireNotNull(dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE))
        confirm.performClick()
        confirm.performClick()
        assertEquals(listOf(listOf(1L)), received)
    }

    @Test fun multilingualLetterGridUsesAScrollContainerAtMaximumRows() {
        val activity = open(SettingsActivity::class.java)
        val initials = (('A'..'Z').map { it.toString() } + ('א'..'ת').map { it.toString() } + "#").toSet()
        val letters = initials.map(com.shomer.contacts.helpers.ContactJumpLetters::group).toSet()
        com.shomer.contacts.dialogs.DpadLetterDialog(activity, letters, "#") { error("Focus alone must not select") }
        val dialog = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        fun scrollableGrid(view: View): android.widget.GridLayout? {
            if (view is android.widget.ScrollView) {
                (view.getChildAt(0) as? android.widget.GridLayout)?.let { return it }
            }
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) {
                    view.getChildAt(index)?.let(::scrollableGrid)?.let { return it }
                }
            }
            return null
        }
        val grid = requireNotNull(scrollableGrid(requireNotNull(dialog.window).decorView))
        assertEquals(49, grid.childCount)
    }

    @Test fun conflictingTextDefaultsRequireExplicitChoiceAndStaleChoiceDoesNotCompose() {
        val activity = open(SettingsActivity::class.java)
        val first = org.fossify.commons.models.PhoneNumber("5550101", 2, "", "5550101", true)
        val second = org.fossify.commons.models.PhoneNumber("5550102", 2, "", "5550102", true)
        val chosen = mutableListOf<String>()
        var current = true
        fun openChoice(): androidx.appcompat.app.AlertDialog {
            com.shomer.contacts.dialogs.showDetailTextNumberPicker(activity, listOf(first, second), { current }) { chosen.add(it) }
            return ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        }
        val firstDialog = openChoice()
        assertTrue(chosen.isEmpty())
        requireNotNull(firstDialog.findViewById<View>(1)).performClick()
        assertEquals(listOf(second.value), chosen)
        val secondDialog = openChoice()
        current = false
        requireNotNull(secondDialog.findViewById<View>(0)).performClick()
        assertEquals(listOf(second.value), chosen)
    }

    @Test fun singleOrUniquePrimaryTextDestinationStillBypassesTheChooser() {
        val activity = open(SettingsActivity::class.java)
        val single = org.fossify.commons.models.PhoneNumber("5550103", 2, "", "5550103", false)
        val primary = org.fossify.commons.models.PhoneNumber("5550104", 2, "", "5550104", true)
        val chosen = mutableListOf<String>()
        val previous = ShadowDialog.getLatestDialog()
        com.shomer.contacts.dialogs.showDetailTextNumberPicker(activity, listOf(single), { true }) { chosen.add(it) }
        com.shomer.contacts.dialogs.showDetailTextNumberPicker(activity, listOf(single, primary), { true }) { chosen.add(it) }
        assertEquals(listOf(single.value, primary.value), chosen)
        org.junit.Assert.assertSame(previous, ShadowDialog.getLatestDialog())
    }

    @Test fun detailEmailAddressesRemainExactAndOnlyCurrentChooserCanCompose() {
        val activity = open(SettingsActivity::class.java)
        val first = "first+label@example.test"
        val second = "second@example.test"
        val chosen = mutableListOf<String>()
        var stillCurrent = true
        val previous = ShadowDialog.getLatestDialog()
        com.shomer.contacts.dialogs.showDetailEmailPicker(activity, listOf(first), { stillCurrent }) { chosen.add(it) }
        assertEquals(listOf(first), chosen)
        org.junit.Assert.assertSame(previous, ShadowDialog.getLatestDialog())

        fun openMultiple() {
            com.shomer.contacts.dialogs.showDetailEmailPicker(activity, listOf(first, second), { stillCurrent }) { chosen.add(it) }
        }
        openMultiple()
        val current = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        requireNotNull(current.findViewById<View>(1)).performClick()
        assertEquals(listOf(first, second), chosen)
        openMultiple()
        val stale = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
        stillCurrent = false
        requireNotNull(stale.findViewById<View>(0)).performClick()
        assertEquals(listOf(first, second), chosen)
    }

    @Test fun closingAnEmptyFilteredContactSearchRestoresItsFieldHint() {
        val activity = open(MainActivity::class.java)
        val fragment = activity.layoutInflater.inflate(R.layout.fragment_contacts, null) as
            com.shomer.contacts.fragments.ContactsFragment
        fragment.setupFragment(activity)
        val initialTabs = activity.config.showTabs
        activity.config.showTabs = initialTabs or org.fossify.commons.helpers.TAB_CONTACTS
        try {
            val hint = activity.getString(R.string.no_contacts_with_emails)
            fragment.refreshContacts(arrayListOf(), placeholderText = hint, visibleSources = emptyList())
            val text = requireNotNull(fragment.findViewById<TextView>(R.id.fragment_placeholder))
            assertEquals(hint, text.text.toString())
            fragment.onSearchQueryChanged("synthetic")
            assertEquals(activity.getString(R.string.contacts_searching), text.text.toString())
            fragment.onSearchClosed()
            assertEquals(hint, text.text.toString())
            assertEquals(View.GONE, requireNotNull(fragment.findViewById<View>(R.id.fragment_placeholder_2)).visibility)
        } finally {
            fragment.onSearchClosed()
            activity.config.showTabs = initialTabs
        }
    }

    @Test fun leavingGroupSearchRestoresOrdinaryEmptyGroupLabel() {
        val activity = open(MainActivity::class.java)
        val fragment = activity.layoutInflater.inflate(R.layout.fragment_groups, null) as
            com.shomer.contacts.fragments.GroupsFragment
        fragment.setupFragment(activity)
        val text = requireNotNull(fragment.findViewById<TextView>(R.id.fragment_placeholder))
        text.setText(org.fossify.commons.R.string.no_items_found)
        fragment.onSearchClosed()
        assertEquals(activity.getString(R.string.no_group_created), text.text.toString())
    }
}
