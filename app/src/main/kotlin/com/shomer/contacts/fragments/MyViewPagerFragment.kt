package com.shomer.contacts.fragments

import com.shomer.contacts.helpers.visibleContactSourcesWithLocal
import android.content.Context
import android.content.Intent
import android.util.AttributeSet
import android.view.ViewGroup
import android.widget.RelativeLayout
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.qtalk.recyclerviewfastscroller.RecyclerViewFastScroller
import com.reddit.indicatorfastscroll.FastScrollerThumbView
import com.reddit.indicatorfastscroll.FastScrollerView
import org.fossify.commons.adapters.MyRecyclerViewAdapter
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.Group
import org.fossify.commons.views.MyFloatingActionButton
import org.fossify.commons.views.MyRecyclerView
import org.fossify.commons.views.MyTextView
import com.shomer.contacts.R
import com.shomer.contacts.activities.GroupContactsActivity
import com.shomer.contacts.activities.InsertOrEditContactActivity
import com.shomer.contacts.activities.MainActivity
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.adapters.ContactsAdapter
import com.shomer.contacts.adapters.GroupsAdapter
import com.shomer.contacts.databinding.FragmentLayoutBinding
import com.shomer.contacts.databinding.FragmentLettersLayoutBinding
import com.shomer.contacts.extensions.config
import com.shomer.contacts.helpers.AVOID_CHANGING_VISIBILITY_TAG
import com.shomer.contacts.helpers.Config
import com.shomer.contacts.helpers.ContactsListState
import com.shomer.contacts.helpers.ListPreview
import com.shomer.contacts.helpers.nameDisplaySorting
import com.shomer.contacts.helpers.GROUP
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.helpers.makeRoundAddButton
import com.shomer.contacts.helpers.focusItem
import com.shomer.contacts.helpers.PendingSearchFocus
import com.shomer.contacts.helpers.toT9
import com.shomer.contacts.interfaces.RefreshContactsListener
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.Future

