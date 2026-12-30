package com.shomer.contacts.adapters

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.graphics.drawable.LayerDrawable
import android.telephony.PhoneNumberUtils
import android.util.TypedValue
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.signature.ObjectKey
import com.qtalk.recyclerviewfastscroller.RecyclerViewFastScroller
import org.fossify.commons.adapters.MyRecyclerViewAdapter
import com.shomer.contacts.dpad.showOwnedDpadConfirmation
import com.shomer.contacts.dialogs.showAddContactsToGroupPicker
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import org.fossify.commons.interfaces.ItemMoveCallback
import org.fossify.commons.interfaces.ItemTouchHelperContract
import org.fossify.commons.interfaces.StartReorderDragListener
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.views.MyRecyclerView
import com.shomer.contacts.R
import com.shomer.contacts.activities.MainActivity
import com.shomer.contacts.activities.SimpleActivity
import com.shomer.contacts.activities.ViewContactActivity
import com.shomer.contacts.dialogs.CreateNewGroupDialog
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.theme.shomerLook
import com.shomer.contacts.theme.applyShomerCard
import com.shomer.contacts.theme.ShomerInitial
import com.shomer.contacts.extensions.config
import com.shomer.contacts.extensions.editContact
import com.shomer.contacts.extensions.shareContacts
import com.shomer.contacts.extensions.sendSmsToContact
import com.shomer.contacts.helpers.*
import com.shomer.contacts.interfaces.RefreshContactsListener
import com.shomer.contacts.interfaces.RemoveFromGroupListener
import java.util.Collections
import androidx.core.graphics.drawable.toDrawable

