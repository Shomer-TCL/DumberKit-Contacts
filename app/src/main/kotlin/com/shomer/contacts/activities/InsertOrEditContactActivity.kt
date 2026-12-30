package com.shomer.contacts.activities

import com.shomer.contacts.App
import com.shomer.contacts.helpers.ContactProjectionOwner
import com.shomer.contacts.helpers.ProjectionActionGate
import com.shomer.contacts.helpers.ListPolicy
import com.shomer.contacts.helpers.ListPreview
import com.shomer.contacts.helpers.listIdentity
import com.shomer.contacts.helpers.ContactRevision
import com.shomer.contacts.helpers.AtomicContactWrites
import com.shomer.contacts.helpers.ContactsChanges
import com.google.android.material.snackbar.Snackbar
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.view.doOnLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager.widget.ViewPager
import org.fossify.commons.databinding.BottomTablayoutItemBinding
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import org.fossify.commons.models.contacts.Contact
import com.shomer.contacts.R
import com.shomer.contacts.theme.prepareShomerTab
import com.shomer.contacts.theme.paintShomerTab
import com.shomer.contacts.theme.shomerLook
import com.shomer.contacts.adapters.ViewPagerAdapter
import com.shomer.contacts.databinding.ActivityInsertEditContactBinding
import com.shomer.contacts.dialogs.ChangeSortingDialog
import com.shomer.contacts.dialogs.FilterContactSourcesDialog
import com.shomer.contacts.dpad.ContactPress
import com.shomer.contacts.dpad.installOwnedDpadDialog
import com.shomer.contacts.dpad.stepRow
import com.shomer.contacts.dpad.GridTabNavigation
import com.shomer.contacts.dpad.isFreshContactPress
import com.shomer.contacts.dpad.TabFocusRequest
import com.shomer.contacts.dpad.wrapIndex
import com.shomer.contacts.extensions.config
import com.shomer.contacts.fragments.MyViewPagerFragment
import com.shomer.contacts.helpers.ADD_NEW_CONTACT_NUMBER
import com.shomer.contacts.helpers.KEY_EMAIL
import com.shomer.contacts.helpers.KEY_NAME
import com.shomer.contacts.helpers.focusedAdapterPosition
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.helpers.cancelDpadFocusRetry
import com.shomer.contacts.helpers.ContactPickerPolicy
import com.shomer.contacts.helpers.ContactPrefill
import com.shomer.contacts.helpers.LiveContactPicker
import com.shomer.contacts.helpers.RefreshQueue
import com.shomer.contacts.helpers.ProviderLoadDeadline
import com.shomer.contacts.interfaces.RefreshContactsListener

class InsertOrEditContactActivity : SimpleActivity(), RefreshContactsListener, ContactProjectionOwner {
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
    private var providerWarning: Snackbar? = null
    private var isResolvingSelection = false
    private val selectionDeadline = ProviderLoadDeadline()
    private val tabFocusRequest = TabFocusRequest()
    private var verticalPress: ContactPress.Identity? = null
    private var lastMenuFocus: View? = null
    private val lists get()=(application as App).contactLists
    private var currentPreview:ListPreview?=null
    private var pendingPreview:Pair<ListPreview,String?>?=null
    private val layoutListener=android.view.ViewTreeObserver.OnGlobalLayoutListener { presentPending() }
    private var requestFull=false
    private var resumed=false
    private var navigation=0L
    private val refreshHandler=android.os.Handler(android.os.Looper.getMainLooper())
    private val refreshDirty=Runnable { if(resumed && binding.viewPager.adapter!=null) requestContactRefresh(getTabsMask()) }
    private val dirtyCallback:(Boolean)->Unit={ hard ->
        if(hard) {
            currentPreview=null
            pendingPreview=null
            getAllFragments().forEach { it?.clearUnavailable() }
        }
        refreshHandler.removeCallbacks(refreshDirty)
        if(resumed) refreshHandler.postDelayed(refreshDirty,100L)
    }
    private val actionGate by lazy { ProjectionActionGate(this,lists,{currentPreview},{navigation}) { refreshContacts(getTabsMask()) } }