abstract class MyViewPagerFragment<Binding : MyViewPagerFragment.InnerBinding>(context: Context, attributeSet: AttributeSet) :
    CoordinatorLayout(context, attributeSet) {
    protected var activity: SimpleActivity? = null
    protected var allContacts = ArrayList<Contact>()

    private val listState = ContactsListState()
    private var searchVersion = 0L
    private var searchTask: Future<*>? = null
    private var searchPending = false
    private val searchFocus = PendingSearchFocus()
    private var lastAppliedSearch: String? = null
    private var listComplete = true
    private var presentedSnapshot:ListPreview?=null

    companion object {
        private val searches = ThreadPoolExecutor(1, 1, 15L, TimeUnit.SECONDS,
            ArrayBlockingQueue(8), ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }

        // T9 digits of each shown name and its words, worked out once instead of on every key; emptied on each load
        private class T9Name(val full: String, val words: List<String>)
        private val t9Names = ConcurrentHashMap<String, T9Name>()
        private fun t9Name(name: String) = t9Names.getOrPut(name) { name.toT9().let { T9Name(it, it.split('0')) } }
    }

    fun whenSearchReady(action: () -> Unit): Boolean {
        if (!searchPending) return false
        searchFocus.request(listState.query ?: return false, action)
        return true
    }

    private fun cancelSearchWork(keepFocusFor: String? = null) {
        searchVersion++
        searchTask?.cancel(true)
        searchTask = null
        searchPending = false
        searchFocus.keepOnly(keepFocusFor)
        lastAppliedSearch = null
    }

    override fun onDetachedFromWindow() {
        cancelSearchWork()
        super.onDetachedFromWindow()
    }
    private var contactsIgnoringSearch = listOf<Contact>()
    private var groupsIgnoringSearch = listOf<Group>()
    private var listPlaceholderOverride: String? = null
    private lateinit var config: Config
    protected lateinit var innerBinding: Binding

    var skipHashComparing = false
    var forceListRedraw = false

    fun setupFragment(activity: SimpleActivity) {
        config = activity.config
        if (this.activity == null) {
            this.activity = activity
            // no floating buttons on keypad phones, the toolbar "+" button calls fabClicked() instead
            innerBinding.fragmentFab.beGone()
            innerBinding.fragmentList.apply {
                setPadding(paddingLeft, paddingTop, paddingRight, 0)
            }
            innerBinding.fragmentPlaceholder2.apply {
                isFocusable = true
                applyDpadFocusHighlight()
            }

            innerBinding.fragmentPlaceholder2.setOnClickListener {
                placeholderClicked()
            }

            if (this is ContactsFragment) {
                innerBinding.fragmentPlaceholder2.underlineText()
            }

            when (this) {
                is ContactsFragment -> {
                    innerBinding.fragmentFab.contentDescription = activity.getString(org.fossify.commons.R.string.create_new_contact)
                }

                is FavoritesFragment -> {
                    innerBinding.fragmentPlaceholder2.makeRoundAddButton(activity.getString(org.fossify.commons.R.string.add_favorites))
                    innerBinding.fragmentFab.contentDescription = activity.getString(org.fossify.commons.R.string.add_favorites)
                }

                is GroupsFragment -> {
                    innerBinding.fragmentPlaceholder2.makeRoundAddButton(activity.getString(R.string.create_group))
                    innerBinding.fragmentFab.contentDescription = activity.getString(R.string.create_group)
                }
            }
            restoreListPlaceholder()
        }
    }

    private fun restoreListPlaceholder() {
        innerBinding.fragmentPlaceholder.text = listPlaceholderOverride ?: context.getString(
            when (this) {
                is FavoritesFragment -> R.string.no_favorites
                is GroupsFragment -> R.string.no_group_created
                else -> org.fossify.commons.R.string.no_contacts_found
            }
        )
    }

    fun setupColors(textColor: Int, adjustedPrimaryColor: Int) {
        when (this) {
            is GroupsFragment -> (innerBinding.fragmentList.adapter as? GroupsAdapter)?.updateTextColor(textColor)
            else -> (innerBinding.fragmentList.adapter as? ContactsAdapter)?.apply {
                updateTextColor(textColor)
            }
        }

        context.updateTextColors(innerBinding.fragmentWrapper.parent as ViewGroup)
        innerBinding.fragmentFastscroller?.updateColors(adjustedPrimaryColor)
        // favorites and groups have a round "+" button there, recolored with the theme
        when (this) {
            is FavoritesFragment -> innerBinding.fragmentPlaceholder2.makeRoundAddButton(context.getString(org.fossify.commons.R.string.add_favorites))
            is GroupsFragment -> innerBinding.fragmentPlaceholder2.makeRoundAddButton(context.getString(R.string.create_group))
            else -> innerBinding.fragmentPlaceholder2.setTextColor(adjustedPrimaryColor)
        }

        // the side letter bar only works by touch, it stays hidden and isn't set up (keypad: the Ab button or *)
    }

    fun startNameWithSurnameChanged(startNameWithSurname: Boolean) {
        if (this !is GroupsFragment) {
            (innerBinding.fragmentList.adapter as? ContactsAdapter)?.apply {
                config.sorting = nameDisplaySorting(config.sorting, startNameWithSurname)
                (this@MyViewPagerFragment.activity!! as MainActivity).refreshContacts(TAB_CONTACTS or TAB_FAVORITES)
            }
        }
    }

    /** [visibleSources] can be passed when already known, finding them out queries the contacts database. */
    fun refreshContacts(contacts: ArrayList<Contact>, placeholderText: String? = null, visibleSources: List<String>? = null) {
        if ((config.showTabs and TAB_CONTACTS == 0 && this is ContactsFragment && activity !is InsertOrEditContactActivity) ||
            (config.showTabs and TAB_FAVORITES == 0 && this is FavoritesFragment) ||
            (config.showTabs and TAB_GROUPS == 0 && this is GroupsFragment)
        ) {
            return
        }

        if (config.lastUsedContactSource.isEmpty()) {
            val grouped = contacts.groupingBy { it.source }.eachCount().maxByOrNull { it.value }
            config.lastUsedContactSource = grouped?.key ?: ""
        }

        val filtered = when (this) {
            is GroupsFragment -> contacts
            is FavoritesFragment -> {
                val contactSources = (visibleSources ?: activity!!.visibleContactSourcesWithLocal()).toHashSet()
                val favouriteContacts = contacts
                    .filter { it.starred == 1 && contactSources.contains(it.source) }

                if (activity!!.config.isCustomOrderSelected) {
                    sortFavourites(favouriteContacts)
                } else {
                    favouriteContacts
                }
            }

            else -> {
                val contactSources = (visibleSources ?: activity!!.visibleContactSourcesWithLocal()).toHashSet()
                contacts.filter { contactSources.contains(it.source) }
            }
        }

        val orderedContent = filtered.map { it.getHashWithoutPrivatePhoto() }
        val owner = activity ?: return
        owner.runOnUiThread {
            if (owner.isFinishing || owner.isDestroyed || activity !== owner) return@runOnUiThread
            allContacts = contacts
            // Remember the resting list hint even if these rows are unchanged or a search is active.
            listPlaceholderOverride = placeholderText
            if (placeholderText != null) {
                innerBinding.fragmentPlaceholder2.beGone()
                innerBinding.fragmentPlaceholder2.tag = AVOID_CHANGING_VISIBILITY_TAG
            }
            if (listState.query == null) restoreListPlaceholder()

            val force = skipHashComparing || forceListRedraw || filtered.isEmpty()
            skipHashComparing = false
            if (!listState.acceptSnapshot(orderedContent, force)) return@runOnUiThread
            setupContacts(filtered)
        }
    }

    /** MainActivity supplies immutable prefiltered signatures and rows from its provider worker. */
    internal fun publishPrepared(snapshot:ListPreview) {
        val owner=activity ?: return
        if(owner.isDestroyed || owner.isFinishing) return
        val wasComplete=listComplete
        val changedSnapshot=presentedSnapshot!==snapshot
        presentedSnapshot=snapshot
        listComplete=snapshot.full
        val filtered=when(this) {
            is FavoritesFragment -> snapshot.favorites
            else -> snapshot.rows
        }
        val signature=if(this is FavoritesFragment) snapshot.favoritesSignature else snapshot.contactsSignature
        allContacts=snapshot.rows
        listPlaceholderOverride=null
        innerBinding.fragmentPlaceholder2.tag=null
        if(listState.query==null) restoreListPlaceholder()
        if(this is GroupsFragment) {
            listState.beginGroups()
            publishGroups(owner,ArrayList(snapshot.groups))
            return
        }
        val force=skipHashComparing || forceListRedraw || wasComplete!=listComplete || changedSnapshot
        skipHashComparing=false
        if(listState.acceptSnapshot(signature,force)) setupContacts(filtered,prepared=true)
    }

    /** Hide unsafe old rows immediately on permission/source invalidation. */
    internal fun clearUnavailable() {
        cancelSearchWork()
        listState.invalidateSnapshot()
        presentedSnapshot=null
        allContacts=arrayListOf()
        contactsIgnoringSearch=emptyList()
        groupsIgnoringSearch=emptyList()
        (innerBinding.fragmentList.adapter as? ContactsAdapter)?.updateItems(emptyList())
        (innerBinding.fragmentList.adapter as? GroupsAdapter)?.updateItems(arrayListOf())
        innerBinding.fragmentPlaceholder.text=context.getString(R.string.contacts_loading_preview)
        showSearchResults(false)
    }

    private fun sortFavourites(contacts: List<Contact>): List<Contact> {
        val favoritesOrder = activity?.config?.favoritesContactsOrder
        if (favoritesOrder.isNullOrEmpty()) {
            return contacts
        }

        val orderList = Converters().jsonToStringList(favoritesOrder)
        val map = orderList.withIndex().associate { it.value to it.index }

        val unambiguousLegacyIds = contacts.groupingBy { it.id }.eachCount()
        return contacts.sortedBy { contact ->
            val key = (if (contact.isPrivate()) "private:" else "system:") + contact.id
            map[key] ?: (if (unambiguousLegacyIds[contact.id] == 1) map[contact.id.toString()] else null) ?: Int.MAX_VALUE
        }
    }

    protected fun setupContacts(contacts: List<Contact>, prepared:Boolean=false) {
        val activeSearch = listState.query
        when (this) {
            is GroupsFragment -> {
                setupGroupsAdapter(contacts)
                return
            }

            is FavoritesFragment -> setupContactsFavoritesAdapter(contacts, activeSearch == null, prepared)
            is ContactsFragment -> setupContactsAdapter(contacts, activeSearch == null, prepared)
        }
        contactsIgnoringSearch = contacts
        t9Names.clear()
        activeSearch?.let(::applySearch)
    }

    private fun setupGroupsAdapter(contacts: List<Contact>) {
        val owner = activity ?: return
        val request = listState.beginGroups()
        ContactsHelper(owner).getStoredGroups {
            var storedGroups = it
            val groupsById = storedGroups.asReversed().associateBy { group -> group.id }
            contacts.forEach { contact ->
                contact.groups.forEach { group -> groupsById[group.id]?.addContact() }
            }

            storedGroups = storedGroups.asSequence().sortedWith(compareBy { it.title.lowercase(Locale.getDefault()).normalizeString() })
                .toMutableList() as ArrayList<Group>

            owner.runOnUiThread {
                if (!listState.isCurrentGroups(request) || activity !== owner || owner.isFinishing || owner.isDestroyed) {
                    return@runOnUiThread
                }
                publishGroups(owner,storedGroups)
            }
        }
    }

    private fun publishGroups(owner:SimpleActivity,storedGroups:ArrayList<Group>) {
        // also shows the list again, closing the search hides it while there are no groups
        setupViewVisibility(storedGroups.isNotEmpty())

        val currAdapter = innerBinding.fragmentList.adapter
        if (currAdapter == null) {
            GroupsAdapter(owner, storedGroups, owner as RefreshContactsListener, innerBinding.fragmentList) {
                if((owner as? MainActivity)?.currentListUsable()==false) return@GroupsAdapter
                Intent(owner, GroupContactsActivity::class.java).apply {
                    putExtra(GROUP, it as Group)
                    owner.startActivity(this)
                }
            }.apply {
                innerBinding.fragmentList.adapter = this
            }

            if (context.areSystemAnimationsEnabled) {
                innerBinding.fragmentList.scheduleLayoutAnimation()
            }
        } else {
            (currAdapter as GroupsAdapter).apply {
                showContactThumbnails = owner.config.showContactThumbnails
                updateItems(storedGroups)
            }
        }

        groupsIgnoringSearch = storedGroups.toList()
        listState.query?.let(::applySearch)
        if (listState.query == null) (owner as? MainActivity)?.focusPendingGroup()
    }

    fun showContactThumbnailsChanged(showThumbnails: Boolean) {
        if (this is GroupsFragment) {
            (innerBinding.fragmentList.adapter as? GroupsAdapter)?.apply {
                showContactThumbnails = showThumbnails
                notifyDataSetChanged()
            }
        } else {
            (innerBinding.fragmentList.adapter as? ContactsAdapter)?.apply {
                showContactThumbnails = showThumbnails
                notifyDataSetChanged()
            }
        }
    }

    fun numberFormattingChanged() {
        (innerBinding.fragmentList.adapter as? ContactsAdapter)?.notifyDataSetChanged()
    }

    fun fontSizeChanged() {
        if (this is GroupsFragment) {
            (innerBinding.fragmentList.adapter as? GroupsAdapter)?.apply {
                fontSize = activity.getTextSize()
                notifyDataSetChanged()
            }
        } else {
            (innerBinding.fragmentList.adapter as? ContactsAdapter)?.apply {
                fontSize = activity.getTextSize()
                notifyDataSetChanged()
            }
        }
    }

    fun finishActMode() {
        (innerBinding.fragmentList.adapter as? MyRecyclerViewAdapter)?.finishActMode()
    }

    fun onSearchQueryChanged(text: String) {
        val changed = listState.search(text)
        val query = listState.query ?: return
        if (changed || lastAppliedSearch != query) applySearch(query)
    }

    private fun applySearch(fixedText: String) {
        if(this !is GroupsFragment && !listComplete && activity is MainActivity) {
            cancelSearchWork(keepFocusFor=fixedText)
            searchPending=true
            lastAppliedSearch=fixedText
            innerBinding.fragmentPlaceholder.text=context.getString(R.string.contacts_searching)
            showSearchResults(false)
            (activity as MainActivity).requestCompleteList()
            return
        }
        val adapter = innerBinding.fragmentList.adapter
        if (adapter is ContactsAdapter) {
            val owner = activity ?: return
            cancelSearchWork(keepFocusFor = fixedText)
            lastAppliedSearch = fixedText
            val generation = searchVersion
            searchPending = true
            val snapshot = contactsIgnoringSearch
            innerBinding.fragmentPlaceholder.text = owner.getString(R.string.contacts_searching)
            showSearchResults(false) // Don't offer stale rows under a new query.
            searches.purge()
            try {
                searchTask = searches.submit {
                    val shouldNormalize = fixedText.normalizeString() == fixedText
                    val phoneQuery = ContactsListState.phoneQuery(fixedText)?.normalizePhoneNumber()?.takeIf { it.isNotEmpty() }
                    val t9Query = ContactsListState.t9Digits(fixedText)
                    val preferred = ArrayList<Contact>()
                    val other = ArrayList<Contact>()
                    for (it in snapshot) {
                        if (Thread.currentThread().isInterrupted) return@submit
                        val name = it.getNameToDisplay()
                        val properName = getProperText(name, shouldNormalize)
                        val directMatch = name.contains(fixedText, true)
                        val t9 = if (t9Query != null) t9Name(name) else null
                        val t9Prefix = t9Query != null && t9 != null && t9.full.startsWith(t9Query)
                        val t9Match = t9Prefix || t9Query != null && t9 != null && t9.words.any { it.startsWith(t9Query) }
                        val matches = properName.contains(fixedText, true) || t9Match ||
                            getProperText(it.nickname, shouldNormalize).contains(fixedText, true) ||
                            (phoneQuery != null && it.phoneNumbers.any { it.normalizedNumber.contains(phoneQuery, true) }) ||
                            it.emails.any { it.value.contains(fixedText, true) } ||
                            it.addresses.any { getProperText(it.value, shouldNormalize).contains(fixedText, true) } ||
                            it.IMs.any { it.value.contains(fixedText, true) } ||
                            getProperText(it.notes, shouldNormalize).contains(fixedText, true) ||
                            getProperText(it.organization.company, shouldNormalize).contains(fixedText, true) ||
                            getProperText(it.organization.jobPosition, shouldNormalize).contains(fixedText, true) ||
                            it.websites.any { it.contains(fixedText, true) }
                        if (matches) {
                            val priority = properName.startsWith(fixedText, true) || directMatch ||
                                t9Prefix || t9Query == null && t9Name(name).full.startsWith(fixedText)
                            (if (priority) preferred else other).add(it)
                        }
                    }
                    preferred.addAll(other)
                    val filtered = preferred

                    owner.runOnUiThread {
                        if (generation != searchVersion || owner.isDestroyed || owner.isFinishing ||
                            activity !== owner || innerBinding.fragmentList.adapter !== adapter ||
                            listState.query != fixedText || !isAttachedToWindow) return@runOnUiThread
                        searchPending = false
                        val activate = searchFocus.take(fixedText)
                        if (filtered.isEmpty()) innerBinding.fragmentPlaceholder.text =
                            owner.getString(org.fossify.commons.R.string.no_contacts_found)
                        showSearchResults(filtered.isNotEmpty())
                        adapter.updateItems(filtered, fixedText.normalizeString())
                        if (filtered.isNotEmpty()) activate?.invoke()
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                cancelSearchWork()
                innerBinding.fragmentPlaceholder.text = owner.getString(R.string.contacts_search_try_again)
            }
        } else if (adapter is GroupsAdapter) {
            lastAppliedSearch = fixedText
            val filtered = groupsIgnoringSearch.filter {
                it.title.contains(fixedText, true)
            } as ArrayList

            if (filtered.isEmpty()) {
                innerBinding.fragmentPlaceholder.text = activity?.getString(org.fossify.commons.R.string.no_items_found)
            }

            showSearchResults(filtered.isNotEmpty())
            adapter.updateItems(filtered, fixedText)
        }
    }

    private fun showSearchResults(hasItems: Boolean) {
        innerBinding.fragmentPlaceholder.beVisibleIf(!hasItems)
        innerBinding.fragmentPlaceholder2.beGone()
        innerBinding.fragmentList.beVisibleIf(hasItems)
    }

    fun onSearchClosed() {
        cancelSearchWork()
        listState.closeSearch()
        if (innerBinding.fragmentList.adapter is ContactsAdapter) {
            (innerBinding.fragmentList.adapter as? ContactsAdapter)?.updateItems(contactsIgnoringSearch)
            setupViewVisibility(contactsIgnoringSearch.isNotEmpty())
        } else if (innerBinding.fragmentList.adapter is GroupsAdapter) {
            (innerBinding.fragmentList.adapter as? GroupsAdapter)?.updateItems(ArrayList(groupsIgnoringSearch))
            setupViewVisibility(groupsIgnoringSearch.isNotEmpty())
        }

        restoreListPlaceholder()
    }

    fun setupViewVisibility(hasItemsToShow: Boolean) {
        if (innerBinding.fragmentPlaceholder2.tag != AVOID_CHANGING_VISIBILITY_TAG) {
            innerBinding.fragmentPlaceholder2.beVisibleIf(!hasItemsToShow)
        }

        innerBinding.fragmentPlaceholder.beVisibleIf(!hasItemsToShow)
        innerBinding.fragmentList.beVisibleIf(hasItemsToShow)
    }

    fun getListView(): MyRecyclerView = innerBinding.fragmentList

    /** Focuses a list item, or the "add …" link when the tab is empty. */
    fun focusContent(position: Int = -1): Boolean {
        if (searchPending) return false
        if (innerBinding.fragmentList.focusItem(position)) {
            return true
        }

        return innerBinding.fragmentPlaceholder2.isVisible() && innerBinding.fragmentPlaceholder2.requestFocus()
    }

    abstract fun fabClicked()

    abstract fun placeholderClicked()

    interface InnerBinding {
        val fragmentList: MyRecyclerView
        val fragmentPlaceholder: MyTextView
        val fragmentPlaceholder2: MyTextView
        val fragmentFab: MyFloatingActionButton
        val fragmentWrapper: RelativeLayout
        val letterFastscroller: FastScrollerView?
        val letterFastscrollerThumb: FastScrollerThumbView?
        val fragmentFastscroller: RecyclerViewFastScroller?
    }

    class LetterLayout(val binding: FragmentLettersLayoutBinding) : InnerBinding {
        override val fragmentList: MyRecyclerView = binding.fragmentList
        override val fragmentPlaceholder: MyTextView = binding.fragmentPlaceholder
        override val fragmentPlaceholder2: MyTextView = binding.fragmentPlaceholder2
        override val fragmentFab: MyFloatingActionButton = binding.fragmentFab
        override val fragmentWrapper: RelativeLayout = binding.fragmentWrapper
        override val letterFastscroller: FastScrollerView = binding.letterFastscroller
        override val letterFastscrollerThumb: FastScrollerThumbView = binding.letterFastscrollerThumb
        override val fragmentFastscroller: RecyclerViewFastScroller? = null
    }

    class FragmentLayout(val binding: FragmentLayoutBinding) : InnerBinding {
        override val fragmentList: MyRecyclerView = binding.fragmentList
        override val fragmentPlaceholder: MyTextView = binding.fragmentPlaceholder
        override val fragmentPlaceholder2: MyTextView = binding.fragmentPlaceholder2
        override val fragmentFab: MyFloatingActionButton = binding.fragmentFab
        override val fragmentWrapper: RelativeLayout = binding.fragmentWrapper
        override val letterFastscroller: FastScrollerView? = null
        override val letterFastscrollerThumb: FastScrollerThumbView? = null
        override val fragmentFastscroller: RecyclerViewFastScroller = binding.fragmentFastscroller
    }
}
