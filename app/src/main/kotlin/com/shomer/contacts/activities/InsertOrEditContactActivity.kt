package com.shomer.contacts.activities

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.ContentUris
import androidx.appcompat.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.view.KeyEvent
import androidx.core.view.doOnLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.viewpager.widget.ViewPager
import org.fossify.commons.databinding.BottomTablayoutItemBinding
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import org.fossify.commons.models.contacts.Contact
import com.shomer.contacts.R
import com.shomer.contacts.adapters.ViewPagerAdapter
import com.shomer.contacts.databinding.ActivityInsertEditContactBinding
import com.shomer.contacts.dialogs.ChangeSortingDialog
import com.shomer.contacts.dialogs.FilterContactSourcesDialog
import com.shomer.contacts.dpad.stepRow
import com.shomer.contacts.dpad.wrapIndex
import com.shomer.contacts.extensions.config
import com.shomer.contacts.fragments.MyViewPagerFragment
import com.shomer.contacts.helpers.ADD_NEW_CONTACT_NUMBER
import com.shomer.contacts.helpers.KEY_EMAIL
import com.shomer.contacts.helpers.KEY_NAME
import com.shomer.contacts.helpers.focusedAdapterPosition
import com.shomer.contacts.helpers.ContactPickerPolicy
import com.shomer.contacts.helpers.RefreshQueue
import com.shomer.contacts.helpers.ProviderLoadDeadline
import com.shomer.contacts.interfaces.RefreshContactsListener

class InsertOrEditContactActivity : SimpleActivity(), RefreshContactsListener {
    companion object {
        private const val START_INSERT_ACTIVITY = 1
        private const val START_EDIT_ACTIVITY = 2
    }

    private var isSelectContactIntent = false
    private var specialMimeType: String? = null

    override var isSearchBarEnabled = true

    private val binding by viewBinding(ActivityInsertEditContactBinding::inflate)

    private val contactsFavoritesList = arrayListOf(TAB_CONTACTS, TAB_FAVORITES)
    private lateinit var visibleTabs: List<Int>
    private val refreshQueue = RefreshQueue()
    private val providerLoad = ProviderLoadDeadline()
    private var isResolvingSelection = false
    private var pickerGeneration = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupOptionsMenu()
        isSelectContactIntent = intent.action == Intent.ACTION_PICK
        setupEdgeToEdge(
            padBottomImeAndSystem = listOf(binding.insertEditTabsHolder),
        )

        visibleTabs = ContactPickerPolicy.tabs(config.showTabs)
        if (isSelectContactIntent) {
            if (!ContactPickerPolicy.supports(intent.data, intent.type)) {
                setResult(RESULT_CANCELED)
                toast(R.string.picker_contact_unavailable)
                finish()
                return
            }
            specialMimeType = ContactPickerPolicy.fieldType(intent.data, intent.type)
        }

        binding.newContactHolder.beGoneIf(isSelectContactIntent)
        binding.selectContactLabel.beGoneIf(isSelectContactIntent)

        if (checkAppSideloading()) {
            return
        }

        setupTabs()