class ContactsAdapter(
    activity: SimpleActivity,
    var contactItems: MutableList<Contact>,
    recyclerView: MyRecyclerView,
    highlightText: String = "",
    var viewType: Int = VIEW_TYPE_LIST,
    private val refreshListener: RefreshContactsListener?,
    private val location: Int,
    private val removeListener: RemoveFromGroupListener?,
    private val enableDrag: Boolean = false,
    itemClick: (Any) -> Unit,
    private val profileIconClick: ((Any) -> Unit)? = null
) : MyRecyclerViewAdapter(activity, recyclerView, itemClick), RecyclerViewFastScroller.OnPopupTextUpdate, ItemTouchHelperContract {

    private val contactRecycler = recyclerView
    private val preparedRows=PreparedRowsGeneration()
    internal fun hasPendingPreparedRows()=preparedRows.pending
    private var hydratedActions:Map<Pair<Int,Boolean>,Contact>?=null
    private fun identity(c:Contact)=c.id to c.isPrivate()

    private companion object {
        val rowDiffs=java.util.concurrent.ThreadPoolExecutor(1,1,15L,java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.ArrayBlockingQueue(8),java.util.concurrent.ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }
    }

    private val contactKeys = ContactSelectionKeys()
    private val shortcutRequests = ContactLoadGeneration()

    private fun selectionKey(contact: Contact) = contactKeys.key(contact.id, contact.isPrivate())

    private var config = activity.config
    private var textToHighlight = highlightText

    var startNameWithSurname = config.startNameWithSurname
    var showContactThumbnails = config.showContactThumbnails
    var showPhoneNumbers = config.showPhoneNumbers
    var fontSize = activity.getTextSize()
    var onDragEndListener: (() -> Unit)? = null

    private var touchHelper: ItemTouchHelper? = null
    private var startReorderDragListener: StartReorderDragListener? = null

    init {
        setupDragListener(true)
        if(activity is ContactProjectionOwner) setHasStableIds(true)

        if (enableDrag) {
            touchHelper = ItemTouchHelper(ItemMoveCallback(this, viewType == VIEW_TYPE_GRID))
            touchHelper!!.attachToRecyclerView(recyclerView)

            startReorderDragListener = object : StartReorderDragListener {
                override fun requestDrag(viewHolder: RecyclerView.ViewHolder) {
                    touchHelper?.startDrag(viewHolder)
                }
            }
        }
    }

    override fun getActionMenuId() = R.menu.cab

    override fun prepareActionMode(menu: Menu) {
        menu.apply {
            findItem(R.id.cab_edit).isVisible = isOneItemSelected()
            findItem(R.id.cab_remove).isVisible = location == LOCATION_FAVORITES_TAB || location == LOCATION_GROUP_CONTACTS
            findItem(R.id.cab_add_to_favorites).isVisible = location == LOCATION_CONTACTS_TAB || location == LOCATION_GROUP_CONTACTS
            findItem(R.id.cab_add_to_group).isVisible = location == LOCATION_CONTACTS_TAB || location == LOCATION_FAVORITES_TAB
            findItem(R.id.cab_send_sms_to_contacts).isVisible =
                location == LOCATION_CONTACTS_TAB || location == LOCATION_FAVORITES_TAB || location == LOCATION_GROUP_CONTACTS
            findItem(R.id.cab_send_email_to_contacts).isVisible =
                location == LOCATION_CONTACTS_TAB || location == LOCATION_FAVORITES_TAB || location == LOCATION_GROUP_CONTACTS
            findItem(R.id.cab_delete).isVisible = location == LOCATION_CONTACTS_TAB || location == LOCATION_GROUP_CONTACTS
            findItem(R.id.cab_create_shortcut).isVisible =
                isOreoPlus() && isOneItemSelected() && (location == LOCATION_FAVORITES_TAB || location == LOCATION_CONTACTS_TAB)

            if (location == LOCATION_GROUP_CONTACTS) {
                findItem(R.id.cab_remove).title = activity.getString(R.string.remove_from_group)
            }
        }
    }

    override fun actionItemPressed(id: Int) {
        if(selectedKeys.isEmpty()) return
        val owner=activity as? ContactProjectionOwner
        if(owner!=null && id!=R.id.cab_select_all) {
            val selected=getSelectedItems()
            val keys=selectedKeys.toSet()
            val displayed=selected.associateBy(::identity)
            owner.withCurrentContacts(selected, {
                selectedKeys.toSet()==keys && contactRecycler.adapter===this &&
                    getSelectedItems().all { displayed[identity(it)]===it }
            }) { fresh ->
                hydratedActions=fresh.associateBy(::identity)
                try { executeAction(id) } finally { hydratedActions=null }
            }
        } else executeAction(id)
    }

    private fun executeAction(id:Int) {
        when (id) {
            R.id.cab_edit -> editContact()
            R.id.cab_select_all -> selectAll()
            R.id.cab_add_to_favorites -> addToFavorites()
            R.id.cab_add_to_group -> addToGroup()
            R.id.cab_share -> shareContacts()
            R.id.cab_send_sms_to_contacts -> sendSMSToContacts()
            R.id.cab_send_email_to_contacts -> sendEmailToContacts()
            R.id.cab_create_shortcut -> createShortcut()
            R.id.cab_remove -> removeContacts()
            R.id.cab_delete -> askConfirmDelete()
        }
    }

    override fun getSelectableItemCount() = contactItems.size

    override fun getIsItemSelectable(position: Int) = true

    override fun getItemSelectionKey(position: Int) = contactItems.getOrNull(position)?.let(::selectionKey)

    override fun getItemKeyPosition(key: Int) = contactItems.indexOfFirst { selectionKey(it) == key }

    override fun onActionModeCreated() {
        notifyDataSetChanged()
    }

    override fun onActionModeDestroyed() {
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val layout = when (viewType) {
            VIEW_TYPE_GRID -> {
                if (showPhoneNumbers) org.fossify.commons.R.layout.item_contact_with_number_grid else org.fossify.commons.R.layout.item_contact_without_number_grid
            }

            else -> {
                if (showPhoneNumbers) R.layout.shomer_item_contact_with_number else R.layout.shomer_item_contact_without_number
            }
        }

        return createViewHolder(layout, parent)
    }

    override fun getItemViewType(position: Int): Int {
        return viewType
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.itemView.setTag(R.id.dpad_contact_binding, Any())
        val contact = contactItems[position]
        val allowLongClick = location != LOCATION_INSERT_OR_EDIT
        holder.bindView(contact, true, allowLongClick) { itemView, layoutPosition ->
            setupView(itemView, contact, holder)
        }

        // keypad phones: holding OK shows the contact's actions (instead of the touch multi-select mode)
        if (location == LOCATION_CONTACTS_TAB || location == LOCATION_FAVORITES_TAB || location == LOCATION_GROUP_CONTACTS) {
            holder.itemView.setOnLongClickListener {
                showContactActions(it, contact)
                true
            }
        }
        bindViewHolder(holder)
        (activity as? MainActivity)?.noteVisibleListRow(contactRecycler)
    }

    override fun getItemCount() = contactItems.size
    override fun getItemId(position:Int):Long = if(activity is ContactProjectionOwner)
        contactItems.getOrNull(position)?.let { (it.id.toLong() shl 1) + (if(it.isPrivate()) 1L else 0L) } ?: RecyclerView.NO_ID
        else super.getItemId(position)

    /** Main list already compared content signatures on its worker. Do not hash the entire
     * contact model twice on the main thread; calculate row diffs away from it. */
    fun replacePreparedRows(newItems:List<Contact>) {
        val request=preparedRows.begin()
        val old=contactItems.toList()
        val next=newItems.toList()
        val anchor=contactRecycler.focusedAdapterPosition().let { old.getOrNull(it)?.let(::identity) }
        val nav=(activity as? ContactProjectionOwner)?.rowFocusGeneration()
        val explicitFocusOwned=(activity as? MainActivity)?.hasExplicitListJump(contactRecycler)==true
        fun apply(diff:DiffUtil.DiffResult?) {
            if(!preparedRows.isCurrent(request)) return
            if(activity.isDestroyed || activity.isFinishing || contactRecycler.adapter!==this) {
                preparedRows.finish(request); return
            }
            try {
                finishActMode()
                contactKeys.clear()
                contactItems=next.toMutableList()
                textToHighlight=""
                if(diff!=null) diff.dispatchUpdatesTo(this) else notifyDataSetChanged()
            } finally {
                preparedRows.finish(request)
            }
            if(!explicitFocusOwned && anchor!=null && activity.hasWindowFocus() && (activity as? ContactProjectionOwner)?.rowFocusGeneration()==nav &&
                (activity as? MainActivity)?.hasExplicitListJump(contactRecycler)!=true) {
                val focused=activity.currentFocus
                if(focused==null || contactRecycler.findContainingItemView(focused)!=null) {
                    val position=contactItems.indexOfFirst { identity(it)==anchor }
                    if(position>=0) contactRecycler.post {
                        if(preparedRows.isCurrent(request) && contactRecycler.adapter===this &&
                            activity.hasWindowFocus() && (activity as? ContactProjectionOwner)?.rowFocusGeneration()==nav &&
                            (activity as? MainActivity)?.hasExplicitListJump(contactRecycler)!=true &&
                            (activity.currentFocus?.let { contactRecycler.findContainingItemView(it)!=null } ?: true)) contactRecycler.focusItem(position)
                    }
                }
            }
        }
        if(old.isEmpty()) { apply(null); return }
        try {
            rowDiffs.execute {
                val diff=runCatching { DiffUtil.calculateDiff(object:DiffUtil.Callback() {
                    override fun getOldListSize()=old.size
                    override fun getNewListSize()=next.size
                    override fun areItemsTheSame(a:Int,b:Int)=identity(old[a])==identity(next[b])
                    // The holder's click, profile and long-OK handlers close over the exact
                    // bound object. Equal values from a fresh snapshot still require a bind;
                    // accepting old closures by ID would bypass the generation guard.
                    override fun areContentsTheSame(a:Int,b:Int)=!next[b].isPrivate() && old[a]===next[b]
                },false) }.getOrNull()
                activity.runOnUiThread { apply(diff) }
            }
        } catch(_:java.util.concurrent.RejectedExecutionException) { apply(null) }
    }

    private fun getItemWithKey(key: Int): Contact? = contactItems.firstOrNull { selectionKey(it) == key }?.let { hydratedActions?.get(identity(it)) ?: it }

    fun updateItems(newItems: List<Contact>, highlightText: String = "") {
        preparedRows.invalidate()
        val ownershipChanged = activity is ContactProjectionOwner &&
            (newItems.size != contactItems.size || newItems.indices.any { newItems[it] !== contactItems[it] })
        if (ownershipChanged || activity !is ContactProjectionOwner && newItems.hashCode() != contactItems.hashCode()) {
            finishActMode()
            contactKeys.clear()
            contactItems = newItems.toMutableList()
            textToHighlight = highlightText
            notifyDataSetChanged()
        } else if (textToHighlight != highlightText) {
            textToHighlight = highlightText
            notifyDataSetChanged()
        }
    }

    private fun showContactActions(anchor: View, visual: Contact) {
        val openedBinding=anchor.getTag(R.id.dpad_contact_binding) ?: return
        fun owns()=!activity.isFinishing && !activity.isDestroyed && anchor.isAttachedToWindow &&
            anchor.getTag(R.id.dpad_contact_binding)===openedBinding && contactItems.any { it===visual }
        val owner=activity as? ContactProjectionOwner
        if(owner!=null) owner.withCurrentContacts(listOf(visual),::owns) { fresh ->
            showResolvedActions(anchor,visual,fresh.single(),::owns)
        } else showResolvedActions(anchor,visual,visual,::owns)
    }

    private fun showResolvedActions(anchor:View,visual:Contact,contact:Contact,owns:()->Boolean) {
        val isStarred=contact.starred==1
        fun stillOwnsRow() = owns() && ((activity as? ContactProjectionOwner)?.currentListUsable()!=false)

        activity.dpadPopupMenu(anchor).apply {
            menu.apply {
                if (contact.phoneNumbers.isNotEmpty()) {
                    add(0, R.id.cab_send_sms_to_contacts, 0, org.fossify.commons.R.string.send_sms)
                }
                add(0, R.id.cab_add_to_favorites, 1, if (isStarred) org.fossify.commons.R.string.remove_from_favorites else org.fossify.commons.R.string.add_to_favorites)
                add(0, R.id.cab_edit, 2, org.fossify.commons.R.string.edit_contact)
                add(0, R.id.cab_share, 3, org.fossify.commons.R.string.share)
                if (location == LOCATION_GROUP_CONTACTS) {
                    add(0, R.id.cab_remove, 4, R.string.remove_from_group)
                }
                // Keep private metadata out of this new launcher-facing entry; the legacy CAB is unchanged.
                if (isOreoPlus() && !contact.isPrivate() &&
                    (location == LOCATION_CONTACTS_TAB || location == LOCATION_FAVORITES_TAB)) {
                    add(0, R.id.cab_create_shortcut, 6, org.fossify.commons.R.string.create_shortcut)
                }
                // in a group or the favorites only taking the contact out of it, deleting is left to the contact list
                if (location != LOCATION_GROUP_CONTACTS && location != LOCATION_FAVORITES_TAB) {
                    add(0, R.id.cab_delete, 5, org.fossify.commons.R.string.delete)
                }
            }

            setOnMenuItemClickListener { item ->
                if (!stillOwnsRow()) return@setOnMenuItemClickListener false
                when (item.itemId) {
                    R.id.cab_send_sms_to_contacts -> (activity as SimpleActivity).sendSmsToContact(contact, ::stillOwnsRow)
                    R.id.cab_add_to_favorites -> toggleFavorite(contact)
                    R.id.cab_edit -> activity.editContact(contact, config.mergeDuplicateContacts)
                    R.id.cab_share -> activity.shareContacts(arrayListOf(contact))
                    R.id.cab_remove -> runForContact(contact) { removeContacts() }
                    R.id.cab_delete -> confirmDeleteContact(contact)
                    R.id.cab_create_shortcut -> createShortcut(contact, ::stillOwnsRow)
                }
                true
            }
            show()
        }
    }

    private fun toggleFavorite(contact: Contact) {
        setFavorites(listOf(contact), if (contact.starred == 1) 0 else 1)
    }

    private fun confirmDeleteContact(contact: Contact) = confirmDeleteContacts(listOf(contact))

    /** Reuses the multi-select actions for a single contact. They read the selection right away, so it can be cleared after. */
    private fun runForContact(contact: Contact, action: () -> Unit) {
        selectedKeys.clear()
        selectedKeys.add(selectionKey(contact))
        action()
        selectedKeys.clear()
    }

    private fun editContact() {
        val contact = getItemWithKey(selectedKeys.first()) ?: return
        activity.editContact(contact, config.mergeDuplicateContacts)
    }

    private fun askConfirmDelete() = confirmDeleteContacts(getSelectedItems())

    private var deleteReviewPending = false

    private fun confirmDeleteContacts(selected: List<Contact>) {
        val contacts = selected.distinctBy { it.id to it.isPrivate() }
        if (contacts.isEmpty() || deleteReviewPending) return
        val names = if (contacts.size == 1) contacts.first().getNameToDisplay()
            else resources.getQuantityString(org.fossify.commons.R.plurals.delete_contacts, contacts.size, contacts.size)
        val question = String.format(resources.getString(org.fossify.commons.R.string.deletion_confirmation), names)
        deleteReviewPending = true
        ensureBackgroundThread {
            val verified = contacts.map { runCatching { activity.prepareContactDeletion(it) }.getOrNull() }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed || !activity.hasWindowFocus() || !contactRecycler.isAttachedToWindow ||
                    contactRecycler.adapter !== this) {
                    deleteReviewPending = false
                    return@runOnUiThread
                }
                if (verified.any { it == null }) {
                    deleteReviewPending = false
                    activity.toast(R.string.contacts_delete_review_again)
                    refreshListener?.refreshContacts(ALL_TABS_MASK)
                    return@runOnUiThread
                }
                val batch = ContactChangeBatch(verified.filterNotNull())
                var writing = false
                val dialog = showOwnedDpadConfirmation(activity, question) {
                    if (activity.isFinishing || activity.isDestroyed || !contactRecycler.isAttachedToWindow ||
                        contactRecycler.adapter !== this || !batch.begin()) return@showOwnedDpadConfirmation
                    writing = true
                    ensureBackgroundThread {
                        val result = batch.apply { activity.deleteConfirmedContact(it) }
                        activity.runOnUiThread {
                            deleteReviewPending = false
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            if (result.failed > 0) activity.toast(
                                if (result.saved == 0) R.string.contacts_delete_review_again else R.string.contacts_batch_partial
                            )
                            finishActMode()
                            refreshListener?.refreshContacts(ALL_TABS_MASK)
                        }
                    }
                }
                if (dialog == null) deleteReviewPending = false else dialog.setOnDismissListener {
                    if (!writing) deleteReviewPending = false
                }
            }
        }
    }

    // Removing from a group or favorites is not a contact deletion.
    private fun removeContacts() {
        val records = ArrayList(getSelectedItems())
        if (records.isEmpty()) return
        if (location == LOCATION_FAVORITES_TAB) {
            setFavorites(records, 0)
        } else if (location == LOCATION_GROUP_CONTACTS) {
            removeListener?.removeFromGroup(records)
            finishActMode()
        }
    }

    private fun addToFavorites() = setFavorites(getSelectedItems(), 1)

    private fun setFavorites(selected: List<Contact>, starred: Int) {
        val batch = ContactChangeBatch(selected.distinctBy { it.id to it.isPrivate() })
        if (batch.size == 0 || !batch.begin()) return
        ensureBackgroundThread {
            val result = batch.apply { activity.updateContactFavorite(it, starred) }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (result.failed > 0) activity.toast(
                    if (result.saved == 0) R.string.contact_favorite_failed else R.string.contacts_batch_partial
                )
                finishActMode()
                refreshListener?.refreshContacts(TAB_CONTACTS or TAB_FAVORITES)
            }
        }
    }

    private fun addToGroup() {
        val selected = getSelectedItems()
        if (selected.isEmpty()) return
        val keys = selectedKeys.toSet()
        val recordsByKey = contactItems.filter { selectedKeys.contains(selectionKey(it)) }.associateBy(::selectionKey)
        fun selectionStillCurrent(): Boolean {
            if (activity.isFinishing || activity.isDestroyed || !contactRecycler.isAttachedToWindow ||
                contactRecycler.adapter !== this || selectedKeys.toSet() != keys) return false
            return contactItems.filter { selectedKeys.contains(selectionKey(it)) }.let { current ->
                current.size == selected.size && current.all { recordsByKey[selectionKey(it)] === it }
            } && ((activity as? ContactProjectionOwner)?.currentListUsable()!=false)
        }

        var didOpen = false
        ContactsHelper(activity).getStoredGroups { groups ->
            val snapshot = groups.map { it.copy() }
            activity.runOnUiThread {
                if (didOpen || !selectionStillCurrent()) return@runOnUiThread
                didOpen = true
                fun addToGroup(id: Long) {
                    if (!selectionStillCurrent()) return
                    ensureBackgroundThread {
                        activity.addContactsToGroup(selected, id)
                        refreshListener?.refreshContacts(TAB_GROUPS)
                    }
                    finishActMode()
                }
                showAddContactsToGroupPicker(activity, snapshot, onExisting = ::addToGroup) {
                    if (selectionStillCurrent()) {
                        CreateNewGroupDialog(activity) { created -> created.id?.let(::addToGroup) }
                    }
                }
            }
        }
    }

    private fun shareContacts() {
        activity.shareContacts(getSelectedItems())
    }

    private fun sendSMSToContacts() {
        activity.sendSMSToContacts(getSelectedItems())
    }

    private fun sendEmailToContacts() {
        activity.sendEmailToContacts(getSelectedItems())
    }

    private fun createShortcut() {
        val contact = getSelectedItems().singleOrNull() ?: return
        val displayed=contactItems.firstOrNull { identity(it)==identity(contact) }
        createShortcut(contact) { displayed!=null && contactItems.filter { selectedKeys.contains(selectionKey(it)) }.singleOrNull()===displayed &&
            ((activity as? ContactProjectionOwner)?.currentListUsable()!=false) }
    }

    @SuppressLint("NewApi")
    private fun createShortcut(contact: Contact, stillSelected: () -> Boolean) {
        val manager = runCatching { activity.getSystemService(ShortcutManager::class.java) }.getOrNull()
        if (manager == null || !runCatching { manager.isRequestPinShortcutSupported }.getOrDefault(false)) {
            activity.toast(R.string.contacts_shortcut_unavailable)
            return
        }
        val request = shortcutRequests.next()
        val drawable = resources.getDrawable(R.drawable.shortcut_contact).mutate()
        getShortcutIcon(contact, drawable) { icon ->
            contactRecycler.post {
                val screenActive = shortcutRequests.isCurrent(request) &&
                    !activity.isDestroyed && !activity.isFinishing && activity.hasWindowFocus() &&
                    contactRecycler.isAttachedToWindow && contactRecycler.adapter === this
                if (!screenActive || !stillSelected()) return@post

                val accepted = runCatching {
                    val intent = Intent(activity, ViewContactActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        putExtra(CONTACT_ID, contact.id)
                        putExtra(IS_PRIVATE, contact.isPrivate())
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY
                    }
                    val shortcut = ShortcutInfo.Builder(activity, contact.hashCode().toString())
                        .setShortLabel(contact.getNameToDisplay())
                        .setIcon(icon)
                        .setIntent(intent)
                        .build()
                    manager.requestPinShortcut(shortcut, null)
                }.getOrDefault(false)
                if (!accepted) activity.toast(R.string.contacts_shortcut_unavailable)
            }
        }
    }

    private fun getShortcutIcon(contact: Contact, drawable: Drawable, callback: (Icon) -> Unit) {
        val layers = drawable as LayerDrawable
        layers.findDrawableByLayerId(R.id.shortcut_contact_background).applyColorFilter(baseConfig.appIconColor)
        val placeholder = BitmapDrawable(resources, SimpleContactsHelper(activity).getContactLetterIcon(contact.getNameToDisplay()))
        layers.setDrawableByLayerId(R.id.shortcut_contact_image, placeholder)
        val fallback = Icon.createWithBitmap(drawable.convertToBitmap())
        if (contact.photoUri.isEmpty() && contact.photo == null) {
            callback(fallback)
            return
        }

        ensureBackgroundThread {
            val icon = runCatching {
                val context = activity.applicationContext
                val requests = Glide.with(context)
                val size = context.resources.getDimension(org.fossify.commons.R.dimen.shortcut_size).toInt()
                val itemToLoad: Any? = contact.photoUri.ifEmpty { contact.photo }
                val pending = requests.asDrawable()
                    .load(itemToLoad)
                    .apply(RequestOptions().signature(ObjectKey(contact.getSignatureKey()))
                        .diskCacheStrategy(DiskCacheStrategy.RESOURCE).circleCrop())
                    .submit(size, size)
                try {
                    layers.setDrawableByLayerId(R.id.shortcut_contact_image, pending.get())
                    Icon.createWithBitmap(drawable.convertToBitmap())
                } finally {
                    requests.clear(pending)
                }
            }.getOrDefault(fallback)
            callback(icon)
        }
    }

    private fun getSelectedItems() = contactItems.filter { selectedKeys.contains(selectionKey(it)) }
        .mapTo(ArrayList()) { hydratedActions?.get(identity(it)) ?: it }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        if (!activity.isDestroyed && !activity.isFinishing) {
            Glide.with(activity).clear(holder.itemView.findViewById<ImageView>(org.fossify.commons.R.id.item_contact_image))
        }
    }

    private fun setupView(view: View, contact: Contact, holder: ViewHolder) {
        view.apply {
            if (viewType == VIEW_TYPE_GRID) setupViewBackground(activity) else applyShomerCard()
            applyDpadFocusHighlight()
            findViewById<ConstraintLayout>(org.fossify.commons.R.id.item_contact_frame)?.isSelected = selectedKeys.contains(selectionKey(contact))
            val fullName = contact.getNameToDisplay()
            findViewById<TextView>(org.fossify.commons.R.id.item_contact_name).text = if (textToHighlight.isEmpty()) fullName else {
                val normalizedFullName = fullName.normalizeString()
                val normalizedSearchText = textToHighlight.normalizeString()
                if (normalizedFullName.contains(normalizedSearchText, true)) {
                    fullName.highlightTextPart(textToHighlight, activity.shomerLook().match)
                } else {
                    fullName.highlightTextFromNumbers(textToHighlight, activity.shomerLook().match)
                }
            }

            findViewById<TextView>(org.fossify.commons.R.id.item_contact_name).apply {
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize * 0.94f)
            }

            if (findViewById<TextView>(org.fossify.commons.R.id.item_contact_number) != null) {
                val phoneNumberToUse = if (textToHighlight.isEmpty()) {
                    contact.phoneNumbers.firstOrNull()
                } else {
                    contact.phoneNumbers.firstOrNull { it.value.contains(textToHighlight) } ?: contact.phoneNumbers.firstOrNull()
                }
                val phoneNumberToFormat = phoneNumberToUse?.value ?: ""
                val numberText = if (config.formatPhoneNumbers) {
                    phoneNumberToFormat.formatPhoneNumber()
                } else {
                    phoneNumberToUse?.value ?: ""
                }
                findViewById<TextView>(org.fossify.commons.R.id.item_contact_number).apply {
                    text = if (textToHighlight.isEmpty()) numberText else numberText.highlightTextPart(textToHighlight, activity.shomerLook().match, false, true)
                    setTextColor(activity.shomerLook().dim)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize * 0.81f)
                }
            }

            findViewById<ImageView>(org.fossify.commons.R.id.item_contact_image).apply {
                beVisibleIf(showContactThumbnails)
                if (!showContactThumbnails) {
                    Glide.with(activity).clear(this)
                    setImageDrawable(null)
                }
                if (profileIconClick != null && viewType != VIEW_TYPE_GRID) {
                    setBackgroundResource(R.drawable.selector_clickable_circle)
                    setOnClickListener {
                        if (!actModeCallback.isSelectable) {
                            profileIconClick.invoke(contact)
                        } else {
                            holder.viewClicked(contact)
                        }
                    }
                    setOnLongClickListener {
                        holder.viewLongClicked()
                        true
                    }
                }
            }

            if (showContactThumbnails) {
                val placeholderImage = ShomerInitial(context, fullName)
                if (contact.photoUri.isEmpty() && contact.photo == null) {
                    val image=findViewById<ImageView>(org.fossify.commons.R.id.item_contact_image)
                    Glide.with(activity).clear(image)
                    image.setImageDrawable(placeholderImage)
                    val owner=activity as? ContactProjectionOwner
                    if(contact.isPrivate() && owner!=null) {
                        val token=view.getTag(R.id.dpad_contact_binding)
                        owner.loadPrivateListThumbnail(contact) { bitmap ->
                            if(token===view.getTag(R.id.dpad_contact_binding) && view.isAttachedToWindow &&
                                owner.currentListUsable() && showContactThumbnails) {
                                Glide.with(activity).load(bitmap).apply(RequestOptions.circleCropTransform())
                                    .diskCacheStrategy(DiskCacheStrategy.NONE).skipMemoryCache(true).into(image)
                            } else bitmap.recycle()
                        }
                    }
                } else {
                    val options = RequestOptions()
                        .signature(ObjectKey(contact.getSignatureKey()))
                        .diskCacheStrategy(if(contact.isPrivate()) DiskCacheStrategy.NONE else DiskCacheStrategy.RESOURCE)
                        .skipMemoryCache(contact.isPrivate())
                        .placeholder(placeholderImage)
                        .error(placeholderImage)
                        .centerCrop()

                    val itemToLoad: Any? = contact.thumbnailUri.ifEmpty { contact.photoUri }.ifEmpty { contact.photo }

                    Glide.with(activity)
                        .load(itemToLoad)
                        .apply(options)
                        .apply(RequestOptions.circleCropTransform())
                        .into(findViewById(org.fossify.commons.R.id.item_contact_image))
                }
            }

            val dragIcon = findViewById<ImageView>(org.fossify.commons.R.id.drag_handle_icon)
            if (enableDrag && textToHighlight.isEmpty()) {
                dragIcon.apply {
                    beVisibleIf(selectedKeys.isNotEmpty())
                    applyColorFilter(textColor)
                    setOnTouchListener { _, event ->
                        if (event.action == MotionEvent.ACTION_DOWN) {
                            startReorderDragListener?.requestDrag(holder)
                        }
                        false
                    }
                }
            } else {
                dragIcon.apply {
                    beGone()
                    setOnTouchListener(null)
                }
            }
        }
    }

    override fun onChange(position: Int) = contactItems.getOrNull(position)?.getBubbleText() ?: ""

    override fun onRowMoved(fromPosition: Int, toPosition: Int) {
        preparedRows.invalidate()
        activity.config.isCustomOrderSelected = true

        if (fromPosition < toPosition) {
            for (i in fromPosition until toPosition) {
                Collections.swap(contactItems, i, i + 1)
            }
        } else {
            for (i in fromPosition downTo toPosition + 1) {
                Collections.swap(contactItems, i, i - 1)
            }
        }

        notifyItemMoved(fromPosition, toPosition)
    }

    override fun onRowSelected(myViewHolder: ViewHolder?) {}

    override fun onRowClear(myViewHolder: ViewHolder?) {
        onDragEndListener?.invoke()
    }
}
