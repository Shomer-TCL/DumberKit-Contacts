package com.shomer.contacts.fragments

import android.content.Context
import android.util.AttributeSet
import com.google.gson.Gson
import org.fossify.commons.extensions.areSystemAnimationsEnabled
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.helpers.CONTACTS_GRID_MAX_COLUMNS_COUNT
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.TAB_FAVORITES
import org.fossify.commons.helpers.VIEW_TYPE_GRID
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.views.MyGridLayoutManager
import org.fossify.commons.views.MyLinearLayoutManager
import org.fossify.commons.views.MyRecyclerView
import com.shomer.contacts.activities.MainActivity
import com.shomer.contacts.activities.InsertOrEditContactActivity
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.adapters.ContactsAdapter
import com.shomer.contacts.databinding.FragmentFavoritesBinding
import com.shomer.contacts.databinding.FragmentLettersLayoutBinding
import com.shomer.contacts.dialogs.SelectContactsDialog
import com.shomer.contacts.extensions.config
import com.shomer.contacts.extensions.viewContact
import com.shomer.contacts.helpers.LOCATION_FAVORITES_TAB
import com.shomer.contacts.helpers.LOCATION_INSERT_OR_EDIT
import com.shomer.contacts.helpers.updateContactFavorite
import com.shomer.contacts.interfaces.RefreshContactsListener

class FavoritesFragment(context: Context, attributeSet: AttributeSet) : MyViewPagerFragment<MyViewPagerFragment.LetterLayout>(context, attributeSet) {
    private var favouriteContacts = listOf<Contact>()
    private var zoomListener: MyRecyclerView.MyZoomListener? = null
    private lateinit var binding: FragmentFavoritesBinding

    override fun onFinishInflate() {
        super.onFinishInflate()
        binding = FragmentFavoritesBinding.bind(this)
        innerBinding = LetterLayout(FragmentLettersLayoutBinding.bind(binding.root))
    }

    override fun fabClicked() {
        finishActMode()
        showAddFavoritesDialog()
    }

    override fun placeholderClicked() {
        showAddFavoritesDialog()
    }

    private fun getRecyclerAdapter() = innerBinding.fragmentList.adapter as? ContactsAdapter

    private fun showAddFavoritesDialog() {
        val owner=activity as? MainActivity ?: return
        if(!owner.currentListUsable()) return
        SelectContactsDialog(owner,allContacts,true,false,verifiedListSnapshot=true) { added,removed ->
            val changed=added+removed
            if(changed.isEmpty()) return@SelectContactsDialog
            val wanted=added.mapTo(hashSetOf()) { it.id to it.isPrivate() }
            // The picker callback runs off-main and closes its dialog on the main thread.
            owner.runOnUiThread {
                owner.window.decorView.postDelayed({
                    owner.withCurrentContacts(changed) { fresh ->
                        org.fossify.commons.helpers.ensureBackgroundThread {
                            fresh.forEach { contact -> owner.updateContactFavorite(contact,
                                if((contact.id to contact.isPrivate()) in wanted) 1 else 0) }
                            owner.refreshContacts(TAB_FAVORITES)
                        }
                    }
                },100)
            }
        }
    }

