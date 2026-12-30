package com.shomer.contacts.activities

import com.shomer.contacts.helpers.MessageKeyTarget
import com.shomer.contacts.helpers.getContactSourcesWithLocal
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.ContactsContract
import android.graphics.Outline
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.RelativeLayout
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.FitCenter
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.request.RequestOptions
import com.shomer.contacts.dpad.showOwnedDpadConfirmation
import org.fossify.commons.dialogs.SelectAlarmSoundDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.contacts.*
import com.shomer.contacts.R
import com.shomer.contacts.App
import com.shomer.contacts.databinding.*
import com.shomer.contacts.dialogs.ChooseSocialDialog
import com.shomer.contacts.dialogs.ManageVisibleFieldsDialog
import com.shomer.contacts.dialogs.showDetailTextNumberPicker
import com.shomer.contacts.dialogs.showDetailEmailPicker
import com.shomer.contacts.extensions.*
import com.shomer.contacts.dpad.isMenuKey
import com.shomer.contacts.dpad.ReleaseKeyPress
import com.shomer.contacts.dpad.isFreshContactPress
import com.shomer.contacts.dpad.pageStep
import com.shomer.contacts.helpers.*
import java.util.Locale

open class ViewContactActivity : ContactActivity(), MessageKeyTarget {
    protected open val externalContactEntry = false
    private val loadGeneration = ContactLoadGeneration()
    private val socialRequest = ContactLoadGeneration()
    private val detailWriteGate = ContactWriteGate()
    private var wasEditLaunched = false
    private var duplicateContacts = ArrayList<Contact>()
    private var contactSources = ArrayList<ContactSource>()
    private var showFields = 0
    private var fullContact: Contact? = null    // contact with all fields filled from duplicates
    private var duplicateInitialized = false
    private var wasNavigatedByKeys = false
    private var focusTopOnReturn = false
    private var isMovingFocus = false
    private var lastArrowKeyTime = 0L
    private val mergeDuplicate: Boolean get() = !externalContactEntry && config.mergeDuplicateContacts
    private val binding by viewBinding(ActivityViewContactBinding::inflate)

    companion object {
        internal const val VERIFIED_DETAIL_TOKEN = "verified_detail_ticket"
        private const val ARROW_FOCUS_WINDOW_MS = 300L
        private const val DPAD_DIVIDER_TAG = "dpad_divider"
        private const val DPAD_DIVIDER_COLOR = 0x33808080
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        if (checkAppSideloading()) {
            return
        }

        // the bottom inset shrinks the scroll view instead of padding it: Android's ScrollView ignores its padding when
        // it scrolls to the focused row, the last row (Save) ended up under the navigation bar
        setupEdgeToEdge(padTopSystem = listOf(binding.contactScrollview), padBottomSystem = listOf(binding.contactWrapper))

        showFields = config.showContactFields
        setupMenu()
        setupDpadRows()
    }

    override fun onResume() {
        super.onResume()
        if (focusTopOnReturn) {
            // coming back from the editor, the focus starts on the first item again
            focusTopOnReturn = false
            wasNavigatedByKeys = false
        }
        if (externalContactEntry) {
            handlePermission(PERMISSION_READ_CONTACTS) {
                if (it) {
                    initContact()
                } else {
                    toast(org.fossify.commons.R.string.no_contacts_permission)
                    finish()
                }
            }
        } else {
            initContact()
        }
    }

    override fun onBackPressedCompat(): Boolean {
        return if (binding.contactPhotoBig.alpha == 1f) {
            hideBigContactPhoto()
            true
        } else {
            false
        }
    }

    private fun setupMenu() {
        binding.contactToolbar.menu.apply {
            findItem(R.id.share).setOnMenuItemClickListener {
                if (fullContact != null) {
                    shareContact(fullContact!!)
                }
                true
            }

            findItem(R.id.edit).setOnMenuItemClickListener {
                if (contact != null) {
                    launchEditContact(contact!!, false)
                }
                true
            }

            findItem(R.id.open_with).setOnMenuItemClickListener {
                openWith()
                true
            }

            findItem(R.id.delete).setOnMenuItemClickListener {
                deleteContactWithMergeLogic()
                true
            }

            findItem(R.id.manage_visible_fields).setOnMenuItemClickListener {
                ManageVisibleFieldsDialog(this@ViewContactActivity) {
                    showFields = config.showContactFields
                    initContact()
                }
                true
            }
        }

        binding.contactToolbar.setNavigationOnClickListener {
            finish()
        }
    }

