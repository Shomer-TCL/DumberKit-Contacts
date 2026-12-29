package com.shomer.contacts.activities

import com.shomer.contacts.helpers.MessageKeyTarget
import com.shomer.contacts.App
import com.shomer.contacts.helpers.ListPolicy
import com.shomer.contacts.helpers.ListPreview
import com.shomer.contacts.helpers.listIdentity
import com.shomer.contacts.helpers.ListOrdering
import com.shomer.contacts.helpers.AtomicContactWrites
import com.google.android.material.snackbar.Snackbar
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Icon
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.os.Looper
import android.os.Handler
import android.os.LocaleList
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import androidx.appcompat.widget.PopupMenu
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.GridLayoutManager
import androidx.viewpager.widget.ViewPager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.grantland.widget.AutofitHelper
import org.fossify.commons.databinding.BottomTablayoutItemBinding
import org.fossify.commons.dialogs.ChangeViewTypeDialog
import com.shomer.contacts.dialogs.DpadRadioGroupDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import org.fossify.commons.models.RadioItem
import org.fossify.commons.models.Release
import org.fossify.commons.models.contacts.Contact
import com.shomer.contacts.BuildConfig
import com.shomer.contacts.R
import com.shomer.contacts.dpad.isMenuKey
import com.shomer.contacts.dpad.ReleaseKeyPress
import com.shomer.contacts.dpad.isOk
import com.shomer.contacts.dpad.ContactPress
import com.shomer.contacts.dpad.isFreshContactPress
import com.shomer.contacts.dpad.stepRow
import com.shomer.contacts.dpad.GridTabNavigation
import com.shomer.contacts.dpad.wrapIndex
import com.shomer.contacts.helpers.dpadPopupMenu
import com.shomer.contacts.adapters.ViewPagerAdapter
import com.shomer.contacts.adapters.ContactsAdapter
import com.shomer.contacts.databinding.ActivityMainBinding
import com.shomer.contacts.dialogs.ChangeSortingDialog
import com.shomer.contacts.dialogs.FilterContactSourcesDialog
import com.shomer.contacts.dialogs.DpadLetterDialog
import com.shomer.contacts.extensions.callContact
import com.shomer.contacts.extensions.config
import com.shomer.contacts.extensions.ensureAutomaticBackupScheduled
import com.shomer.contacts.extensions.handleGenericContactClick
import com.shomer.contacts.extensions.sendSmsToContact
import com.shomer.contacts.extensions.tryImportContactsFromFile
import com.shomer.contacts.fragments.FavoritesFragment
import com.shomer.contacts.fragments.GroupsFragment
import com.shomer.contacts.fragments.MyViewPagerFragment
import com.shomer.contacts.helpers.ALL_TABS_MASK
import com.shomer.contacts.helpers.ContactsChanges
import com.shomer.contacts.helpers.ContactListDisplaySettings
import com.shomer.contacts.helpers.RefreshQueue
import com.shomer.contacts.helpers.ProviderLoadDeadline
import com.shomer.contacts.helpers.ContactJumpLetters
import com.shomer.contacts.helpers.ExplicitRowJumpState
import com.shomer.contacts.helpers.ExplicitJumpFocusOwner
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.helpers.focusItem
import com.shomer.contacts.helpers.cancelDpadFocusRetry
import com.shomer.contacts.helpers.SearchResultFocus
import com.shomer.contacts.helpers.focusedAdapterPosition
import com.shomer.contacts.helpers.startContactTabIndex
import com.shomer.contacts.helpers.tabsList
import com.shomer.contacts.theme.ShomerRecolored
import com.shomer.contacts.interfaces.RefreshContactsListener
import java.util.Arrays
import java.util.Locale

class MainActivity : SimpleActivity(), RefreshContactsListener, ShomerRecolored, MessageKeyTarget {
    private var werePermissionsHandled = false
    private var isFirstResume = true
    private val refreshQueue = RefreshQueue()
    private val providerLoad = ProviderLoadDeadline()
    private var providerWarning: Snackbar? = null
    private var focusTopBarOnStart = true

    /** Title of a group just created on the Groups tab, focused once the list is reloaded ("" = just the list). */
    var focusGroupAfterRefresh: Long? = null

    /**
     * After creating or deleting a group: the group list is loaded on its own, a bit after the contacts, so the focus
     * goes to the new group (or back into the list / onto "Create group") only once it's there, not to the top bar.
     */
    fun focusPendingGroup() {
        val id = focusGroupAfterRefresh ?: return
        focusGroupAfterRefresh = null
        val fragment = findViewById<GroupsFragment>(R.id.groups_fragment) ?: return
        val request = focusNavigation
        fragment.post {
            if (request != focusNavigation || getCurrentFragment() !== fragment || !hasWindowFocus()) return@post
            val currentGroups = (fragment.getListView().adapter as? com.shomer.contacts.adapters.GroupsAdapter)?.groups.orEmpty()
            val position = currentGroups.indexOfFirst { it.id == id }
            fragment.focusContent(position)
        }
    }
    private data class ListAnchor(val tab: Int, val contactId: Int? = null, val privateContact: Boolean = false,
        val groupId: Long? = null)
    private var pausedAnchor: ListAnchor? = null

    private fun focusedListAnchor(): ListAnchor? {
        val fragment = getCurrentFragment() ?: return null
        val list = fragment.getListView()
        val position = list.focusedAdapterPosition().takeIf { it >= 0 } ?: return null
        val tab = binding.viewPager.currentItem
        return if (fragment is GroupsFragment) {
            val group = (list.adapter as? com.shomer.contacts.adapters.GroupsAdapter)?.groups?.getOrNull(position)
            group?.id?.let { ListAnchor(tab, groupId = it) }
        } else {
            val contact = (list.adapter as? com.shomer.contacts.adapters.ContactsAdapter)?.contactItems?.getOrNull(position)
            contact?.let { ListAnchor(tab, contactId = it.id, privateContact = it.isPrivate()) }
        }
    }

    private fun positionForAnchor(anchor: ListAnchor): Int {
        if (binding.viewPager.currentItem != anchor.tab) return -1
        return when (val adapter = getCurrentFragment()?.getListView()?.adapter) {
            is com.shomer.contacts.adapters.GroupsAdapter -> adapter.groups.indexOfFirst { it.id == anchor.groupId }
            is com.shomer.contacts.adapters.ContactsAdapter -> adapter.contactItems.indexOfFirst {
                it.id == anchor.contactId && it.isPrivate() == anchor.privateContact
            }
            else -> -1
        }
    }
    private var allowLeavingList = false
    private var focusNavigation = 0L
    private var searchKeyboardGeneration = 0L
    private val searchPress = ContactPress()

    private class ExplicitListJump(
        val list:RecyclerView,
        val state:ExplicitRowJumpState<RecyclerView.Adapter<*>>,
        val focusOwner:ExplicitJumpFocusOwner<View>,
    ) {
        var lease:JumpFocusLease?=null
    }

    // Keep the temporary self-focus lease alive through an owned provider-diff
    // cancellation/retry; restoring a nonfocusable list between retries can
    // push input focus to a different surface before we can finish the jump.
    private class JumpFocusLease(private val list:RecyclerView) {
        private val wasFocusable=list.isFocusable
        private val wasTouchFocusable=list.isFocusableInTouchMode
        private val wasDescendants=list.descendantFocusability
        private val wasPreserving=list.preserveFocusAfterLayout
        private var released=false