    fun setupContactsFavoritesAdapter(contacts: List<Contact>, publishRows: Boolean, prepared:Boolean=false) {
        favouriteContacts = contacts
        if (publishRows) setupViewVisibility(favouriteContacts.isNotEmpty())
        val currAdapter = getRecyclerAdapter()

        val viewType = if(activity is InsertOrEditContactActivity) org.fossify.commons.helpers.VIEW_TYPE_LIST else context.config.viewType
        setFavoritesViewType(viewType)
        initZoomListener(viewType)

        if (currAdapter == null || forceListRedraw) {
            forceListRedraw = false
            val location = if(activity is InsertOrEditContactActivity) LOCATION_INSERT_OR_EDIT else LOCATION_FAVORITES_TAB

            ContactsAdapter(
                activity = activity as SimpleActivity,
                contactItems = if (publishRows) favouriteContacts.toMutableList() else mutableListOf(),
                refreshListener = activity as RefreshContactsListener,
                location = location,
                viewType = viewType,
                removeListener = null,
                recyclerView = innerBinding.fragmentList,
                enableDrag = activity !is InsertOrEditContactActivity,
                itemClick = {
                    (activity as RefreshContactsListener).contactClicked(it as Contact)
                },
                profileIconClick = if(activity is InsertOrEditContactActivity) null else ({ item: Any ->
                    val contact=item as Contact
                    val owner=activity
                    if(owner is MainActivity) owner.withCurrentContacts(listOf(contact)) { rows -> owner.openVerifiedView(rows.single()) }
                    else owner?.viewContact(contact)
                })
            ).apply {
                innerBinding.fragmentList.adapter = this
                setupZoomListener(zoomListener)
                onDragEndListener = {
                    val adapter = innerBinding.fragmentList.adapter
                    if (adapter is ContactsAdapter) {
                        val items = adapter.contactItems
                        saveCustomOrderToPrefs(items)
                    }
                }
            }

            // The keypad list is ready as soon as its rows bind; no entrance animation.
        } else {
            currAdapter.apply {
                startNameWithSurname = context.config.startNameWithSurname
                showPhoneNumbers = context.config.showPhoneNumbers
                showContactThumbnails = context.config.showContactThumbnails
                this.viewType = viewType
                if (publishRows) if(prepared) replacePreparedRows(favouriteContacts) else updateItems(favouriteContacts)
            }
        }
    }

    fun updateFavouritesAdapter() {
        setupContacts(favouriteContacts)
    }

    private fun setFavoritesViewType(viewType: Int) {
        val spanCount = context.config.contactsGridColumnCount

        // the touch-only letter index stays hidden in both view types
        innerBinding.letterFastscroller.beGone()
        if (viewType == VIEW_TYPE_GRID) {
            innerBinding.fragmentList.layoutManager = MyGridLayoutManager(context, spanCount)
        } else {
            innerBinding.fragmentList.layoutManager = MyLinearLayoutManager(context)
        }
    }

    private fun initZoomListener(viewType: Int) {
        if (viewType == VIEW_TYPE_GRID) {
            val layoutManager = innerBinding.fragmentList.layoutManager as MyGridLayoutManager
            zoomListener = object : MyRecyclerView.MyZoomListener {
                override fun zoomIn() {
                    if (layoutManager.spanCount > 1) {
                        reduceColumnCount()
                        getRecyclerAdapter()?.finishActMode()
                    }
                }

                override fun zoomOut() {
                    if (layoutManager.spanCount < CONTACTS_GRID_MAX_COLUMNS_COUNT) {
                        increaseColumnCount()
                        getRecyclerAdapter()?.finishActMode()
                    }
                }
            }
        } else {
            zoomListener = null
        }
    }

    private fun increaseColumnCount() {
        if (context.config.viewType == VIEW_TYPE_GRID) {
            context!!.config.contactsGridColumnCount += 1
            columnCountChanged()
        }
    }

    private fun reduceColumnCount() {
        if (context.config.viewType == VIEW_TYPE_GRID) {
            context!!.config.contactsGridColumnCount -= 1
            columnCountChanged()
        }
    }

    fun columnCountChanged() {
        (innerBinding.fragmentList.layoutManager as? MyGridLayoutManager)?.spanCount = context!!.config.contactsGridColumnCount
        getRecyclerAdapter()?.apply {
            notifyItemRangeChanged(0, favouriteContacts.size)
        }
    }

    private fun saveCustomOrderToPrefs(items: List<Contact>) {
        activity?.apply {
            val orderIds = items.map { (if (it.isPrivate()) "private:" else "system:") + it.id }
            val orderGsonString = Gson().toJson(orderIds)
            config.favoritesContactsOrder = orderGsonString
        }
    }

}