    private fun initContact() {
        if (isDestroyed || isFinishing || deleteGate.active) return
        val request = loadGeneration.next()
        val requestIntent = intent
        // Only the non-exported internal viewer can redeem the one-use RAM ticket.
        if(!externalContactEntry && requestIntent.hasExtra(VERIFIED_DETAIL_TOKEN)) {
            val token=requestIntent.getLongExtra(VERIFIED_DETAIL_TOKEN,0L)
            requestIntent.removeExtra(VERIFIED_DETAIL_TOKEN)
            val fresh=(application as App).contactLists.takeVerifiedDetail(token,
                requestIntent.getIntExtra(CONTACT_ID,0),requestIntent.getBooleanExtra(IS_PRIVATE,false))
            if(fresh!=null) {
                acceptLoadedContact(fresh)
                return
            }
        }
        ensureBackgroundThread {
            val loaded = runCatching {
                val helper = ContactsHelper(this)
                if (!externalContactEntry) {
                    val rawId = requestIntent.getIntExtra(CONTACT_ID, 0)
                    if (rawId > 0) helper.getContactWithId(rawId, requestIntent.getBooleanExtra(IS_PRIVATE, false)) else null
                } else {
                    val action = requestIntent.action
                    val data = requestIntent.data ?: return@runCatching null
                    val segments = data.pathSegments
                    if (action != Intent.ACTION_VIEW && action != ContactsContract.QuickContact.ACTION_QUICK_CONTACT &&
                        action != "com.android.contacts.action.QUICK_CONTACT") return@runCatching null
                    if (!isPublicContactReference(data.scheme, data.authority, segments)) return@runCatching null

                    val lookup = segments.getOrNull(1) == "lookup"
                    val byKey = if (lookup) getLookupKeyFromUri(data)?.let(helper::getContactWithLookupKey) else null
                    if (byKey != null && !byKey.isPrivate()) {
                        byKey
                    } else {
                        val rawId = when {
                            segments.first() == "raw_contacts" -> segments.last().toIntOrNull() ?: 0
                            lookup -> getLookupUriRawId(data)
                            else -> getContactUriRawId(data)
                        }
                        if (rawId > 0) helper.getContactWithId(rawId, false) else null
                    }
                }
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed || isFinishing || !loadGeneration.isCurrent(request) || deleteGate.active) return@runOnUiThread
                if (loaded == null) {
                    if (!wasEditLaunched) toast(R.string.contact_unavailable)
                    finish()
                } else {
                    acceptLoadedContact(loaded)
                }
            }
        }
    }

    private fun acceptLoadedContact(loaded: Contact) {
        contact = loaded
        fullContact = loaded.copy()
        duplicateContacts = arrayListOf()
        duplicateInitialized = false
        contactSources = arrayListOf()
        binding.contactSourcesHolder.removeAllViews()
        binding.contactSourcesHolder.beGone()
        binding.contactSourcesImage.beGone()
        gotContact()
    }

    private fun gotContact() {
        if (isDestroyed || isFinishing) {
            return
        }

        binding.contactScrollview.beVisible()
        setupViewContact()
        binding.contactSendEmail.beVisibleIf(contact!!.emails.isNotEmpty())

        if (contact!!.photoUri.isEmpty() && contact!!.photo == null) {
            showPhotoPlaceholder(binding.contactPhoto)
            binding.contactPhotoBottomShadow.beGone()
        } else {
            updateContactPhoto(contact!!.photoUri, binding.contactPhoto, binding.contactPhotoBottomShadow, contact!!.photo)
            val options = RequestOptions()
                .transform(FitCenter(), RoundedCorners(resources.getDimension(org.fossify.commons.R.dimen.normal_margin).toInt()))

            binding.contactPhoto.setOnClickListener {
                // Large preview is not part of first render.
                Glide.with(this)
                    .load(contact?.photo ?: currentContactPhotoPath)
                    .apply(options)
                    .into(binding.contactPhotoBig)
                binding.contactPhotoBig.alpha = 0f
                binding.contactPhotoBig.beVisible()
                binding.contactPhotoBig.animate().alpha(1f).start()
            }

            binding.contactPhotoBig.setOnClickListener {
                hideBigContactPhoto()
            }
        }

        val textColor = getProperTextColor()
        arrayOf(
            binding.contactNameImage, binding.contactNumbersImage, binding.contactEmailsImage, binding.contactAddressesImage, binding.contactImsImage,
            binding.contactEventsImage, binding.contactSourceImage, binding.contactNotesImage, binding.contactRingtoneImage, binding.contactOrganizationImage,
            binding.contactWebsitesImage, binding.contactGroupsImage
        ).forEach {
            it.applyColorFilter(textColor)
        }

        binding.contactSendSms.setOnClickListener {
            val displayed = fullContact ?: return@setOnClickListener
            val numbers = displayed.phoneNumbers
            showDetailTextNumberPicker(this, numbers, { stillDisplayingNumbers(displayed, numbers) }) {
                launchSendSMSIntent(it)
            }
        }
        binding.contactStartCall.setOnClickListener {
            val displayed = fullContact ?: return@setOnClickListener
            val numbers = displayed.phoneNumbers
            if (numbers.isNotEmpty()) {
                tryInitiateCall(displayed) { selected ->
                    if (stillDisplayingNumbers(displayed, numbers)) startCallIntent(selected)
                }
            }
        }
        binding.contactSendEmail.setOnClickListener {
            val displayed = contact ?: return@setOnClickListener
            val addresses = displayed.emails.map { it.value }
            showDetailEmailPicker(this, addresses, {
                contact === displayed && !deleteGate.active && displayed.emails.map { it.value } == addresses
            }) { sendEmailIntent(it) }
        }

        binding.contactSendSms.setOnLongClickListener { toast(org.fossify.commons.R.string.send_sms); true; }
        binding.contactStartCall.setOnLongClickListener { toast(org.fossify.commons.R.string.call_contact); true; }
        binding.contactSendEmail.setOnLongClickListener { toast(org.fossify.commons.R.string.send_email); true; }

        updateTextColors(binding.contactScrollview)
        binding.contactToolbar.menu.findItem(R.id.open_with).isVisible = contact?.isPrivate() == false
        updateDpadViews()
    }

    /** Action rows replace the icons over the photo and the toolbar menu, all reachable with up/down. */
    private fun setupDpadRows() {
        binding.dpadRowCall.setOnClickListener { binding.contactStartCall.performClick() }
        binding.dpadRowSms.setOnClickListener { binding.contactSendSms.performClick() }
        binding.dpadRowEmail.setOnClickListener { binding.contactSendEmail.performClick() }
        binding.dpadRowFavorite.setOnClickListener {
            ContactsChanges.pending = true
            binding.contactToggleFavorite.performClick()
            updateFavoriteLabel()
        }
        binding.dpadRowEdit.setOnClickListener { performMenuAction(R.id.edit) }
        binding.dpadRowShare.setOnClickListener { performMenuAction(R.id.share) }
        binding.dpadRowDelete.setOnClickListener { performMenuAction(R.id.delete) }

        dpadRows().forEach { it.applyDpadFocusHighlight() }
        keepFocusOnClear()
        binding.contactPhoto.apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
        }
    }

    private fun createDpadDivider() = View(this).apply {
        tag = DPAD_DIVIDER_TAG
        setBackgroundColor(DPAD_DIVIDER_COLOR)
        val margin = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.normal_margin)
        val vertical = resources.getDimensionPixelSize(org.fossify.commons.R.dimen.small_margin)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, resources.displayMetrics.density.toInt().coerceAtLeast(1)).apply {
            setMargins(margin, vertical, margin, vertical)
        }
    }

    /**
     * The focus only moves with the arrow keys or from our own code. Anything else, e.g. Commons' hideKeyboard()
     * clearing it before opening the editor, would move it to the first element for a moment (a visible flash),
     * so it's put back right away on the element that had it.
     */
    private fun keepFocusOnClear() {
        var lastFocused: View? = null
        binding.root.viewTreeObserver.addOnGlobalFocusChangeListener { _, newFocus ->
            val previous = lastFocused
            val isArrowMove = SystemClock.uptimeMillis() - lastArrowKeyTime < ARROW_FOCUS_WINDOW_MS
            if (!isMovingFocus && !isArrowMove && newFocus != null && previous != null && previous != newFocus &&
                previous.isShown && previous.isFocusable
            ) {
                moveFocus(previous)
                return@addOnGlobalFocusChangeListener
            }
            if (newFocus != null) {
                lastFocused = newFocus
            }
        }
    }

    private fun moveFocus(view: View) {
        isMovingFocus = true
        try {
            view.requestFocusFromTouch()
        } finally {
            isMovingFocus = false
        }
    }

    private fun dpadRows() = listOf(
        binding.dpadRowCall, binding.dpadRowSms, binding.dpadRowEmail, binding.dpadRowFavorite,
        binding.dpadRowEdit, binding.dpadRowShare, binding.dpadRowDelete
    )

    private fun performMenuAction(itemId: Int) {
        binding.contactToolbar.menu.performIdentifierAction(itemId, 0)
    }

    private fun updateFavoriteLabel() {
        val isStarred = binding.contactToggleFavorite.tag == 1
        binding.dpadFavoriteLabel.setText(if (isStarred) org.fossify.commons.R.string.remove_from_favorites else org.fossify.commons.R.string.add_to_favorites)
    }

    private fun updateDpadViews() {
        if (contact == null) {
            return
        }

        binding.dpadHeaderName.text = contact!!.getNameToDisplay()
        binding.dpadRowSms.beVisibleIf(binding.contactSendSms.isVisible)
        binding.dpadRowEmail.beVisibleIf(binding.contactSendEmail.isVisible)
        binding.dpadRowFavorite.beVisibleIf(binding.contactToggleFavorite.isVisible)
        updateFavoriteLabel()

        val textColor = getProperTextColor()
        binding.dpadHeaderName.setTextColor(textColor)
        listOf(
            binding.contactStartCall, binding.contactSendSms, binding.contactSendEmail, binding.contactToggleFavorite,
            binding.dpadEditIcon, binding.dpadShareIcon, binding.dpadDeleteIcon
        ).forEach { it.applyColorFilter(textColor) }

        // the photo isn't a D-pad stop
        binding.contactPhoto.isFocusable = false

        // every shown value (numbers, emails, …) is its own stop for up/down
        listOf(
            binding.contactNumbersHolder, binding.contactEmailsHolder, binding.contactAddressesHolder, binding.contactImsHolder,
            binding.contactEventsHolder, binding.contactWebsitesHolder, binding.contactGroupsHolder, binding.contactSourcesHolder
        ).forEach { holder ->
            for (i in 0 until holder.childCount) {
                holder.getChildAt(i).takeIf { it.tag != DPAD_DIVIDER_TAG }?.apply {
                    isFocusable = true
                    applyDpadFocusHighlight()
                }
            }
        }

        listOf(binding.contactNotes, binding.contactRingtone, binding.contactOrganizationCompany, binding.contactOrganizationJobPosition).forEach {
            it.isFocusable = true
            it.applyDpadFocusHighlight()
        }

        // start on the first phone number, the numbers are filled in a bit after the rest
        val focused = currentFocus
        val firstNumber = binding.contactNumbersHolder.takeIf { it.isVisible && it.childCount > 0 }?.getChildAt(0)
        // the ScrollView itself takes the focus when the rows aren't there yet
        val hasRealFocus = focused != null && focused.isShown && focused != binding.contactScrollview
        if (!hasRealFocus || (!wasNavigatedByKeys && firstNumber != null && focused != firstNumber)) {
            (firstNumber ?: dpadRows().firstOrNull { it.isVisible })?.let { moveFocus(it) }
        }
    }

    private val menuKeyPress = ReleaseKeyPress()
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            menuKeyPress.cancel()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isBigPhotoShown = binding.contactPhotoBig.isVisible
        if (isMenuKey(event.keyCode)) {
            // open on key up, otherwise the popup gets the key up and stops reacting to keys
            if (menuKeyPress.handle(event, contact != null)) {
                showMoreMenu()
            }
            return true
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            wasNavigatedByKeys = true
            if (event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) {
                lastArrowKeyTime = SystemClock.uptimeMillis()
            }
        }

        if (event.action == KeyEvent.ACTION_DOWN && contact != null && !isBigPhotoShown) {
            // up/down: next value if it's near, else scroll a fixed step (long notes, addresses)
            if (binding.contactScrollview.pageStep(event)) {
                return true
            }

            when (event.keyCode) {
                KeyEvent.KEYCODE_CALL -> {
                    if (!isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) return true
                    val number = getFocusedPhoneNumberView()
                    when {
                        number != null -> number.performClick()
                        binding.contactStartCall.isVisible -> binding.contactStartCall.performClick()
                        else -> return super.dispatchKeyEvent(event)
                    }
                    return true
                }

                KeyEvent.KEYCODE_POUND -> {
                    if (!isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) return true
                    return messageNumber() || super.dispatchKeyEvent(event)
                }

            }
        }

        return super.dispatchKeyEvent(event)
    }

    /** The picked number, else the contact's (asking when there are several without a default). */
    private fun messageNumber(): Boolean {
        val number = getFocusedPhoneNumberView()?.tag as? String
        when {
            number != null -> launchSendSMSIntent(number)
            binding.contactSendSms.isVisible -> binding.contactSendSms.performClick()
            else -> return false
        }
        return true
    }

    /** The Messages key: a message to the number the green key would call. */
    override fun onMessageKey(): Boolean = contact != null && !binding.contactPhotoBig.isVisible && messageNumber()

    private fun getFocusedPhoneNumberView(): View? {
        val focused = currentFocus ?: return null
        return focused.takeIf { it.parent == binding.contactNumbersHolder }
    }

    private fun showMoreMenu() {
        this.dpadPopupMenu(binding.dpadHeaderName).apply {
            inflate(R.menu.menu_view_contact)
            menu.findItem(R.id.open_with).isVisible = contact?.isPrivate() == false
            setOnMenuItemClickListener {
                performMenuAction(it.itemId)
                true
            }
            show()
        }
    }

    private fun setupViewContact() {
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        setupFavorite()
        setupNames()

        // show the contact's own numbers etc. right away, accounts and merged duplicates are filled in once loaded
        setupContactDetails()

        val displayedContact = contact ?: return
        getContactSourcesWithLocal { sources ->
            runOnUiThread {
                if (contact !== displayedContact || isFinishing || isDestroyed) return@runOnUiThread
                contactSources = sources
                setupContactSources()
                updateTextColors(binding.contactSourcesHolder)
                updateDpadViews()
            }
        }

        if (mergeDuplicate) {
            getDuplicateContacts(displayedContact, false) { duplicates ->
                runOnUiThread {
                    if (contact !== displayedContact || isFinishing || isDestroyed) return@runOnUiThread
                    duplicateContacts = duplicates
                    duplicateInitialized = true
                    // Empty matches are the common case: do not inflate every
                    // detail row and restart focus for an identical list.
                    if(duplicates.isNotEmpty()) setupContactDetails()
                }
            }
        }
    }

    private fun setupContactDetails() {
        if (isFinishing || isDestroyed || contact == null) {
            return
        }

        setupPhoneNumbers()
        setupEmails()
        setupAddresses()
        setupIMs()
        setupEvents()
        setupWebsites()
        setupGroups()
        setupContactSources()
        setupNotes()
        setupRingtone()
        setupOrganization()
        updateTextColors(binding.contactScrollview)
        updateDpadViews()
    }

    private fun launchEditContact(contact: Contact, editExactContact: Boolean) {
        if (detailWriteGate.active || deleteGate.active) return
        wasEditLaunched = true
        focusTopOnReturn = true
        duplicateInitialized = false
        if (editExactContact) {
            editContact(contact)
        } else {
            editContact(contact, config.mergeDuplicateContacts)
        }
    }

    private fun openWith() {
        if (contact != null) {
            val uri = getContactPublicUri(contact!!)
            launchViewContactIntent(uri)
        }
    }

    private fun setupFavorite() {
        binding.contactToggleFavorite.apply {
            beVisible()
            tag = contact!!.starred
            setImageDrawable(getStarDrawable(tag == 1))

            setOnClickListener {
                val target = contact ?: return@setOnClickListener
                if (deleteGate.active) return@setOnClickListener
                if (!target.isPrivate() && !hasContactPermissions()) {
                    toast(R.string.contact_write_permission_required)
                    return@setOnClickListener
                }
                if (!detailWriteGate.begin()) return@setOnClickListener
                val newIsStarred = if (target.starred == 1) 0 else 1
                ensureBackgroundThread {
                    val saved = runCatching { updateContactFavorite(target, newIsStarred) }.getOrDefault(false)
                    runOnUiThread {
                        detailWriteGate.finish()
                        if (saved) ContactsChanges.pending = true
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (!saved) {
                            toast(R.string.contact_favorite_failed)
                        } else if (contact === target) {
                            target.starred = newIsStarred
                            tag = newIsStarred
                            setImageDrawable(getStarDrawable(newIsStarred == 1))
                        } else {
                            initContact()
                        }
                    }
                }
            }

            setOnLongClickListener { toast(R.string.toggle_favorite); true; }
        }
    }

    private fun setupNames() {
        var displayName = contact!!.getNameToDisplay()
        if (contact!!.nickname.isNotEmpty()) {
            displayName += " (${contact!!.nickname})"
        }

        val showNameFields = showFields and SHOW_PREFIX_FIELD != 0 || showFields and SHOW_FIRST_NAME_FIELD != 0 || showFields and SHOW_MIDDLE_NAME_FIELD != 0 ||
            showFields and SHOW_SURNAME_FIELD != 0 || showFields and SHOW_SUFFIX_FIELD != 0

        binding.contactName.text = displayName
        binding.contactName.copyOnLongClick(displayName)
        binding.contactName.beVisibleIf(displayName.isNotEmpty() && !contact!!.isABusinessContact() && showNameFields)
        binding.contactNameImage.beInvisibleIf(binding.contactName.isGone())
    }

    private fun stillDisplayingNumbers(displayed: Contact, numbers: List<PhoneNumber>) =
        !isDestroyed && !isFinishing && !deleteGate.active && fullContact === displayed && displayed.phoneNumbers == numbers

    private fun setupPhoneNumbers() {
        val displayed = fullContact ?: return
        val own = contact?.phoneNumbers ?: return
        val merged = if (mergeDuplicate) duplicateContacts.flatMap { it.phoneNumbers } else emptyList()
        val phoneNumbers = detailPhoneNumbers(own, merged)
        displayed.phoneNumbers = ArrayList(phoneNumbers)
        binding.contactNumbersHolder.removeAllViews()

        if (phoneNumbers.isNotEmpty() && showFields and SHOW_PHONE_NUMBERS_FIELD != 0) {
            phoneNumbers.forEach { phoneNumber ->
                ItemViewPhoneNumberBinding.inflate(layoutInflater, binding.contactNumbersHolder, false).apply {
                    binding.contactNumbersHolder.addView(root)
                    if (config.formatPhoneNumbers) {
                        contactNumber.text = phoneNumber.value.formatPhoneNumber()
                    } else {
                        contactNumber.text = phoneNumber.value
                    }
                    contactNumberType.text = getPhoneNumberTypeText(phoneNumber.type, phoneNumber.label)
                    root.copyOnLongClick(phoneNumber.value)
                    root.tag = phoneNumber.value

                    root.setOnClickListener {
                        if (config.showCallConfirmation) {
                            val target = contact
                            showOwnedDpadConfirmation(this@ViewContactActivity, getString(R.string.contacts_open_dial_preview, phoneNumber.value)) {
                                if (contact === target && root.isAttachedToWindow) startCallIntent(phoneNumber.value)
                            }
                        } else {
                            startCallIntent(phoneNumber.value)
                        }
                    }

                    // a small star marks the default number, only when there are more numbers to choose from
                    defaultToggleIcon.isVisible = phoneNumber.isPrimary && phoneNumbers.size > 1
                    defaultToggleIcon.applyColorFilter(getProperTextColor())
                    val starSize = resources.getDimensionPixelSize(R.dimen.dpad_default_number_star_size)
                    defaultToggleIcon.layoutParams = defaultToggleIcon.layoutParams.apply {
                        width = starSize
                        height = starSize
                    }
                    defaultToggleIcon.setPadding(0, 0, 0, 0)
                }
            }
            binding.contactNumbersImage.beVisible()
            binding.contactNumbersHolder.beVisible()
        } else {
            binding.contactNumbersImage.beGone()
            binding.contactNumbersHolder.beGone()
        }

        // The keypad fallback and action row use the same targets as the displayed number list.
        binding.contactSendSms.beVisibleIf(phoneNumbers.isNotEmpty())
        binding.contactStartCall.beVisibleIf(phoneNumbers.isNotEmpty())
    }

    // a contact cannot have different emails per contact source. Such contacts are handled as separate ones, not duplicates of each other
    private fun setupEmails() {
        binding.contactEmailsHolder.removeAllViews()
        val displayed = contact ?: return
        val emails = displayed.emails
        if (emails.isNotEmpty() && showFields and SHOW_EMAILS_FIELD != 0) {
            emails.forEach {
                ItemViewEmailBinding.inflate(layoutInflater, binding.contactEmailsHolder, false).apply {
                    val email = it
                    binding.contactEmailsHolder.addView(root)
                    val address = email.value
                    contactEmail.text = address
                    contactEmailType.text = getEmailTypeText(email.type, email.label)
                    root.copyOnLongClick(address)

                    root.setOnClickListener {
                        if (root.isAttachedToWindow && !isFinishing && !isDestroyed && !deleteGate.active &&
                            contact === displayed && displayed.emails.any { it.value == address }) {
                            sendEmailIntent(address)
                        }
                    }
                }
            }
            binding.contactEmailsImage.beVisible()
            binding.contactEmailsHolder.beVisible()
        } else {
            binding.contactEmailsImage.beGone()
            binding.contactEmailsHolder.beGone()
        }
    }

    private fun setupAddresses() {
        var addresses = contact!!.addresses.toMutableSet() as LinkedHashSet<Address>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                addresses.addAll(it.addresses)
            }
        }

        addresses = addresses.sortedBy { it.type }.toMutableSet() as LinkedHashSet<Address>
        fullContact!!.addresses = addresses.toMutableList() as ArrayList<Address>
        binding.contactAddressesHolder.removeAllViews()

        if (addresses.isNotEmpty() && showFields and SHOW_ADDRESSES_FIELD != 0) {
            addresses.forEach {
                ItemViewAddressBinding.inflate(layoutInflater, binding.contactAddressesHolder, false).apply {
                    val address = it
                    binding.contactAddressesHolder.addView(root)
                    contactAddress.text = address.value
                    contactAddressType.text = getAddressTypeText(address.type, address.label)
                    root.copyOnLongClick(address.value)

                    root.setOnClickListener {
                        sendAddressIntent(address.value)
                    }
                }
            }
            binding.contactAddressesImage.beVisible()
            binding.contactAddressesHolder.beVisible()
        } else {
            binding.contactAddressesImage.beGone()
            binding.contactAddressesHolder.beGone()
        }
    }

    private fun setupIMs() {
        var IMs = contact!!.IMs.toMutableSet() as LinkedHashSet<IM>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                IMs.addAll(it.IMs)
            }
        }

        IMs = IMs.sortedBy { it.type }.toMutableSet() as LinkedHashSet<IM>
        fullContact!!.IMs = IMs.toMutableList() as ArrayList<IM>
        binding.contactImsHolder.removeAllViews()

        if (IMs.isNotEmpty() && showFields and SHOW_IMS_FIELD != 0) {
            IMs.forEach {
                ItemViewImBinding.inflate(layoutInflater, binding.contactImsHolder, false).apply {
                    val IM = it
                    binding.contactImsHolder.addView(root)
                    contactIm.text = IM.value
                    contactImType.text = getIMTypeText(IM.type, IM.label)
                    root.copyOnLongClick(IM.value)
                }
            }
            binding.contactImsImage.beVisible()
            binding.contactImsHolder.beVisible()
        } else {
            binding.contactImsImage.beGone()
            binding.contactImsHolder.beGone()
        }
    }

    private fun setupEvents() {
        var events = contact!!.events.toMutableSet() as LinkedHashSet<Event>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                events.addAll(it.events)
            }
        }

        events = events.sortedBy { it.type }.toMutableSet() as LinkedHashSet<Event>
        fullContact!!.events = events.toMutableList() as ArrayList<Event>
        binding.contactEventsHolder.removeAllViews()

        if (events.isNotEmpty() && showFields and SHOW_EVENTS_FIELD != 0) {
            events.forEach {
                ItemViewEventBinding.inflate(layoutInflater, binding.contactEventsHolder, false).apply {
                    binding.contactEventsHolder.addView(root)
                    it.value.getDateTimeFromDateString(true, contactEvent)
                    contactEventType.setText(getEventTextId(it.type))
                    root.copyOnLongClick(it.value)
                }
            }
            binding.contactEventsImage.beVisible()
            binding.contactEventsHolder.beVisible()
        } else {
            binding.contactEventsImage.beGone()
            binding.contactEventsHolder.beGone()
        }
    }

    private fun setupWebsites() {
        var websites = contact!!.websites.toMutableSet() as LinkedHashSet<String>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                websites.addAll(it.websites)
            }
        }

        websites = websites.sorted().toMutableSet() as LinkedHashSet<String>
        fullContact!!.websites = websites.toMutableList() as ArrayList<String>
        binding.contactWebsitesHolder.removeAllViews()

        if (websites.isNotEmpty() && showFields and SHOW_WEBSITES_FIELD != 0) {
            websites.forEach {
                val url = it
                ItemWebsiteBinding.inflate(layoutInflater, binding.contactWebsitesHolder, false).apply {
                    binding.contactWebsitesHolder.addView(root)
                    contactWebsite.text = url
                    root.copyOnLongClick(url)

                    root.setOnClickListener {
                        openWebsiteIntent(url)
                    }
                }
            }
            binding.contactWebsitesImage.beVisible()
            binding.contactWebsitesHolder.beVisible()
        } else {
            binding.contactWebsitesImage.beGone()
            binding.contactWebsitesHolder.beGone()
        }
    }

    private fun setupGroups() {
        var groups = contact!!.groups.toMutableSet() as LinkedHashSet<Group>

        if (mergeDuplicate) {
            duplicateContacts.forEach {
                groups.addAll(it.groups)
            }
        }

        groups = groups.sortedBy { it.title }.toMutableSet() as LinkedHashSet<Group>
        fullContact!!.groups = groups.toMutableList() as ArrayList<Group>
        binding.contactGroupsHolder.removeAllViews()

        if (groups.isNotEmpty() && showFields and SHOW_GROUPS_FIELD != 0) {
            groups.forEach {
                ItemViewGroupBinding.inflate(layoutInflater, binding.contactGroupsHolder, false).apply {
                    val group = it
                    binding.contactGroupsHolder.addView(root)
                    contactGroup.text = group.title
                    root.copyOnLongClick(group.title)
                }
            }
            binding.contactGroupsImage.beVisible()
            binding.contactGroupsHolder.beVisible()
        } else {
            binding.contactGroupsImage.beGone()
            binding.contactGroupsHolder.beGone()
        }
    }

    private fun setupContactSources() {
        if (contactSources.isEmpty()) {
            return
        }

        binding.contactSourcesHolder.removeAllViews()
        if (showFields and SHOW_CONTACT_SOURCE_FIELD != 0) {
            var sources = HashMap<Contact, String>()
            sources[contact!!] = getPublicContactSourceSync(contact!!.source, contactSources)

            if (mergeDuplicate) {
                duplicateContacts.forEach {
                    sources[it] = getPublicContactSourceSync(it.source, contactSources)
                }
            }

            if (sources.size > 1) {
                sources = sources.toList().sortedBy { (key, value) -> value.lowercase(Locale.getDefault()) }.toMap() as LinkedHashMap<Contact, String>
            }

            val messengerRows = ArrayList<View>()
            val storageRows = ArrayList<View>()
            for ((key, value) in sources) {
                ItemViewContactSourceBinding.inflate(layoutInflater, binding.contactSourcesHolder, false).apply {
                    contactSource.text = if (value == "") getString(R.string.phone_storage) else value
                    contactSource.copyOnLongClick(value)
                    binding.contactSourcesHolder.addView(root)

                    contactSource.setOnClickListener {
                        launchEditContact(key, true)
                    }

                    if (value.lowercase(Locale.getDefault()) == WHATSAPP) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(WHATSAPP_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id, root)
                        }
                    }

                    if (value.lowercase(Locale.getDefault()) == SIGNAL) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(SIGNAL_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id, root)
                        }
                    }

                    if (value.lowercase(Locale.getDefault()) == VIBER) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(VIBER_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id, root)
                        }
                    }

                    if (value.lowercase(Locale.getDefault()) == TELEGRAM) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(TELEGRAM_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id, root)
                        }
                    }

                    if (value.lowercase(Locale.getDefault()) == THREEMA) {
                        contactSourceImage.setImageDrawable(getPackageDrawable(THREEMA_PACKAGE))
                        contactSourceImage.beVisible()
                        contactSourceImage.setOnClickListener {
                            showSocialActions(key.id, root)
                        }
                    }

                    // the whole row is one D-pad stop: messenger accounts open the app's call/chat actions,
                    // others edit that exact copy of the contact
                    val isMessenger = contactSourceImage.hasOnClickListeners()
                    if (!isMessenger) {
                        // storage accounts (DEVICE, Google…) get a storage icon, messenger apps keep theirs
                        contactSourceImage.setImageResource(org.fossify.commons.R.drawable.ic_save_vector)
                        contactSourceImage.applyColorFilter(getProperTextColor())
                    }
                    (if (isMessenger) messengerRows else storageRows).add(root)
                    root.copyOnLongClick(value)
                    root.setOnClickListener {
                        if (isMessenger) {
                            showSocialActions(key.id, root)
                        } else {
                            launchEditContact(key, true)
                        }
                    }
                }
            }

            // messenger apps first, then a separator and the storage accounts at the very end
            binding.contactSourcesHolder.apply {
                removeAllViews()
                messengerRows.forEach { addView(it) }
                if (messengerRows.isNotEmpty() && storageRows.isNotEmpty()) {
                    addView(createDpadDivider())
                }
                storageRows.forEach { addView(it) }
            }

            // every account row has its own icon in the icon column
            binding.contactSourceImage.beGone()
            binding.contactSourcesHolder.beVisible()
        } else {
            binding.contactSourceImage.beGone()
            binding.contactSourcesHolder.beGone()
        }
    }

    private fun setupNotes() {
        val notes = contact!!.notes
        if (notes.isNotEmpty() && showFields and SHOW_NOTES_FIELD != 0) {
            binding.contactNotes.text = notes
            binding.contactNotesImage.beVisible()
            binding.contactNotes.beVisible()
            binding.contactNotes.copyOnLongClick(notes)
        } else {
            binding.contactNotesImage.beGone()
            binding.contactNotes.beGone()
        }
    }

    private fun setupRingtone() {
        if (showFields and SHOW_RINGTONE_FIELD != 0) {
            binding.contactRingtoneImage.beVisible()
            binding.contactRingtone.beVisible()

            val ringtone = contact!!.ringtone
            if (ringtone?.isEmpty() == true) {
                binding.contactRingtone.text = getString(org.fossify.commons.R.string.no_sound)
            } else if (ringtone?.isNotEmpty() == true && ringtone != getDefaultRingtoneUri().toString()) {
                if (ringtone == SILENT) {
                    binding.contactRingtone.text = getString(org.fossify.commons.R.string.no_sound)
                } else {
                    binding.contactRingtone.text = getRingtoneTitle(Uri.parse(ringtone))
                }
            } else {
                binding.contactRingtoneImage.beGone()
                binding.contactRingtone.beGone()
                return
            }

            binding.contactRingtone.copyOnLongClick(binding.contactRingtone.text.toString())

            binding.contactRingtone.setOnClickListener {
                val ringtonePickerIntent = getRingtonePickerIntent()
                try {
                    startActivityForResult(ringtonePickerIntent, INTENT_SELECT_RINGTONE)
                } catch (e: Exception) {
                    val currentRingtone = contact!!.ringtone ?: getDefaultAlarmSound(RingtoneManager.TYPE_RINGTONE).uri
                    SelectAlarmSoundDialog(this@ViewContactActivity,
                        currentRingtone,
                        AudioManager.STREAM_RING,
                        PICK_RINGTONE_INTENT_ID,
                        RingtoneManager.TYPE_RINGTONE,
                        true,
                        onAlarmPicked = {
                            ringtoneUpdated(it?.uri.orEmpty(), it?.title ?: getString(org.fossify.commons.R.string.no_sound))
                        },
                        onAlarmSoundDeleted = {}
                    )
                }
            }
        } else {
            binding.contactRingtoneImage.beGone()
            binding.contactRingtone.beGone()
        }
    }

    private fun setupOrganization() {
        val organization = contact!!.organization
        if (organization.isNotEmpty() && showFields and SHOW_ORGANIZATION_FIELD != 0) {
            binding.contactOrganizationCompany.text = organization.company
            binding.contactOrganizationJobPosition.text = organization.jobPosition
            binding.contactOrganizationImage.beGoneIf(organization.isEmpty())
            binding.contactOrganizationCompany.beGoneIf(organization.company.isEmpty())
            binding.contactOrganizationJobPosition.beGoneIf(organization.jobPosition.isEmpty())
            binding.contactOrganizationCompany.copyOnLongClick(binding.contactOrganizationCompany.value)
            binding.contactOrganizationJobPosition.copyOnLongClick(binding.contactOrganizationJobPosition.value)

            if (organization.company.isEmpty() && organization.jobPosition.isNotEmpty()) {
                (binding.contactOrganizationImage.layoutParams as RelativeLayout.LayoutParams).addRule(
                    RelativeLayout.ALIGN_TOP,
                    binding.contactOrganizationJobPosition.id
                )
            }
        } else {
            binding.contactOrganizationImage.beGone()
            binding.contactOrganizationCompany.beGone()
            binding.contactOrganizationJobPosition.beGone()
        }
    }

    private fun showSocialActions(contactId: Int, sourceRow: View) {
        val displayed = contact ?: return
        val request = socialRequest.next()
        fun current() = !isDestroyed && !isFinishing && contact === displayed &&
            sourceRow.isAttachedToWindow && socialRequest.isCurrent(request)
        ensureBackgroundThread {
            val actions = runCatching { getSocialActions(contactId).toList() }.getOrDefault(emptyList())
            runOnUiThread {
                if (!current() || !hasWindowFocus()) return@runOnUiThread
                ChooseSocialDialog(this@ViewContactActivity, actions) { action ->
                    if (current()) {
                        Intent(Intent.ACTION_VIEW).apply {
                            val uri = ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, action.dataId)
                            setDataAndType(uri, action.mimetype)
                            flags = Intent.FLAG_ACTIVITY_CLEAR_TASK
                            try {
                                startActivity(this)
                            } catch (_: SecurityException) {
                                toast(org.fossify.commons.R.string.no_app_found)
                            } catch (e: ActivityNotFoundException) {
                                toast(org.fossify.commons.R.string.no_app_found)
                            } catch (e: Exception) {
                                showErrorToast(e)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun customRingtoneSelected(ringtonePath: String) {
        ringtoneUpdated(ringtonePath, ringtonePath.getFilenameFromPath())
    }

    override fun systemRingtoneSelected(uri: Uri?) {
        ringtoneUpdated(uri?.toString().orEmpty(), getRingtoneTitle(uri))
    }

    private fun ringtoneUpdated(path: String, title: CharSequence) {
        val target = contact ?: return
        if (deleteGate.active) return
        if (!target.isPrivate() && !hasContactPermissions()) {
            toast(R.string.contact_write_permission_required)
            return
        }
        if (!detailWriteGate.begin()) return
        ensureBackgroundThread {
            val saved = runCatching { updateContactRingtone(target, path) }.getOrDefault(false)
            runOnUiThread {
                detailWriteGate.finish()
                if (saved) ContactsChanges.pending = true
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!saved) {
                    toast(R.string.contact_ringtone_failed)
                } else if (contact === target) {
                    target.ringtone = path
                    binding.contactRingtone.text = title
                    binding.contactRingtone.copyOnLongClick(title.toString())
                } else {
                    initContact()
                }
            }
        }
    }

    private fun deleteContactWithMergeLogic() {
        if (detailWriteGate.active) return
        val target = contact ?: return
        val displayedCopies = if (mergeDuplicate) duplicateContacts.toList() else emptyList()
        confirmContactDeletion(listOf(target) + displayedCopies) { contact === target && !detailWriteGate.active }
    }

    private fun getStarDrawable(on: Boolean) =
        resources.getDrawable(if (on) org.fossify.commons.R.drawable.ic_star_vector else org.fossify.commons.R.drawable.ic_star_outline_vector)

    private fun hideBigContactPhoto() {
        binding.contactPhotoBig.animate().alpha(0f).withEndAction { binding.contactPhotoBig.beGone() }.start()
    }

    private fun View.copyOnLongClick(value: String) {
        setOnLongClickListener {
            copyToClipboard(value)
            true
        }
    }
}

/** Exported system entry; never consumes this app’s internal contact IDs. */
class ExternalViewContactActivity : ViewContactActivity() {
    override val externalContactEntry = true
}