    override fun rowFocusGeneration()=navigation
    override fun currentListUsable()=currentPreview?.let(lists::current)==true && !isDestroyed && !isFinishing
    override fun requestCompleteList() {
        if(requestFull || currentPreview?.full==true && currentListUsable()) return
        requestFull=true
        requestContactRefresh(getTabsMask())
    }
    override fun loadPrivateListThumbnail(contact:Contact,deliver:(android.graphics.Bitmap)->Unit) {
        val snapshot=currentPreview ?: return
        if(contact.isPrivate() && currentListUsable()) lists.loadPrivateThumbnail(contact.id,snapshot.epoch,deliver)
    }
    override fun withCurrentContacts(shown:List<Contact>,stillCurrent:()->Boolean,action:(ArrayList<Contact>)->Unit) =
        actionGate.resolve(shown,stillCurrent,action)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        lists.subscribe(dirtyCallback)
        setupOptionsMenu()
        isSelectContactIntent = intent.action == Intent.ACTION_PICK
        setupEdgeToEdge(
            padBottomImeAndSystem = listOf(binding.insertEditTabsHolder),
        )

        visibleTabs = ContactPickerPolicy.tabs(config.showTabs)
        binding.viewPager.offscreenPageLimit=(visibleTabs.size-1).coerceAtLeast(1)
        binding.viewPager.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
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
        binding.newContactHolder.applyDpadFocusHighlight()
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
        refreshHandler.removeCallbacksAndMessages(null)
        pendingPreview=null
        if(binding.viewPager.viewTreeObserver.isAlive) binding.viewPager.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        lists.unsubscribe(dirtyCallback)
        actionGate.cancel()
        providerLoad.cancel()
        refreshQueue.close()
        providerWarning?.dismiss()
        providerWarning = null
        selectionDeadline.cancel()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        resumed=true
        if(binding.viewPager.adapter!=null) {
            if(ContactsChanges.pending) { ContactsChanges.pending=false; lists.invalidate(notify=false) }
            if(!currentListUsable()) requestContactRefresh(getTabsMask())
        }
        updateMenuColors()
        setupTabColors()
    }

    override fun onPause() {
        resumed=false
        lists.retainOnLeave(currentPreview)
        refreshHandler.removeCallbacks(refreshDirty)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            navigation++
            tabFocusRequest.cancel()
            binding.root.cancelDpadFocusRetry()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            navigation++
            tabFocusRequest.cancel()
            binding.root.cancelDpadFocusRetry()
        }
        return super.dispatchTouchEvent(event)
    }

    /**
     * On a contact row: Left/Right switch between the Contacts and Favorites tabs, one tab per press and wrapping round
     * (inside a favorites grid only from its first or last column); Up/Down move exactly one row.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val identity = ContactPress.Identity(event.keyCode, event.downTime, event.deviceId)
        if (verticalPress == identity) {
            if (event.action == KeyEvent.ACTION_UP) verticalPress = null
            return true
        }
        val freshPress = isFreshContactPress(event.action, event.repeatCount, event.isCanceled)
        if (freshPress) {
            navigation++
            verticalPress = null
            tabFocusRequest.cancel()
            binding.root.cancelDpadFocusRetry()
        }
        val focused = currentFocus
        val fragment = getCurrentFragment()
        val list = fragment?.getListView()
        val down = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
        val up = event.keyCode == KeyEvent.KEYCODE_DPAD_UP
        val menu = binding.insertEditMenu
        val create = binding.newContactHolder
        val createAvailable = !isSelectContactIntent && create.isShown && create.isEnabled && create.isClickable
        // The common toolbar can hold the focus itself or one of the action/search views.
        // INSERT_OR_EDIT has an extra first action; PICK must still go directly to results.
        // Consume a whole physical transition so the repeat/release cannot jump a second row.
        if (freshPress && (up || down)) {
            val position = list?.focusedAdapterPosition() ?: RecyclerView.NO_POSITION
            val firstRowSize = (list?.layoutManager as? GridLayoutManager)?.spanCount ?: 1
            val onFirstRow = position in 0 until firstRowSize &&
                focused != null && list?.findContainingItemView(focused) != null
            fun focusMenu(): Boolean {
                val previous = lastMenuFocus?.takeIf { it.isShown && it.isEnabled }
                return previous?.requestFocusFromTouch() == true || menu.requestFocusFromTouch()
            }
            val handled = when {
                down && menu.hasFocus() -> {
                    lastMenuFocus = focused
                    if (createAvailable) create.requestFocusFromTouch()
                    else fragment?.focusContent(0) == true
                }
                down && createAvailable && create.hasFocus() -> {
                    // Stay on the valid create action until a real result can receive focus.
                    if (list?.isShown == true && (list.adapter?.itemCount ?: 0) > 0) fragment?.focusContent(0)
                    true
                }
                up && createAvailable && create.hasFocus() -> focusMenu()
                up && onFirstRow -> if (createAvailable) create.requestFocusFromTouch() else focusMenu()
                else -> false
            }
            if (handled) {
                verticalPress = identity
                return true
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN && focused != null && list != null && list.findContainingItemView(focused) != null) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val isLeft = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                    val grid = list.layoutManager as? GridLayoutManager
                    val gridStep = if (grid != null && grid.spanCount > 1) {
                        GridTabNavigation.horizontalStep(
                            position = list.focusedAdapterPosition(),
                            itemCount = list.adapter?.itemCount ?: 0,
                            spanCount = grid.spanCount,
                            left = isLeft,
                            rtl = list.layoutDirection == View.LAYOUT_DIRECTION_RTL,
                        )
                    } else null
                    if (gridStep == GridTabNavigation.Step.UNKNOWN_POSITION) return true
                    val canLeaveGrid = gridStep != GridTabNavigation.Step.WITHIN_ROW
                    val count = binding.viewPager.adapter?.count ?: 0
                    if (canLeaveGrid && count > 1) {
                        if (freshPress) {
                            val pager = binding.viewPager
                            val delta = GridTabNavigation.indexDelta(
                                left = isLeft,
                                rtl = binding.insertEditTabsHolder.layoutDirection == View.LAYOUT_DIRECTION_RTL,
                            )
                            val target = wrapIndex(pager.currentItem, count, delta)
                            pager.currentItem = target
                            val destination = getCurrentFragment()
                            val request = tabFocusRequest.begin(target)
                            pager.post {
                                if (tabFocusRequest.consume(request, pager.currentItem,
                                        hasWindowFocus() && !isFinishing && !isDestroyed &&
                                            getCurrentFragment() === destination)) {
                                    destination?.focusContent(0)
                                }
                            }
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
            tabFocusRequest.cancel()
            getAllFragments().forEach {
                it?.onSearchClosed()
            }
        }

        binding.insertEditMenu.onSearchTextChangedListener = { text ->
            tabFocusRequest.cancel()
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
        // Back can close search without destroying this Activity. Invalidate any
        // unresolved pick first so a late provider response cannot return it.
        val canceledPick = isResolvingSelection
        if (canceledPick) {
            selectionDeadline.cancel()
            isResolvingSelection = false
        }
        if (binding.insertEditMenu.isSearchOpen) {
            binding.insertEditMenu.closeSearch()
            return true
        }
        return canceledPick
    }

    private fun initFragments() {
        binding.viewPager.addOnPageChangeListener(object : ViewPager.OnPageChangeListener {
            override fun onPageScrollStateChanged(state: Int) {}

            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {}

            override fun onPageSelected(position: Int) {
                tabFocusRequest.cancel()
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
                    prepareShomerTab(getTabLabel(index))
                    binding.insertEditTabsHolder.addTab(this@tab)
                }
            }
        }

        binding.insertEditTabsHolder.onTabSelectionChanged(
            tabUnselectedAction = {
                paintShomerTab(it.customView, false)
            },
            tabSelectedAction = {
                binding.insertEditMenu.closeSearch()
                binding.viewPager.currentItem = it.position
                paintShomerTab(it.customView, true)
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
        paintShomerTab(activeView, true)

        getInactiveTabIndexes(binding.viewPager.currentItem).forEach { index ->
            val inactiveView = binding.insertEditTabsHolder.getTabAt(index)?.customView
            paintShomerTab(inactiveView, false)
        }

        binding.insertEditTabsHolder.setBackgroundColor(shomerLook().bar)
    }

    private fun getInactiveTabIndexes(activeIndex: Int) = (0 until binding.insertEditTabsHolder.tabCount).filter { it != activeIndex }

    override fun refreshContacts(refreshTabsMask: Int) {
        runOnUiThread { requestContactRefresh(refreshTabsMask) }
    }

    private fun requestContactRefresh(requestedTabs: Int, allowTimeoutReplay: Boolean = true) {
        if (isDestroyed || isFinishing) return
        if (isSelectContactIntent && !hasPermission(PERMISSION_READ_CONTACTS)) {
            toast(R.string.picker_read_permission_required)
            finish()
            return
        }
        val attempt = refreshQueue.begin(requestedTabs, allowTimeoutReplay) ?: return
        if (binding.viewPager.adapter == null) {
            binding.viewPager.adapter = ViewPagerAdapter(this, contactsFavoritesList, getTabsMask())
        }

        val mime = specialMimeType
        val picker = isSelectContactIntent
        fun showProviderTimeout() {
            if (providerWarning?.isShownOrQueued == true) return
            providerWarning = Snackbar.make(binding.root, R.string.contacts_list_load_timed_out, Snackbar.LENGTH_INDEFINITE)
                .also { warning ->
                    findViewById<View>(R.id.dpad_softkey_bar)?.let { warning.setAnchorView(it) }
                    warning.show()
                }
        }
        fun warnIfTimedOut() {
            if (refreshQueue.deadlineExpired(attempt) && !isDestroyed && !isFinishing) {
                showProviderTimeout()
            }
        }
        val request = providerLoad.begin(::warnIfTimedOut)
        val policy=ListPolicy.capture(this)
        lists.prepare(policy)
        val full=requestFull || binding.insertEditMenu.isSearchOpen
        if(currentPreview?.policy?.let { it!=policy }==true) {
            currentPreview=null
            pendingPreview=null
            getAllFragments().forEach { it?.clearUnavailable() }
        }
        fun finish(snapshot:ListPreview?) {
            if(isDestroyed || isFinishing) return
            val result=refreshQueue.complete(attempt) ?: return
            providerLoad.finish(request)
            if(snapshot!=null && result.publish && lists.current(snapshot)) {
                currentPreview=snapshot
                requestFull=false
                providerWarning?.dismiss()
                providerWarning=null
                Contact.sorting=snapshot.policy.sorting
                Contact.startWithSurname=snapshot.policy.surnameFirst
                val placeholder = when (mime) {
                    Email.CONTENT_ITEM_TYPE -> getString(R.string.no_contacts_with_emails)
                    Phone.CONTENT_ITEM_TYPE -> getString(R.string.no_contacts_with_phone_numbers)
                    else -> null
                }
                // Every visible pane is derived from this same immutable subset.
                pendingPreview=snapshot to placeholder
                presentPending()
                if(!snapshot.full && snapshot.rows.size<=5000) refreshHandler.postDelayed({
                    if(resumed && currentPreview===snapshot && currentListUsable() && !requestFull && !binding.insertEditMenu.isSearchOpen)
                        lists.prewarm(snapshot.policy)
                },450L)
            } else if(snapshot==null) {
                requestFull=false
                showProviderTimeout()
            }
            if(result.refreshMask!=0) requestContactRefresh(result.refreshMask,result.nextTimeoutReplay)
        }
        fun received(snapshot:ListPreview?) {
            if(snapshot==null || !lists.current(snapshot)) { finish(null); return }
            // Build filtered rows and their signatures on the worker, never
            // materialize private photos or iterate every row on the UI thread.
            if(!lists.runAction {
                val filtered=runCatching {
                    snapshot.subset { contact ->
                        ContactPickerPolicy.canShow(picker,contact.isPrivate(),mime,contact.phoneNumbers.isNotEmpty(),contact.emails.isNotEmpty())
                    }
                }.getOrNull()
                runOnUiThread {
                    if(picker && !hasPermission(PERMISSION_READ_CONTACTS)) {
                        toast(R.string.picker_read_permission_required)
                        this@InsertOrEditContactActivity.finish()
                    } else finish(filtered)
                }
            }) finish(null)
        }
        lists.read(policy,full,::received)
    }

    private fun presentPending() {
        val (snapshot,placeholder)=pendingPreview ?: return
        if(currentPreview!==snapshot || !currentListUsable()) { pendingPreview=null; return }
        val panes=getAllFragments().filterNotNull()
        if(panes.size!=visibleTabs.size) return
        pendingPreview=null
        panes.forEach { it.publishPrepared(snapshot,placeholder) }
    }

    override fun contactClicked(contact: Contact) {
        val snapshot=currentPreview ?: return
        if(!currentListUsable() || snapshot.rowsByIdentity[contact.listIdentity()]!==contact) {
            toast(R.string.contacts_row_changed)
            refreshContacts(getTabsMask())
            return
        }
        hideKeyboard()
        if (isSelectContactIntent) {
            val revision=snapshot.revisions[contact.listIdentity()] ?: return
            resolvePickedContact(contact,revision)
        } else withCurrentContacts(listOf(contact)) { actual ->
            val fresh=actual.single()
            val phoneNumber = getPhoneNumberFromIntent(intent) ?: ""
            val email = getEmailFromIntent(intent) ?: ""
            Intent(applicationContext, EditContactActivity::class.java).apply {
                data = if(fresh.isPrivate()) Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI,"local_${fresh.id}")
                    else android.content.ContentUris.withAppendedId(ContactsContract.RawContacts.CONTENT_URI,fresh.id.toLong())
                putExtra(CONTACT_ID,fresh.id)
                action = ADD_NEW_CONTACT_NUMBER
                if (phoneNumber.isNotEmpty()) putExtra(KEY_PHONE, phoneNumber)
                if (email.isNotEmpty()) putExtra(KEY_EMAIL, email)
                putExtra(IS_PRIVATE, fresh.isPrivate())
                startActivityForResult(this, START_EDIT_ACTIVITY)
            }
        }
    }

    private fun beginSelection(): Long {
        isResolvingSelection = true
        return selectionDeadline.begin {
            isResolvingSelection = false
            if (!isDestroyed && !isFinishing) toast(R.string.contacts_load_timed_out)
        }
    }

    private fun resolvePickedContact(contact: Contact, expected: ContactRevision) {
        if (isResolvingSelection || contact.isPrivate() || contact.id <= 0 || contact.contactId <= 0) return
        val mime = specialMimeType
        val picker = LiveContactPicker(this)
        val request = beginSelection()
        ensureBackgroundThread {
            val writer=AtomicContactWrites(this)
            val matches=runCatching { writer.revision(contact.id)==expected }.getOrDefault(false)
            val selection = runCatching {
                if (matches && mime == null) {
                    picker.contactUri(contact.id, contact.contactId.toLong())
                } else null
            }.getOrNull()
            val rows = if (mime == null || !matches) emptyList() else runCatching {
                picker.fields(contact.id, contact.contactId.toLong(), mime)
            }.getOrDefault(emptyList())
            val unchanged=runCatching { writer.revision(contact.id)==expected }.getOrDefault(false)
            runOnUiThread {
                if (!selectionDeadline.finish(request) || isDestroyed || isFinishing) return@runOnUiThread
                if(!unchanged || !currentListUsable()) { returnPickedUri(null); return@runOnUiThread }
                if (mime == null) {
                    returnPickedUri(selection)
                } else when (rows.size) {
                    0 -> returnPickedUri(null)
                    1 -> returnPickedField(rows.single(), contact.id, contact.contactId.toLong(), mime, expected)
                    else -> {
                        var chosen = false
                        val dialog = AlertDialog.Builder(this)
                            .setTitle(R.string.select_contact_detail)
                            .setItems(rows.map { it.value }.toTypedArray()) { _, index ->
                                chosen = true
                                returnPickedField(rows[index], contact.id, contact.contactId.toLong(), mime, expected)
                            }
                            .setNegativeButton(org.fossify.commons.R.string.cancel, null)
                            .create()
                        dialog.setOnDismissListener { if (!chosen) isResolvingSelection = false }
                        dialog.show()
                        installOwnedDpadDialog(dialog, this)
                    }
                }
            }
        }
    }

    private fun returnPickedField(field: LiveContactPicker.Field, rawId: Int, aggregateId: Long, mime: String, expected: ContactRevision) {
        val request = beginSelection()
        ensureBackgroundThread {
            val uri = runCatching {
                val writer=AtomicContactWrites(this)
                if(writer.revision(rawId)!=expected) null
                else LiveContactPicker(this).fieldUri(field,rawId,aggregateId,mime)?.takeIf { writer.revision(rawId)==expected }
            }.getOrNull()
            runOnUiThread {
                if (!selectionDeadline.finish(request) || isDestroyed || isFinishing) return@runOnUiThread
                returnPickedUri(uri)
            }
        }
    }

    private fun returnPickedUri(uri: Uri?) {
        isResolvingSelection = false
        val result = uri?.let { LiveContactPicker.readResult(it, specialMimeType) }
        if (result == null || !hasPermission(PERMISSION_READ_CONTACTS)) {
            toast(R.string.picker_contact_unavailable)
            return
        }
        setResult(RESULT_OK, result)
        finish()
    }

    private fun createNewContact() {
        val name = ContactPrefill.field(intent, KEY_NAME).orEmpty()
        val phoneNumber = getPhoneNumberFromIntent(intent) ?: ""
        val email = getEmailFromIntent(intent) ?: ""

        Intent(this, EditContactActivity::class.java).apply {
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