        fun acquireSelf(action:()->Unit) {
            check(!released)
            list.preserveFocusAfterLayout=false
            list.isFocusable=true
            list.isFocusableInTouchMode=true
            list.descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
            try { action() } finally { list.descendantFocusability=wasDescendants }
        }

        fun release() {
            if(released) return
            released=true
            list.preserveFocusAfterLayout=wasPreserving
            list.descendantFocusability=wasDescendants
            list.isFocusableInTouchMode=wasTouchFocusable
            list.isFocusable=wasFocusable
        }
    }

    private var explicitListJump:ExplicitListJump?=null

    private fun endExplicitJump(jump:ExplicitListJump,reason:String) {
        if(explicitListJump!==jump) return
        explicitListJump=null
        try { binding.root.cancelDpadFocusRetry() } finally { jump.lease?.release() }
        if(BuildConfig.DEBUG) android.util.Log.d("ContactListTiming","explicit_jump_result=$reason")
    }

    private fun cancelDeferredFocus() {
        focusNavigation++
        val jump=explicitListJump
        if(jump!=null) endExplicitJump(jump,"new_input_or_window") else binding.root.cancelDpadFocusRetry()
    }

    internal fun hasExplicitListJump(list:RecyclerView):Boolean =
        explicitListJump?.let { it.list===list && it.state.canContinue(list.adapter,focusNavigation,
            getCurrentFragment()?.getListView()===list,android.os.SystemClock.elapsedRealtime()) }==true
    private var contactsChanged=false
    private val lists get()=(application as App).contactLists
    private var currentPreview:ListPreview?=null
    private val listEnteredAt=android.os.SystemClock.elapsedRealtime()
    private var loggedFirstRows=false
    private var firstListLayout=false
    private var fragmentsInitialized=false
    private var resumedList=false
    private var requestFull=false
    private var pendingPresentation: (() -> Unit)?=null
    private val listHandler=Handler(Looper.getMainLooper())
    private val refreshWhenDirty=Runnable {
        if(resumedList && werePermissionsHandled && !isDestroyed && !isFinishing) {
            val current=currentPreview
            if(current!=null && current.policy!=ListPolicy.capture(this)) getAllFragments().forEach { it?.clearUnavailable() }
            requestContactRefresh(ALL_TABS_MASK)
        }
    }
    private val dirtyListener:(Boolean)->Unit = { hard ->
        contactsChanged=true
        if(hard) {
            currentPreview=null
            pendingPresentation=null
            getAllFragments().forEach { it?.clearUnavailable() }
        }
        listHandler.removeCallbacks(refreshWhenDirty)
        if(resumedList) listHandler.postDelayed(refreshWhenDirty,100)
    }

    private var storedShowContactThumbnails = false
    private var storedShowPhoneNumbers = false
    private var storedListDisplaySettings = ContactListDisplaySettings(false, false)
    private var storedStartNameWithSurname = false
    private var storedFontSize = 0
    private var storedShowTabs = 0

    private val binding by viewBinding(ActivityMainBinding::inflate)