        handlePermission(PERMISSION_READ_CONTACTS) { granted ->
            if (isSelectContactIntent) {
                if (granted) initFragments() else {
                    toast(R.string.picker_read_permission_required)
                    finish()
                }
            } else if (granted) {
                handlePermission(PERMISSION_WRITE_CONTACTS) {
                    handlePermission(PERMISSION_GET_ACCOUNTS) {
                        initFragments()
                    }
                }
            } else {
                initFragments()
            }
        }
    }

    override fun onDestroy() {
        providerLoad.cancel()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        updateMenuColors()
        setupTabColors()
    }

    /**
     * On a contact row: Left/Right switch between the Contacts and Favorites tabs, one tab per press and wrapping round
     * (inside a favorites grid only from its first or last column); Up/Down move exactly one row.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val focused = currentFocus
        val list = getCurrentFragment()?.getListView()
        if (event.action == KeyEvent.ACTION_DOWN && focused != null && list != null && list.findContainingItemView(focused) != null) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val isLeft = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                    val grid = list.layoutManager as? GridLayoutManager
                    val column = if (grid != null && grid.spanCount > 1) list.focusedAdapterPosition() % grid.spanCount else -1
                    val insideGrid = column >= 0 && grid != null && (if (isLeft) column > 0 else column < grid.spanCount - 1)
                    val count = binding.viewPager.adapter?.count ?: 0
                    if (!insideGrid && count > 1) {
                        if (event.repeatCount == 0) {
                            binding.viewPager.currentItem = wrapIndex(binding.viewPager.currentItem, count, if (isLeft) -1 else 1)
                            binding.viewPager.post { getCurrentFragment()?.focusContent(0) }
                        }
                        return true
                    }
                }

                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (list.stepRow(if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1)) {
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun setupOptionsMenu() {
        binding.insertEditMenu.requireToolbar().inflateMenu(R.menu.menu_insert_or_edit)
        binding.insertEditMenu.requireToolbar().menu.add(0, R.id.dpad_retry_contacts, 1, R.string.contacts_retry_load)
        binding.insertEditMenu.toggleHideOnScroll(false)
        binding.insertEditMenu.setupMenu()

        binding.insertEditMenu.onSearchClosedListener = {
            getAllFragments().forEach {
                it?.onSearchClosed()
            }
        }

        binding.insertEditMenu.onSearchTextChangedListener = { text ->
            getCurrentFragment()?.onSearchQueryChanged(text)
        }

        binding.insertEditMenu.requireToolbar().setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.sort -> showSortingDialog()
                R.id.filter -> showFilterDialog()
                R.id.dpad_retry_contacts -> refreshContacts(getTabsMask())
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }
    }

    private fun updateMenuColors() {
        binding.insertEditMenu.updateColors()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (resultCode == Activity.RESULT_OK && requestCode in listOf(START_INSERT_ACTIVITY, START_EDIT_ACTIVITY)) {
            hideKeyboard()
            finish()
        }
    }

    override fun onBackPressedCompat(): Boolean {
        return if (binding.insertEditMenu.isSearchOpen) {
            binding.insertEditMenu.closeSearch()
            true
        } else {
            false
        }
    }

    private fun initFragments() {
        binding.viewPager.addOnPageChangeListener(object : ViewPager.OnPageChangeListener {
            override fun onPageScrollStateChanged(state: Int) {}

            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {}

            override fun onPageSelected(position: Int) {
                binding.insertEditTabsHolder.getTabAt(position)?.select()
                getAllFragments().forEach {
                    it?.finishActMode()
                }
            }
        })

        binding.viewPager.doOnLayout {
            refreshContacts(getTabsMask())
        }

        binding.selectContactLabel.setTextColor(getProperPrimaryColor())
        binding.newContactTmb.setImageDrawable(
            resources.getColoredDrawableWithColor(
                org.fossify.commons.R.drawable.ic_add_person_vector,
                getProperTextColor()
            )
        )
        binding.newContactName.setTextColor(getProperTextColor())
        binding.newContactHolder.setOnClickListener {
            createNewContact()
        }
    }

    private fun setupTabs() {
        binding.insertEditTabsHolder.removeAllTabs()
        visibleTabs.forEach { tab ->
            val index = contactsFavoritesList.indexOf(tab)
            binding.insertEditTabsHolder.newTab().setCustomView(org.fossify.commons.R.layout.bottom_tablayout_item).apply tab@{
                customView?.let { BottomTablayoutItemBinding.bind(it) }?.apply {
                    tabItemIcon.setImageDrawable(getTabIcon(index))
                    tabItemLabel.text = getTabLabel(index)
                    binding.insertEditTabsHolder.addTab(this@tab)
                }
            }
        }

        binding.insertEditTabsHolder.onTabSelectionChanged(
            tabUnselectedAction = {
                updateBottomTabItemColors(it.customView, false, getDeselectedTabDrawableIds()[it.position])
            },
            tabSelectedAction = {
                binding.insertEditMenu.closeSearch()
                binding.viewPager.currentItem = it.position
                updateBottomTabItemColors(it.customView, true, getSelectedTabDrawableIds()[it.position])
            }
        )

        binding.insertEditTabsHolder.beGoneIf(binding.insertEditTabsHolder.tabCount == 1)
    }

    private fun getCurrentFragment(): MyViewPagerFragment<*>? {
        return if (visibleTabs.getOrNull(binding.viewPager.currentItem) == TAB_CONTACTS) {
            findViewById(R.id.contacts_fragment)
        } else {
            findViewById(R.id.favorites_fragment)
        }
    }

    private fun getAllFragments(): ArrayList<MyViewPagerFragment<*>?> {
        return arrayListOf<MyViewPagerFragment<*>?>(
            findViewById(R.id.contacts_fragment),
            findViewById(R.id.favorites_fragment)
        )
    }

    private fun setupTabColors() {
        val activeView = binding.insertEditTabsHolder.getTabAt(binding.viewPager.currentItem)?.customView
        updateBottomTabItemColors(activeView, true, getSelectedTabDrawableIds()[binding.viewPager.currentItem])

        getInactiveTabIndexes(binding.viewPager.currentItem).forEach { index ->
            val inactiveView = binding.insertEditTabsHolder.getTabAt(index)?.customView
            updateBottomTabItemColors(inactiveView, false, getDeselectedTabDrawableIds()[index])
        }

        val bottomBarColor = getBottomNavigationBackgroundColor()
        binding.insertEditTabsHolder.setBackgroundColor(bottomBarColor)
    }

    private fun getInactiveTabIndexes(activeIndex: Int) = (0 until binding.insertEditTabsHolder.tabCount).filter { it != activeIndex }

    private fun getSelectedTabDrawableIds() = arrayOf(
        org.fossify.commons.R.drawable.ic_person_vector,
        org.fossify.commons.R.drawable.ic_star_vector
    )

    private fun getDeselectedTabDrawableIds() = arrayOf(
        org.fossify.commons.R.drawable.ic_person_outline_vector,
        org.fossify.commons.R.drawable.ic_star_outline_vector
    )

    override fun refreshContacts(refreshTabsMask: Int) {
        runOnUiThread refresh@{
            if (isDestroyed || isFinishing || !refreshQueue.begin(refreshTabsMask)) return@refresh
            if (binding.viewPager.adapter == null) {
                binding.viewPager.adapter = ViewPagerAdapter(this, contactsFavoritesList, getTabsMask())
            }

            val mime = specialMimeType
            val request = providerLoad.begin {
                refreshQueue.complete()
                if (!isDestroyed && !isFinishing) toast(R.string.contacts_load_timed_out)
            }
            ensureBackgroundThread {
                val sources = getVisibleContactSources()
                ContactsHelper(this).getContacts { result ->
                    val contacts = result.filterTo(ArrayList()) { contact ->
                        ContactPickerPolicy.canShow(isSelectContactIntent, contact.isPrivate(), mime, contact.phoneNumbers.isNotEmpty(), contact.emails.isNotEmpty())
                    }
                    runOnUiThread publish@{
                        if (!providerLoad.finish(request) || isDestroyed || isFinishing) return@publish
                        val pending = refreshQueue.complete()
                        if (pending != 0) {
                            refreshContacts(refreshTabsMask or pending)
                            return@publish
                        }
                        val placeholder = when (mime) {
                            Email.CONTENT_ITEM_TYPE -> getString(R.string.no_contacts_with_emails)
                            Phone.CONTENT_ITEM_TYPE -> getString(R.string.no_contacts_with_phone_numbers)
                            else -> null
                        }
                        val panes = listOf(TAB_CONTACTS to R.id.contacts_fragment, TAB_FAVORITES to R.id.favorites_fragment)
                        panes.forEach { (tab, id) ->
                            if (refreshTabsMask and tab != 0) {
                                findViewById<MyViewPagerFragment<*>>(id)?.apply {
                                    skipHashComparing = true
                                    refreshContacts(contacts, placeholder, sources)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun contactClicked(contact: Contact) {
        hideKeyboard()
        if (isSelectContactIntent) {
            resolvePickedContact(contact)
        } else {
            val phoneNumber = getPhoneNumberFromIntent(intent) ?: ""
            val email = getEmailFromIntent(intent) ?: ""
            Intent(applicationContext, EditContactActivity::class.java).apply {
                data = getContactPublicUri(contact)
                action = ADD_NEW_CONTACT_NUMBER

                if (phoneNumber.isNotEmpty()) {
                    putExtra(KEY_PHONE, phoneNumber)
                }

                if (email.isNotEmpty()) {
                    putExtra(KEY_EMAIL, email)
                }

                putExtra(IS_PRIVATE, contact.isPrivate())
                startActivityForResult(this, START_EDIT_ACTIVITY)
            }
        }
    }

    private fun resolvePickedContact(contact: Contact) {
        if (isResolvingSelection || contact.isPrivate()) return
        val mime = specialMimeType
        if (mime == null) {
            isResolvingSelection = true
            val request = ++pickerGeneration
            val publicUri = getContactPublicUri(contact)
            ensureBackgroundThread {
                val live = runCatching {
                    com.shomer.contacts.helpers.AtomicContactWrites(this).revision(contact.id)
                        ?.takeIf { it.aggregate == contact.contactId.toLong() }
                }.getOrNull()
                runOnUiThread {
                    if (pickerGeneration != request || isDestroyed || isFinishing) return@runOnUiThread
                    isResolvingSelection = false
                    if (live != null && hasPermission(PERMISSION_READ_CONTACTS)) returnPickedUri(publicUri)
                    else toast(R.string.picker_contact_unavailable)
                }
            }
            return
        }

        isResolvingSelection = true
        val request = ++pickerGeneration
        ensureBackgroundThread {
            val rows = runCatching {
                val projection = arrayOf(ContactsContract.Data._ID, ContactsContract.Data.DATA1)
                val selection = "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?"
                val args = arrayOf(contact.id.toString(), mime)
                contentResolver.query(ContactsContract.Data.CONTENT_URI, projection, selection, args, "${ContactsContract.Data.IS_SUPER_PRIMARY} DESC, ${ContactsContract.Data.IS_PRIMARY} DESC, ${ContactsContract.Data._ID}")?.use { cursor ->
                    buildList {
                        while (cursor.moveToNext()) {
                            val value = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                            add(ContactPickerPolicy.Field(cursor.getLong(0), value))
                        }
                    }
                }.orEmpty()
            }.getOrDefault(emptyList())
            runOnUiThread {
                if (isDestroyed || isFinishing || pickerGeneration != request) return@runOnUiThread
                when (rows.size) {
                    0 -> {
                        isResolvingSelection = false
                        toast(R.string.picker_contact_unavailable)
                    }
                    1 -> returnPickedField(rows.single(), contact.id, mime)
                    else -> {
                        var chosen = false
                        AlertDialog.Builder(this)
                            .setTitle(R.string.select_contact_detail)
                            .setItems(rows.map { it.value }.toTypedArray()) { _, index ->
                                chosen = true
                                returnPickedField(rows[index], contact.id, mime)
                            }
                            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
                            .show().setOnDismissListener { if (!chosen) isResolvingSelection = false }
                    }
                }
            }
        }
    }

    private fun returnPickedField(field: ContactPickerPolicy.Field, rawId: Int, mime: String) {
        isResolvingSelection = true
        val request = ++pickerGeneration
        val uri = ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, field.id)
        ensureBackgroundThread {
            val same = runCatching {
                contentResolver.query(uri, arrayOf(ContactsContract.Data.RAW_CONTACT_ID,
                    ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1), null, null, null)?.use { row ->
                    row.moveToFirst() && row.getInt(0) == rawId && row.getString(1) == mime && row.getString(2) == field.value
                } == true
            }.getOrDefault(false)
            runOnUiThread {
                if (pickerGeneration != request || isDestroyed || isFinishing) return@runOnUiThread
                isResolvingSelection = false
                if (same && hasPermission(PERMISSION_READ_CONTACTS)) returnPickedUri(uri)
                else toast(R.string.picker_contact_unavailable)
            }
        }
    }

    private fun returnPickedUri(uri: Uri) {
        setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        finish()
    }

    private fun createNewContact() {
        val name = intent.getStringExtra(KEY_NAME) ?: ""
        val phoneNumber = getPhoneNumberFromIntent(intent) ?: ""
        val email = getEmailFromIntent(intent) ?: ""

        Intent().apply {
            action = Intent.ACTION_INSERT
            data = ContactsContract.Contacts.CONTENT_URI

            if (phoneNumber.isNotEmpty()) {
                putExtra(KEY_PHONE, phoneNumber)
            }

            if (name.isNotEmpty()) {
                putExtra(KEY_NAME, name)
            }

            if (email.isNotEmpty()) {
                putExtra(KEY_EMAIL, email)
            }

            try {
                startActivityForResult(this, START_INSERT_ACTIVITY)
            } catch (e: ActivityNotFoundException) {
                toast(org.fossify.commons.R.string.no_app_found)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }

    private fun showSortingDialog() {
        ChangeSortingDialog(this) {
            refreshContacts(getTabsMask())
        }
    }

    fun showFilterDialog() {
        FilterContactSourcesDialog(this) {
            findViewById<MyViewPagerFragment<*>>(R.id.contacts_fragment)?.forceListRedraw = true
            refreshContacts(getTabsMask())
        }
    }

    private fun getTabsMask() = visibleTabs.reduce { current, tab -> current or tab }
}