    private val isSearchOpen get() = binding.mainSearchBar.visibility == View.VISIBLE
    private val toolbarButtons get() = listOf(binding.mainLetters, binding.mainSearch, binding.mainMore)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lists.subscribe(dirtyListener)
        setContentView(binding.root)
        appLaunched(BuildConfig.APPLICATION_ID)
        setupToolbar()
        keepFocusInList()
        // a margin, not padding: the tabs have a fixed height, padding squeezed them under the navigation bar
        setupEdgeToEdge(
            padTopSystem = listOf(binding.mainTopBar),
            moveBottomSystem = listOf(binding.mainTabsHolder),
        )
        storeStateVariables()
        setupTabs()
        checkContactPermissions()
        checkWhatsNewDialog()
        ensureAutomaticBackupScheduled()
    }

    private fun checkContactPermissions() {
        handlePermission(PERMISSION_READ_CONTACTS) {
            if (it) {
                handlePermission(PERMISSION_WRITE_CONTACTS) {
                    handlePermission(PERMISSION_GET_ACCOUNTS) { werePermissionsHandled=true; initFragments() }
                }
            } else {
                // App-private store remains available without Android contacts permission.
                werePermissionsHandled=true
                initFragments()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumedList=true
        val policy=ListPolicy.capture(this)
        if(currentPreview?.policy?.let { it!=policy }==true) {
            getAllFragments().forEach { it?.clearUnavailable() }
            contactsChanged=true
        }
        if (storedShowTabs != config.showTabs) {
            config.lastUsedViewPagerPage = 0
            // first the new list, then the end of this one: it stays in this task and part of this visit (OneCopy)
            startActivity(intent)
            finish()
            return
        }

        if (storedShowPhoneNumbers != config.showPhoneNumbers) {
            // Row layouts are constructed with this setting. Reload this screen, not the app process.
            storedShowPhoneNumbers = config.showPhoneNumbers
            recreate()
            return
        }

        val configShowContactThumbnails = config.showContactThumbnails
        if (storedShowContactThumbnails != configShowContactThumbnails) {
            getAllFragments().forEach {
                it?.showContactThumbnailsChanged(configShowContactThumbnails)
            }
        }

        updateColors()

        val configStartNameWithSurname = config.startNameWithSurname
        if (storedStartNameWithSurname != configStartNameWithSurname) {
            findViewById<MyViewPagerFragment<*>>(R.id.contacts_fragment)?.startNameWithSurnameChanged(configStartNameWithSurname)
            findViewById<MyViewPagerFragment<*>>(R.id.favorites_fragment)?.startNameWithSurnameChanged(configStartNameWithSurname)
        }

        val configFontSize = config.fontSize
        if (storedFontSize != configFontSize) {
            getAllFragments().forEach {
                it?.fontSizeChanged()
            }
        }

        val listSettings = getContactListDisplaySettings()
        val listSettingChange = listSettings.changeFrom(storedListDisplaySettings)
        storedListDisplaySettings = listSettings
        if (werePermissionsHandled && !isFirstResume) {
            if (binding.viewPager.adapter == null) {
                initFragments()
            } else {
                if (listSettingChange.rebindNumbers) {
                    getAllFragments().forEach { it?.numberFormattingChanged() }
                }
                if (contactsChanged || ContactsChanges.pending || listSettingChange.reloadRows) {
                    // Read a fresh provider snapshot when the filter changed, even without contact edits.
                    refreshContacts(ALL_TABS_MASK)
                }
            }
        }

        isFirstResume = false
        checkShortcuts()
    }

    override fun onPause() {
        resumedList=false
        lists.retainOnLeave(currentPreview)
        listHandler.removeCallbacks(refreshWhenDirty)
        cancelDeferredFocus()
        searchPress.disarm()
        searchKeyboardGeneration++
        super.onPause()
        storeStateVariables()
        config.lastUsedViewPagerPage = binding.viewPager.currentItem
        pausedAnchor = focusedListAnchor()
    }

    override fun onDestroy() {
        if(explicitListJump!=null) cancelDeferredFocus()
        listHandler.removeCallbacks(refreshWhenDirty)
        lists.unsubscribe(dirtyListener)
        pendingPresentation=null
        providerLoad.cancel()
        refreshQueue.close()
        providerWarning?.dismiss()
        providerWarning=null
        // Room is application-owned; its private-store invalidation observer survives a warm visit.
        super.onDestroy()
    }

    override fun onBackPressedCompat(): Boolean {
        if (isSearchOpen) {
            closeSearch()
            return true
        }

        // anywhere else than on the first contact, Back first jumps there, only then it leaves the app
        val list = getCurrentFragment()?.getListView()
        if (list != null && list.focusedAdapterPosition() != 0 && (list.adapter?.itemCount ?: 0) > 0) {
            focusFirstContact(list)
            return true
        }
        return false
    }

    private fun focusFirstContact(list: RecyclerView) = focusContactAt(list, 0, first=true)

    /** A deliberate far jump needs a single owner: do not let stable-ID RecyclerView
     * recovery or a queued passive refresh pull the viewport back to the old row. */
    private fun focusContactAt(list: RecyclerView, position: Int, first:Boolean=false) {
        val adapter=list.adapter ?: return
        if (list !== getCurrentFragment()?.getListView() || position !in 0 until adapter.itemCount) return
        val itemId=if(adapter.hasStableIds()) adapter.getItemId(position).takeIf { it!=RecyclerView.NO_ID } else null
        if(!first && itemId==null) return
        cancelDeferredFocus()
        val focused=currentFocus
        val jump=ExplicitListJump(list,ExplicitRowJumpState<RecyclerView.Adapter<*>>(
            adapter,focusNavigation,first,itemId,android.os.SystemClock.elapsedRealtime()),
            ExplicitJumpFocusOwner(focused,list.hasWindowFocus(),focusWithinList(list,focused)))
        explicitListJump=jump
        if(BuildConfig.DEBUG) android.util.Log.d("ContactListTiming","explicit_jump_start")
        driveExplicitJump(jump)
    }

    private fun focusWithinList(list:RecyclerView,focus:View?):Boolean =
        focus===list || (focus!=null && list.findContainingItemView(focus)!=null)

    private fun driveExplicitJump(jump:ExplicitListJump) {
        val list=jump.list
        if(explicitListJump!==jump) return
        fun drop(reason:String)=endExplicitJump(jump,reason)
        fun retry() { listHandler.postDelayed({ driveExplicitJump(jump) },60) }
        if(!resumedList || isFinishing || isDestroyed || !list.isAttachedToWindow || !hasExplicitListJump(list)) {
            drop("expired_or_detached"); return
        }
        if(!jump.state.acceptWindow(list.hasWindowFocus())) { drop("window_changed"); return }
        // A hidden underlying list can still report a focused child while a
        // letter dialog owns the actual window. Do not acquire it until return.
        if(!list.hasWindowFocus()) { retry(); return }
        if(!jump.focusOwner.observe(currentFocus,focusWithinList(list,currentFocus))) { drop("focus_left_list"); return }
        val adapter=list.adapter ?: run { drop("adapter_missing"); return }
        // Main publishes its model before the background adapter diff is applied.
        // Wait for the matching rows instead of focusing an obsolete position.
        fun rowsPending()=(adapter as? ContactsAdapter)?.hasPendingPreparedRows()==true
        if(!currentListUsable() || rowsPending()) { retry(); return }
        val position=jump.state.target(adapter.itemCount,adapter::getItemId)
        if(position<0 || !jump.state.claimAttempt()) { drop("target_or_retry_unavailable"); return }

        val lease=jump.lease ?: JumpFocusLease(list).also { jump.lease=it }
        var finished=false
        fun finish() {
            if(finished) return
            finished=true
            if(explicitListJump!==jump) return
            if(!hasExplicitListJump(list) || !jump.state.acceptWindow(list.hasWindowFocus())) { drop("owner_changed"); return }
            val focus=currentFocus
            if(!jump.focusOwner.observe(focus,focusWithinList(list,focus))) { drop("focus_left_list"); return }
            val exact=jump.state.target(adapter.itemCount,adapter::getItemId)
            if(!rowsPending() && currentListUsable() && exact>=0 && list.focusedAdapterPosition()==exact) {
                drop("focused"); return
            }
            // A refresh can cancel the underlying adapter retry. Keep the
            // original lease, not a new lease based on the temporary flags.
            retry()
        }

        try {
            lease.acquireSelf { moveFocusOutOfList { list.requestFocusFromTouch() } }
            if(explicitListJump!==jump) return
            if(list.findFocus()!==list) { finish(); return }
            if(!list.focusItem(position,waitForLayout=true,scroll={
                    (layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(it,0) ?: scrollToPosition(it)
                },onFinished=::finish)) finish()
        } catch(_:RuntimeException) {
            drop("focus_request_failed")
        }
    }

    /** The "Ab" button: pick a letter, the list jumps to the first contact starting with it. */
    private fun showLetterDialog() {
        val list = getCurrentFragment()?.getListView() ?: return
        val contacts = (list.adapter as? com.shomer.contacts.adapters.ContactsAdapter)?.contactItems ?: return
        val firstPositions = LinkedHashMap<String, Int>()
        contacts.forEachIndexed { index, contact -> firstPositions.putIfAbsent(letterOf(contact), index) }
        if (firstPositions.isEmpty()) {
            return
        }

        DpadLetterDialog(this, firstPositions.keys, getFocusedContact()?.let { letterOf(it) }) { letter ->
            if (list === getCurrentFragment()?.getListView()) {
                val current = (list.adapter as? com.shomer.contacts.adapters.ContactsAdapter)?.contactItems
                current?.indexOfFirst { letterOf(it) == letter }?.takeIf { it >= 0 }?.let { focusContactAt(list, it) }
            }
        }
    }

    private fun letterOf(contact: Contact): String = ContactJumpLetters.group(contact.getFirstLetter())

    /**
     * The neighbouring tabs stay laid out next to the visible one, so up/down could move the focus into their lists,
     * where it can't be seen; only the visible tab takes the focus.
     */
    private fun updateTabFocusability() {
        val current = getCurrentFragment()
        getAllFragments().forEach {
            it?.descendantFocusability = if (it == current) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
    }

    /** Groups have no contacts to jump between. */
    private fun updateLettersButton() {
        binding.mainLetters.beVisibleIf(getCurrentFragment() !is GroupsFragment)
    }

    private fun refreshMenuItems(menu: Menu) {
        val currentFragment = getCurrentFragment()
        menu.apply {
            findItem(R.id.create_new).setTitle(
                when (currentFragment) {
                    is GroupsFragment -> R.string.create_new_group
                    is FavoritesFragment -> org.fossify.commons.R.string.add_favorites
                    else -> org.fossify.commons.R.string.create_new_contact
                }
            )
            findItem(R.id.sort).isVisible = currentFragment != findViewById(R.id.groups_fragment)
            findItem(R.id.filter).isVisible = currentFragment != findViewById(R.id.groups_fragment)
            findItem(R.id.dialpad).isVisible = true
            findItem(R.id.change_view_type).isVisible = currentFragment == findViewById(R.id.favorites_fragment)
            findItem(R.id.column_count).isVisible = currentFragment == findViewById(R.id.favorites_fragment) && config.viewType == VIEW_TYPE_GRID
            findItem(R.id.more_apps_from_us).isVisible = false
        }
    }

    private fun setupToolbar() {
        toolbarButtons.forEach { it.applyDpadFocusHighlight() }
        binding.mainSearchClose.applyDpadFocusHighlight()

        binding.mainSearch.setOnClickListener { openSearch() }
        binding.mainLetters.setOnClickListener { showLetterDialog() }
        binding.mainMore.setOnClickListener { showMoreMenu() }
        binding.mainSearchClose.setOnClickListener { closeSearch() }

        // Traditional T9 and similar keyboards: "visible password" disables predictive mode, so names are typed
        // letter by letter (ABC), and the locale hint switches to English just for this field
        binding.mainSearchInput.imeHintLocales = LocaleList(Locale.ENGLISH)

        binding.mainSearchInput.doAfterTextChanged { text ->
            if (isSearchOpen) {
                cancelDeferredFocus()
                getCurrentFragment()?.onSearchQueryChanged(text?.toString() ?: "")
            }
        }
    }

    /**
     * Commons' hideKeyboard() clears the focus before opening a contact, calling etc., which throws the D-pad focus
     * to the toolbar. Put it back on the contact unless we moved it away on purpose.
     */
    private fun keepFocusInList() {
        var lastListPosition = -1
        binding.root.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus ->
            val list = getCurrentFragment()?.getListView() ?: return@addOnGlobalFocusChangeListener
            val item = newFocus?.let { list.findContainingItemView(it) }
            // back to normal once a row or the top bar has the focus again (see holdFocusInEmptyTab)
            if (newFocus != null && newFocus != binding.viewPager && pagerFocusableBeforeHold != null) {
                binding.viewPager.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                binding.viewPager.isFocusable = pagerFocusableBeforeHold == true
                pagerFocusableBeforeHold = null
            }
            val jump=explicitListJump
            if(jump!=null && hasExplicitListJump(list)) {
                lastListPosition=item?.let(list::getChildAdapterPosition) ?: -1
                val inside=focusWithinList(list,newFocus)
                // Self-focus acquisition may transiently move focus as part
                // of its own deliberate request. Actual external focus
                // changes before/after acquisition belong to the new owner.
                if(list.hasWindowFocus() && (inside || !allowLeavingList) && !jump.focusOwner.observe(newFocus,inside))
                    endExplicitJump(jump,"focus_left_list")
                return@addOnGlobalFocusChangeListener
            }
            when {
                item != null -> lastListPosition = list.getChildAdapterPosition(item)
                allowLeavingList || newFocus == null || newFocus.isInside(binding.viewPager) -> lastListPosition = -1
                lastListPosition >= 0 -> {
                    // move it back right away, before the next frame, so the toolbar doesn't flash as focused
                    val position = lastListPosition
                    val item = list.findViewHolderForAdapterPosition(position)?.itemView
                    if (item != null) {
                        item.requestFocus()
                    } else {
                        val request = focusNavigation
                        list.post {
                            if (request == focusNavigation && getCurrentFragment()?.getListView() === list &&
                                currentFocus === newFocus && list.hasWindowFocus()) list.focusItem(position)
                        }
                    }
                }
            }
        }
    }

    private fun moveFocusOutOfList(action: () -> Unit) {
        allowLeavingList = true
        try {
            action()
        } finally {
            allowLeavingList = false
        }
    }

    private fun updateColors() {
        val properPrimaryColor = getProperPrimaryColor()
        binding.mainTabsHolder.background = ColorDrawable(getProperBackgroundColor())
        binding.mainTabsHolder.setSelectedTabIndicatorColor(properPrimaryColor)
        getAllFragments().forEach {
            it?.setupColors(getProperTextColor(), properPrimaryColor)
        }

        updateToolbarColors()
        setupTabColors()
    }

    /** The phone went from light to dark or back: the list stays where it is, only the colors change. */
    override fun onShomerLookChanged() = updateColors()

    private fun updateToolbarColors() {
        val textColor = getProperTextColor()
        val barColor = getProperBackgroundColor()
        binding.mainTopBar.setBackgroundColor(barColor)
        binding.mainTitle.setTextColor(textColor)
        binding.mainSearchInput.setTextColor(textColor)
        binding.mainSearchInput.setHintTextColor(textColor.adjustAlpha(0.5f))
        (toolbarButtons + binding.mainSearchClose).forEach { it.applyColorFilter(textColor) }
        window.statusBarColor = barColor
    }

    private fun showMoreMenu() {
        this.dpadPopupMenu(binding.mainMore).apply {
            inflate(R.menu.menu)
            menu.add(0, R.id.dpad_retry_contacts, 1, R.string.contacts_retry_load)
            refreshMenuItems(menu)
            setOnMenuItemClickListener { onMenuItemClicked(it) }
            show()
        }
    }

    private fun onMenuItemClicked(menuItem: MenuItem): Boolean {
        when (menuItem.itemId) {
            R.id.sort -> showSortingDialog(showCustomSorting = getCurrentFragment() is FavoritesFragment)
            R.id.filter -> showFilterDialog()
            R.id.dialpad -> launchDialpad()
            R.id.change_view_type -> changeViewType()
            R.id.column_count -> changeColumnCount()
            R.id.create_new -> getCurrentFragment()?.fabClicked()
            R.id.settings -> launchSettings()
            R.id.dpad_retry_contacts -> refreshContacts(ALL_TABS_MASK)
            else -> return false
        }
        return true
    }

    private fun openSearch(firstDigit: Char? = null) {
        cancelDeferredFocus()
        val keyboardRequest = ++searchKeyboardGeneration
        if (!isSearchOpen) {
            getAllFragments().forEach { it?.finishActMode() }
            binding.mainToolbar.beGone()
            binding.mainSearchBar.beVisible()
        }

        binding.mainSearchInput.apply {
            // T9 search (a digit pressed on the list): the field takes digits only, so the keypad keeps typing digits
            // and they match names (2 = abc...) and phone numbers; the search button keeps the letter keyboard
            inputType = if (firstDigit != null) {
                InputType.TYPE_CLASS_PHONE
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            setText(firstDigit?.toString() ?: "")
            setSelection(text.length)
            moveFocusOutOfList { requestFocus() }
            if (firstDigit == null) {
                showSearchKeyboard(this, keyboardRequest)
            }
        }
        getCurrentFragment()?.onSearchQueryChanged(firstDigit?.toString() ?: "")
    }

    /** Connects the phone's keyboard (e.g. Traditional T9) right away, so it's active before the first key press. */
    private fun showSearchKeyboard(input: EditText, request: Long, attemptsLeft: Int = 10) {
        input.postDelayed({
            if (request != searchKeyboardGeneration || !isSearchOpen || isDestroyed || isFinishing || !input.isFocused) {
                return@postDelayed
            }

            val inputMethodManager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            if (!input.hasWindowFocus() || !inputMethodManager.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)) {
                if (attemptsLeft > 0) {
                    showSearchKeyboard(input, request, attemptsLeft - 1)
                }
            }
        }, 50)
    }

    private fun closeSearch() {
        if (!isSearchOpen) {
            return
        }

        cancelDeferredFocus()
        searchKeyboardGeneration++
        searchPress.disarm()
        hideKeyboard()
        binding.mainSearchBar.beGone()
        binding.mainSearchInput.setText("")
        binding.mainToolbar.beVisible()
        getAllFragments().forEach { it?.onSearchClosed() }
        val request = focusNavigation
        binding.root.post {
            if (request != focusNavigation || isSearchOpen || !hasWindowFocus()) return@post
            if (!focusCurrentList()) {
                binding.mainSearch.requestFocus()
            }
        }
    }

    private fun getCurrentQuery() = if (isSearchOpen) binding.mainSearchInput.text.toString() else ""

    /** Moves focus into the list of the visible tab, keeping [position] if given. */
    private fun focusCurrentList(position: Int = -1): Boolean {
        val fragment = getCurrentFragment() ?: return false
        if (isSearchOpen && currentFocus === binding.mainSearchInput) {
            val request = focusNavigation
            if (fragment.whenSearchReady {
                    if (SearchResultFocus.isCurrent(request, focusNavigation, isSearchOpen,
                            currentFocus === binding.mainSearchInput, getCurrentFragment() === fragment,
                            hasWindowFocus())) {
                        fragment.focusContent(position)
                    }
                }) return true
            // Empty search results aren't an empty tab: keep the input ready
            // to refine the query instead of moving focus to the pager.
            fragment.focusContent(position)
            return true
        }
        return fragment.focusContent(position)
    }

    /**
     * An empty tab (no favorites, no groups) has nothing to focus: the pager holds the focus, without a frame, so
     * ← / → still switch the tabs and ↑ goes to the top bar. On the top bar the arrows would only move between its
     * buttons.
     */
    private var pagerFocusableBeforeHold: Boolean? = null

    private fun holdFocusInEmptyTab() {
        if (pagerFocusableBeforeHold == null) {
            pagerFocusableBeforeHold = binding.viewPager.isFocusable
        }
        binding.viewPager.isFocusable = true
        binding.viewPager.defaultFocusHighlightEnabled = false
        binding.viewPager.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        binding.viewPager.requestFocus()
    }

    private fun focusTopBar() = moveFocusOutOfList {
        if (isSearchOpen) {
            binding.mainSearchInput.requestFocus()
        } else {
            topBarStart().requestFocus()
        }
    }

    /** The first top bar button: "Ab", or the search where there's nothing to jump between (Groups). */
    private fun topBarStart() = if (binding.mainLetters.visibility == View.VISIBLE) binding.mainLetters else binding.mainSearch

    private var pagerFocusableBeforeSwitch: Boolean? = null
    private var tabSwitchGeneration = 0L

    private fun switchTab(delta: Int): Boolean {
        // Wrap between the first and last logical tabs in either direction.
        val count = binding.viewPager.adapter?.count ?: 0
        if (count < 2) {
            return true
        }
        cancelDeferredFocus()
        val target = wrapIndex(binding.viewPager.currentItem, count, delta)

        // the focused row of the tab being left can't keep the focus, it would land on the top bar ("Ab" flashes);
        // the pager itself holds it until the new tab is shown
        val pager = binding.viewPager
        if (pagerFocusableBeforeSwitch == null) {
            pagerFocusableBeforeSwitch = pagerFocusableBeforeHold ?: pager.isFocusable
        }
        val tabSwitch = ++tabSwitchGeneration
        pager.isFocusable = true
        pager.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        pager.requestFocus()

        // each tab starts on its first item, not where it was left: scroll it up while it's still out of sight, so
        // it doesn't jump around once shown
        getFragmentAt(target)?.getListView()?.scrollToPosition(0)
        pager.setCurrentItem(target, false)
        val request = focusNavigation
        pager.post {
            // Always release the temporary pager anchor, but don't focus an old tab.
            if (tabSwitch != tabSwitchGeneration) return@post
            pager.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            pager.isFocusable = pagerFocusableBeforeSwitch == true
            pagerFocusableBeforeSwitch = null
            pagerFocusableBeforeHold = null
            if (pager.currentItem != target || request != focusNavigation || !hasWindowFocus()) return@post
            if (!focusCurrentList(0)) {
                holdFocusInEmptyTab()
            }
        }
        return true
    }

    private fun getFocusedContact(): Contact? {
        val fragment = getCurrentFragment() ?: return null
        if (fragment is GroupsFragment) {
            return null
        }

        val list = fragment.getListView()
        val position = list.focusedAdapterPosition()
        return (list.adapter as? com.shomer.contacts.adapters.ContactsAdapter)?.contactItems?.getOrNull(position)
    }

    private fun View.isInside(parent: View): Boolean {
        var current: View? = this
        while (current != null) {
            if (current == parent) {
                return true
            }
            current = current.parent as? View
        }
        return false
    }

    private val menuKeyPress = ReleaseKeyPress()
    private val lettersKeyPress = ReleaseKeyPress()
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            menuKeyPress.cancel()
            lettersKeyPress.cancel()
            searchPress.disarm()
            searchKeyboardGeneration++
            // A letter-dialog callback may be issued before its window has
            // regained focus; invalidate only an actually acquired jump.
            val jump=explicitListJump
            if(jump==null) focusNavigation++ else if(!jump.state.acceptWindow(false)) cancelDeferredFocus()
        }
    }

    override fun dispatchTouchEvent(event:MotionEvent):Boolean {
        if(event.actionMasked==MotionEvent.ACTION_DOWN && explicitListJump!=null) cancelDeferredFocus()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val fresh = isFreshContactPress(event.action, event.repeatCount, event.isCanceled)
        if (fresh) cancelDeferredFocus()
        val press = ContactPress.Identity(event.keyCode, event.downTime, event.deviceId)
        if (isOk(event.keyCode)) {
            if (event.action == KeyEvent.ACTION_UP) {
                when (searchPress.release(press, event.isCanceled, currentFocus === binding.mainSearchInput)) {
                    ContactPress.End.CONFIRM -> {
                        searchKeyboardGeneration++
                        hideKeyboardKeepingFocus()
                        focusCurrentList(0)
                        return true
                    }
                    ContactPress.End.CONSUMED -> return true
                    ContactPress.End.IGNORE -> Unit
                }
            } else if (searchPress.consumes(press)) {
                return true
            } else if (fresh && currentFocus === binding.mainSearchInput) {
                searchPress.begin(press)
                return true
            }
        } else if (fresh) {
            searchPress.disarm()
        }

        // open the popup and the letter grid on key up, otherwise the new window receives the key up and stops
        // reacting to keys
        if (isMenuKey(event.keyCode)) {
            if (menuKeyPress.handle(event)) {
                showMoreMenu()
            }
            return true
        }

        if (event.keyCode == KeyEvent.KEYCODE_STAR) {
            val canJump = currentFocus !is EditText && getCurrentFragment() !is GroupsFragment
            if (lettersKeyPress.handle(event, canJump)) showLetterDialog()
            if (canJump) return true
        }

        if (event.action == KeyEvent.ACTION_DOWN && handleKeyDown(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleKeyDown(event: KeyEvent): Boolean {
        val focused = currentFocus
        val inEditText = focused is EditText
        val list = getCurrentFragment()?.getListView()
        val inList = focused != null && list != null && list.findContainingItemView(focused) != null
        val inPager = focused != null && focused.isInside(binding.viewPager)
        val inTopBar = focused != null && (focused in toolbarButtons || focused == binding.mainSearchClose || focused == binding.mainSearchInput)

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!inPager) {
                    return false
                }

                val grid = list?.layoutManager as? GridLayoutManager
                if (inList && grid != null && grid.spanCount > 1) {
                    val direction = GridTabNavigation.horizontalStep(
                        position = list.focusedAdapterPosition(),
                        itemCount = list.adapter?.itemCount ?: 0,
                        spanCount = grid.spanCount,
                        left = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT,
                        rtl = list.layoutDirection == View.LAYOUT_DIRECTION_RTL,
                    )
                    if (direction == GridTabNavigation.Step.UNKNOWN_POSITION) return true
                    if (direction == GridTabNavigation.Step.WITHIN_ROW) return false
                }

                // Only a fresh, uncancelled press can switch tabs.
                if (!isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) {
                    return true
                }
                return switchTab(GridTabNavigation.indexDelta(
                    left = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT,
                    rtl = binding.mainTabsHolder.layoutDirection == View.LAYOUT_DIRECTION_RTL,
                ))
            }

            KeyEvent.KEYCODE_DPAD_UP -> {
                if (inTopBar) {
                    return true
                }

                if (inList) {
                    val position = list!!.focusedAdapterPosition()
                    val span = (list.layoutManager as? GridLayoutManager)?.spanCount ?: 1
                    if (position in 0 until span) {
                        focusTopBar()
                        return true
                    }
                    return list.stepRow(-1)
                } else if (inPager) {
                    focusTopBar()
                    return true
                }
                return false
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (inTopBar) {
                    if (!focusCurrentList()) {
                        holdFocusInEmptyTab()
                    }
                    return true
                }

                // the empty tab got its first contact meanwhile
                if (focused == binding.viewPager) {
                    focusCurrentList(0)
                    return true
                }
                return inList && list!!.stepRow(1)
            }

            KeyEvent.KEYCODE_SEARCH -> {
                if (isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) openSearch()
                return true
            }

            // T9 search: a digit on the contact list opens the search with that digit, no search button needed.
            // Digits had no shortcut here (* = letters, # = SMS, Call = call), so nothing else changes.
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                if (inEditText || isSearchOpen || getCurrentFragment() is GroupsFragment || !(inList || inPager || inTopBar)) {
                    return false
                }
                if (isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) {
                    openSearch('0' + (event.keyCode - KeyEvent.KEYCODE_0))
                }
                return true
            }

            KeyEvent.KEYCODE_CALL -> {
                val contact = getFocusedContact() ?: return false
                if (isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) withCurrentContacts(listOf(contact)) { callContact(it.single()) }
                return true
            }

            KeyEvent.KEYCODE_POUND -> {
                if (inEditText) {
                    return false
                }
                val contact = getFocusedContact() ?: return false
                if (isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) {
                    list ?: return false
                    messageContact(contact)
                }
                return true
            }
        }

        return false
    }

    private fun messageContact(contact: Contact) {
        val shown = getCurrentFragment()?.getListView() ?: return
        val owns={ shown === getCurrentFragment()?.getListView() &&
            (shown.adapter as? com.shomer.contacts.adapters.ContactsAdapter)?.contactItems?.any { it === contact } == true && currentListUsable() }
        withCurrentContacts(listOf(contact),owns) { rows -> sendSmsToContact(rows.single(),owns) }
    }

    /** The Messages key: a message to the contact the green key would call. */
    override fun onMessageKey(): Boolean {
        messageContact(getFocusedContact() ?: return false)
        return true
    }

    private fun changeViewType() {
        ChangeViewTypeDialog(this) {
            findViewById<FavoritesFragment>(R.id.favorites_fragment)?.updateFavouritesAdapter()
        }
    }

    private fun changeColumnCount() {
        val items = ArrayList<RadioItem>()
        for (i in 1..CONTACTS_GRID_MAX_COLUMNS_COUNT) {
            items.add(RadioItem(i, resources.getQuantityString(org.fossify.commons.R.plurals.column_counts, i, i)))
        }

        val currentColumnCount = config.contactsGridColumnCount
        DpadRadioGroupDialog(this, items, currentColumnCount) {
            val newColumnCount = it as Int
            if (currentColumnCount != newColumnCount) {
                config.contactsGridColumnCount = newColumnCount
                findViewById<FavoritesFragment>(R.id.favorites_fragment)?.columnCountChanged()
            }
        }
    }

    private fun getContactListDisplaySettings() = config.let {
        ContactListDisplaySettings(it.showOnlyContactsWithNumbers, it.formatPhoneNumbers)
    }

    private fun storeStateVariables() {
        storedListDisplaySettings = getContactListDisplaySettings()
        config.apply {
            storedShowContactThumbnails = showContactThumbnails
            storedShowPhoneNumbers = showPhoneNumbers
            storedStartNameWithSurname = startNameWithSurname
            storedShowTabs = showTabs
            storedFontSize = fontSize
        }
    }

    @SuppressLint("NewApi")
    private fun checkShortcuts() {
        val appIconColor = config.appIconColor
        if (isNougatMR1Plus() && config.lastHandledShortcutColor != appIconColor) {
            val createNewContact = getCreateNewContactShortcut(appIconColor)

            try {
                shortcutManager.dynamicShortcuts = Arrays.asList(createNewContact)
                config.lastHandledShortcutColor = appIconColor
            } catch (ignored: Exception) {
            }
        }
    }

    @SuppressLint("NewApi")
    private fun getCreateNewContactShortcut(appIconColor: Int): ShortcutInfo {
        val newEvent = getString(org.fossify.commons.R.string.create_new_contact)
        val drawable = resources.getDrawable(org.fossify.commons.R.drawable.shortcut_plus)
        (drawable as LayerDrawable).findDrawableByLayerId(org.fossify.commons.R.id.shortcut_plus_background).applyColorFilter(appIconColor)
        val bmp = drawable.convertToBitmap()

        val intent = Intent(this, EditContactActivity::class.java)
        intent.action = Intent.ACTION_VIEW
        return ShortcutInfo.Builder(this, "create_new_contact")
            .setShortLabel(newEvent)
            .setLongLabel(newEvent)
            .setIcon(Icon.createWithBitmap(bmp))
            .setIntent(intent)
            .build()
    }

    private fun getCurrentFragment(): MyViewPagerFragment<*>? = getFragmentAt(binding.viewPager.currentItem)

    private fun getFragmentAt(index: Int): MyViewPagerFragment<*>? {
        val showTabs = config.showTabs
        val fragments = arrayListOf<MyViewPagerFragment<*>>()
        if (showTabs and TAB_CONTACTS != 0) {
            fragments.add(findViewById(R.id.contacts_fragment))
        }

        if (showTabs and TAB_FAVORITES != 0) {
            fragments.add(findViewById(R.id.favorites_fragment))
        }

        if (showTabs and TAB_GROUPS != 0) {
            fragments.add(findViewById(R.id.groups_fragment))
        }

        return fragments.getOrNull(index)
    }

    private fun setupTabColors() {
        val activeView = binding.mainTabsHolder.getTabAt(binding.viewPager.currentItem)?.customView
        updateBottomTabItemColors(activeView, true, getSelectedTabDrawableIds()[binding.viewPager.currentItem])

        getInactiveTabIndexes(binding.viewPager.currentItem).forEach { index ->
            val inactiveView = binding.mainTabsHolder.getTabAt(index)?.customView
            updateBottomTabItemColors(inactiveView, false, getDeselectedTabDrawableIds()[index])
        }

        val bottomBarColor = getBottomNavigationBackgroundColor()
        binding.mainTabsHolder.setBackgroundColor(bottomBarColor)
    }

    private fun getInactiveTabIndexes(activeIndex: Int) = (0 until binding.mainTabsHolder.tabCount).filter { it != activeIndex }

    private fun getSelectedTabDrawableIds(): ArrayList<Int> {
        val showTabs = config.showTabs
        val icons = ArrayList<Int>()

        if (showTabs and TAB_CONTACTS != 0) {
            icons.add(org.fossify.commons.R.drawable.ic_person_vector)
        }

        if (showTabs and TAB_FAVORITES != 0) {
            icons.add(org.fossify.commons.R.drawable.ic_star_vector)
        }

        if (showTabs and TAB_GROUPS != 0) {
            icons.add(org.fossify.commons.R.drawable.ic_people_vector)
        }

        return icons
    }

    private fun getDeselectedTabDrawableIds(): ArrayList<Int> {
        val showTabs = config.showTabs
        val icons = ArrayList<Int>()

        if (showTabs and TAB_CONTACTS != 0) {
            icons.add(org.fossify.commons.R.drawable.ic_person_outline_vector)
        }

        if (showTabs and TAB_FAVORITES != 0) {
            icons.add(org.fossify.commons.R.drawable.ic_star_outline_vector)
        }

        if (showTabs and TAB_GROUPS != 0) {
            icons.add(org.fossify.commons.R.drawable.ic_people_outline_vector)
        }

        return icons
    }

    private fun initFragments() {
        if(fragmentsInitialized || isFinishing || isDestroyed) return
        fragmentsInitialized=true
        binding.viewPager.offscreenPageLimit = tabsList.size - 1
        binding.viewPager.addOnPageChangeListener(object : ViewPager.OnPageChangeListener {
            override fun onPageScrollStateChanged(state: Int) {}

            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {}

            override fun onPageSelected(position: Int) {
                binding.mainTabsHolder.getTabAt(position)?.select()
                updateLettersButton()
                updateTabFocusability()
                if (isSearchOpen && binding.viewPager.isLaidOut) {
                    getCurrentFragment()?.onSearchQueryChanged(getCurrentQuery())
                }
                getAllFragments().forEach {
                    it?.finishActMode()
                }
            }
        })

        binding.viewPager.adapter = ViewPagerAdapter(this,tabsList,config.showTabs)
        binding.viewPager.currentItem=getDefaultTab()
        binding.viewPager.onGlobalLayout {
            firstListLayout=true
            getAllFragments().forEach { it?.clearUnavailable() }
            pendingPresentation?.let { pendingPresentation=null; it() }
            updateLettersButton()
            updateTabFocusability()
        }
        requestContactRefresh(ALL_TABS_MASK)
        handleExternalIntent()
    }

    private fun handleExternalIntent() {
        val incoming = intent ?: return
        val uri = try {
            when (incoming.action) {
                Intent.ACTION_VIEW -> incoming.data
                Intent.ACTION_SEND -> incoming.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri
                else -> return
            }
        } catch (_: RuntimeException) {
            null
        }
        incoming.action = null

        if (uri != null) {
            tryImportContactsFromFile(uri, requireUriGrant = true) { success ->
                if (success) {
                    runOnUiThread {
                        refreshContacts(ALL_TABS_MASK)
                    }
                }
            }
        }
    }

    private fun setupTabs() {
        // a horizontal scroll view makes itself focusable whatever the layout says
        binding.mainTabsHolder.isFocusable = false
        binding.mainTabsHolder.isFocusableInTouchMode = false
        binding.mainTabsHolder.removeAllTabs()
        tabsList.forEachIndexed { index, value ->
            if (config.showTabs and value != 0) {
                binding.mainTabsHolder.newTab().setCustomView(org.fossify.commons.R.layout.bottom_tablayout_item).apply tab@{
                    customView?.let {
                        BottomTablayoutItemBinding.bind(it)
                    }?.apply {
                        tabItemIcon.setImageDrawable(getTabIcon(index))
                        tabItemLabel.text = getTabLabel(index)
                        AutofitHelper.create(tabItemLabel)

                        // icons only, to leave more room for contacts on small screens
                        tabItemLabel.beGone()
                        tabItemIcon.contentDescription = getTabLabel(index)
                        val iconSize = resources.getDimensionPixelSize(R.dimen.dpad_tab_icon_size)
                        tabItemIcon.layoutParams = tabItemIcon.layoutParams.apply {
                            width = iconSize
                            height = iconSize
                        }
                        (tabItemHolder.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = 0
                        binding.mainTabsHolder.addTab(this@tab)
                        // tabs switch with left/right, they are never a D-pad stop themselves
                        view.isFocusable = false
                        view.isFocusableInTouchMode = false
                    }
                }
            }
        }

        binding.mainTabsHolder.onTabSelectionChanged(
            tabUnselectedAction = {
                updateBottomTabItemColors(it.customView, false, getDeselectedTabDrawableIds()[it.position])
            },
            tabSelectedAction = {
                binding.viewPager.currentItem = it.position
                if (isSearchOpen) {
                    getCurrentFragment()?.onSearchQueryChanged(getCurrentQuery())
                }
                updateBottomTabItemColors(it.customView, true, getSelectedTabDrawableIds()[it.position])
            }
        )

        binding.mainTabsHolder.beGoneIf(binding.mainTabsHolder.tabCount == 1)
    }

    private fun showSortingDialog(showCustomSorting: Boolean) {
        ChangeSortingDialog(this, showCustomSorting) {
            refreshContacts(TAB_CONTACTS or TAB_FAVORITES)
        }
    }

    fun showFilterDialog() {
        FilterContactSourcesDialog(this) {
            findViewById<MyViewPagerFragment<*>>(R.id.contacts_fragment)?.forceListRedraw = true
            refreshContacts(TAB_CONTACTS or TAB_FAVORITES)
        }
    }

    private fun launchDialpad() {
        hideKeyboardKeepingFocus()
        Intent(Intent.ACTION_DIAL).apply {
            try {
                startActivity(this)
            } catch (e: ActivityNotFoundException) {
                toast(org.fossify.commons.R.string.no_app_found)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }

    private fun launchSettings() {
        hideKeyboardKeepingFocus()
        startActivity(Intent(applicationContext, SettingsActivity::class.java))
    }

    /** Unlike Commons' hideKeyboard() this keeps the focus, which would otherwise flash on the top bar's "+". */
    private fun hideKeyboardKeepingFocus() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    override fun refreshContacts(refreshTabsMask:Int) {
        runOnUiThread {
            lists.invalidate(notify=false)
            contactsChanged=true
            requestContactRefresh(refreshTabsMask)
        }
    }

    internal fun requestCompleteList() {
        if(currentPreview?.full==true && currentListUsable()) return
        if(requestFull) return
        requestFull=true
        requestContactRefresh(ALL_TABS_MASK)
    }

    internal fun rowFocusGeneration()=focusNavigation
    internal fun noteVisibleListRow(list:RecyclerView) {
        if(!loggedFirstRows && currentPreview!=null && getCurrentFragment()?.getListView()===list) {
            loggedFirstRows=true
            android.util.Log.d("ContactListTiming","first_rows_ms=${android.os.SystemClock.elapsedRealtime()-listEnteredAt}")
        }
    }
    internal fun loadPrivateListThumbnail(contact:Contact,deliver:(android.graphics.Bitmap)->Unit) {
        val preview=currentPreview ?: return
        if(contact.isPrivate() && currentListUsable()) lists.loadPrivateThumbnail(contact.id,preview.epoch,deliver)
    }

    internal fun currentListUsable():Boolean {
        val snapshot=currentPreview ?: return false
        return snapshot.epoch==lists.generation() && snapshot.policy==ListPolicy.capture(this) &&
            !isDestroyed && !isFinishing
    }

    private fun requestContactRefresh(requestedTabs:Int,allowTimeoutReplay:Boolean=true) {
        if(isDestroyed || isFinishing || binding.viewPager.adapter==null) return
        val attempt=refreshQueue.begin(requestedTabs,allowTimeoutReplay) ?: return
        val policy=ListPolicy.capture(this)
        lists.prepare(policy)
        val anchor=pausedAnchor ?: focusedListAnchor()
        val restoreFocus=pausedAnchor!=null
        val focusRequest=focusNavigation
        val explicitFocusOwned=getCurrentFragment()?.getListView()?.let(::hasExplicitListJump)==true
        pausedAnchor=null
        val full=requestFull || isSearchOpen
        val startGeneration=lists.generation()
        contactsChanged=false
        ContactsChanges.pending=false
        if(currentPreview?.policy?.let { it!=policy }==true) {
            currentPreview=null
            getAllFragments().forEach { it?.clearUnavailable() }
        }
        fun warn() {
            if(!refreshQueue.deadlineExpired(attempt)) return
            contactsChanged=true
            if(!isDestroyed && !isFinishing && providerWarning?.isShownOrQueued!=true) {
                providerWarning=Snackbar.make(binding.root,R.string.contacts_list_load_timed_out,Snackbar.LENGTH_INDEFINITE)
                    .also { warning ->
                        findViewById<View>(R.id.dpad_softkey_bar)?.let(warning::setAnchorView)
                        warning.show()
                    }
            }
        }
        val deadline=providerLoad.begin(::warn)
        fun done(snapshot:ListPreview?) {
            if(isDestroyed || isFinishing) return
            if(policy!=ListPolicy.capture(this)) {
                currentPreview=null; pendingPresentation=null
                getAllFragments().forEach { it?.clearUnavailable() }
                lists.invalidate(notify=false,hard=true)
            }
            if(snapshot==null && startGeneration==lists.generation()) warn()
            val result=refreshQueue.complete(attempt) ?: return
            providerLoad.finish(deadline)
            if(restoreFocus && !result.publish && focusRequest==focusNavigation && pausedAnchor==null) pausedAnchor=anchor
            if(snapshot!=null && result.publish && snapshot.epoch==lists.generation() && snapshot.policy==ListPolicy.capture(this)) {
                requestFull=false
                providerWarning?.dismiss(); providerWarning=null
                currentPreview=snapshot
                val publish={ showPrepared(snapshot,anchor,restoreFocus,focusRequest,explicitFocusOwned) }
                if(firstListLayout) publish() else pendingPresentation=publish
            } else if(snapshot==null) requestFull=false
            if(result.refreshMask!=0) requestContactRefresh(result.refreshMask,result.nextTimeoutReplay)
            else if(startGeneration!=lists.generation() && resumedList && !isDestroyed && !isFinishing) {
                listHandler.removeCallbacks(refreshWhenDirty)
                listHandler.postDelayed(refreshWhenDirty,100)
            }
        }
        // A complete search must see every provider and private field. Resting lists use the
        // small RAM snapshot; fresh visits never display stale disk copies of the phonebook.
        val warm=if(!full) lists.warm(policy) else null
        if(warm!=null) {
            android.util.Log.d("ContactListTiming","warm=true")
            done(warm)
        } else lists.read(policy,full,::done)
    }

    private fun showPrepared(snapshot:ListPreview,anchor:ListAnchor?,restoreFocus:Boolean,focusRequest:Long,
                             explicitFocusOwned:Boolean) {
        if(isDestroyed || isFinishing || currentPreview!==snapshot || !currentListUsable()) return
        Contact.sorting=snapshot.policy.sorting
        Contact.startWithSurname=snapshot.policy.surnameFirst
        if(config.lastUsedContactSource.isEmpty()) config.lastUsedContactSource=snapshot.suggestedSource
        val selected=getCurrentFragment()
        selected?.publishPrepared(snapshot)
        // First usable selected rows precede preparation of hidden sibling views. Their data
        // signatures and group counts are already computed off-main.
        binding.root.post {
            if(currentPreview!==snapshot || !currentListUsable()) return@post
            getAllFragments().filterNotNull().filter { it!==selected }.forEach { it.publishPrepared(snapshot) }
            if(isSearchOpen) getCurrentFragment()?.onSearchQueryChanged(getCurrentQuery())
            binding.root.post {
                if(currentPreview!==snapshot || focusRequest!=focusNavigation || !hasWindowFocus()) return@post
                if(explicitFocusOwned || getCurrentFragment()?.getListView()?.let(::hasExplicitListJump)==true) return@post
                val focused=currentFocus
                if(isSearchOpen && focused===binding.mainSearchInput) return@post
                if(focusGroupAfterRefresh!=null) return@post
                if(focusTopBarOnStart) {
                    focusTopBarOnStart=false
                    if(!isSearchOpen) focusTopBar()
                } else if(restoreFocus || focused==null || !focused.isAttachedToWindow || focused==binding.viewPager) {
                    val position=anchor?.let(::positionForAnchor) ?: 0
                    if((position<0 || !focusCurrentList(position)) && !isSearchOpen) focusTopBar()
                }
            }
        }
    }

    /** A preview row is a visual projection only. Re-read the actual record before an action. */
    private var resolvingAction=false
    private var actionRequest=0L
    internal fun withCurrentContacts(shown:List<Contact>, stillCurrent:()->Boolean={true}, action:(ArrayList<Contact>)->Unit) {
        val snapshot=currentPreview
        if(resolvingAction || snapshot==null || !currentListUsable() || shown.isEmpty()) {
            toast(R.string.contacts_loading_preview)
            return
        }
        val rows=snapshot.rowsByIdentity
        // The asynchronously diffing adapter may still display its previous generation. An
        // equal name/number or reused raw ID is not the same bound row.
        if(shown.any { c -> rows[c.listIdentity()]!==c }) {
            toast(R.string.contacts_loading_preview); return
        }
        resolvingAction=true
        val request=++actionRequest
        listHandler.postDelayed({
            if(request==actionRequest && resolvingAction) {
                actionRequest++
                resolvingAction=false
                if(!isDestroyed && !isFinishing) toast(R.string.contacts_load_timed_out)
            }
        },10_000)
        val owner=getCurrentFragment()
        val focusRequest=focusNavigation
        if(!lists.runAction {
            val fresh=runCatching {
                val helper=ContactsHelper(applicationContext)
                val writer=AtomicContactWrites(applicationContext)
                shown.mapTo(ArrayList()) { visual ->
                    val key=visual.listIdentity()
                    val expected=snapshot.revisions[key]
                    if(!key.privateStore) check(expected!=null && writer.revision(key.rawId)==expected)
                    val contact=checkNotNull(helper.getContactWithId(key.rawId,key.privateStore))
                    fun phones(c:Contact)=c.phoneNumbers.groupingBy { it }.eachCount()
                    check(contact.listIdentity()==key && contact.source==visual.source &&
                        ListOrdering.name(contact,snapshot.policy.surnameFirst)==ListOrdering.name(visual,snapshot.policy.surnameFirst) &&
                        contact.starred==visual.starred && phones(contact)==phones(visual))
                    if(!key.privateStore) check(writer.revision(key.rawId)==expected)
                    contact
                }
            }.getOrNull()
            runOnUiThread {
                if(request!=actionRequest) return@runOnUiThread
                resolvingAction=false
                if(isDestroyed || isFinishing || !hasWindowFocus() || currentPreview!==snapshot ||
                    owner!==getCurrentFragment() || focusRequest!=focusNavigation || !stillCurrent()) return@runOnUiThread
                if(fresh==null || !currentListUsable()) {
                    toast(R.string.contacts_row_changed)
                    refreshContacts(ALL_TABS_MASK)
                } else action(fresh)
            }
        }) { resolvingAction=false; toast(R.string.contacts_loading_preview) }
    }

    override fun contactClicked(contact: Contact) {
        withCurrentContacts(listOf(contact)) { handleGenericContactClick(it.single()) }
    }

    private fun getAllFragments() = arrayListOf<MyViewPagerFragment<*>?>(
        findViewById(R.id.contacts_fragment),
        findViewById(R.id.favorites_fragment),
        findViewById(R.id.groups_fragment)
    )

    private fun getDefaultTab(): Int =
        startContactTabIndex(config.showTabs, config.defaultTab, config.lastUsedViewPagerPage)

    private fun checkWhatsNewDialog() {
        arrayListOf<Release>().apply {
            checkWhatsNew(this, BuildConfig.VERSION_CODE)
        }
    }
}
