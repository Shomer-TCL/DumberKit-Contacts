package com.shomer.contacts.activities

import com.shomer.contacts.App
import com.shomer.contacts.helpers.ListPolicy
import com.shomer.contacts.helpers.ListOrdering
import com.shomer.contacts.helpers.NameSuggestionIndex
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.AudioManager
import android.media.ExifInterface
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.CommonDataKinds
import android.provider.ContactsContract.CommonDataKinds.Im
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Website
import android.provider.MediaStore
import android.telephony.PhoneNumberUtils
import android.graphics.Outline
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.shomer.contacts.dialogs.DpadRadioGroupDialog
import com.shomer.contacts.helpers.ContactLoadGeneration
import com.shomer.contacts.helpers.ContactPrefill
import com.shomer.contacts.helpers.copyContactPhotoInput
import com.shomer.contacts.helpers.MAX_CONTACT_PHOTO_INPUT_BYTES
import com.shomer.contacts.helpers.isPublicContactReference
import com.shomer.contacts.helpers.ContactWriteGate
import com.shomer.contacts.helpers.ContactWriteResult
import com.shomer.contacts.helpers.deletePrivateContactSnapshot
import com.shomer.contacts.helpers.sameContactSnapshot
import com.shomer.contacts.dpad.showOwnedDpadConfirmation
import com.shomer.contacts.dpad.installOwnedDialogButtons
import com.shomer.contacts.helpers.moveContact
import com.shomer.contacts.helpers.resolveNewContactSource
import org.fossify.commons.dialogs.SelectAlarmSoundDialog
import org.fossify.commons.extensions.formatPhoneNumber
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beInvisible
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.checkAppSideloading
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getContactPublicUri
import org.fossify.commons.extensions.getContactUriRawId
import org.fossify.commons.extensions.getDateTimeFromDateString
import org.fossify.commons.extensions.getDefaultAlarmSound
import org.fossify.commons.extensions.getEmptyContact
import org.fossify.commons.extensions.getFilenameFromPath
import org.fossify.commons.extensions.getLookupUriRawId
import org.fossify.commons.extensions.getPhoneNumberTypeText
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.getPublicContactSource
import org.fossify.commons.extensions.getVisibleContactSources
import org.fossify.commons.extensions.hasContactPermissions
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.isVisible
import org.fossify.commons.extensions.launchActivityIntent
import org.fossify.commons.extensions.normalizePhoneNumber
import org.fossify.commons.extensions.onGlobalLayout
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.showKeyboard
import org.fossify.commons.extensions.toInt
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.value
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.CONTACT_ID
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.DEFAULT_ADDRESS_TYPE
import org.fossify.commons.helpers.DEFAULT_EMAIL_TYPE
import org.fossify.commons.helpers.DEFAULT_EVENT_TYPE
import org.fossify.commons.helpers.DEFAULT_IM_TYPE
import org.fossify.commons.helpers.DEFAULT_PHONE_NUMBER_TYPE
import org.fossify.commons.helpers.IS_PRIVATE
import org.fossify.commons.helpers.PERMISSION_READ_CONTACTS
import org.fossify.commons.helpers.PERMISSION_WRITE_CONTACTS
import org.fossify.commons.helpers.PHOTO_ADDED
import org.fossify.commons.helpers.PHOTO_CHANGED
import org.fossify.commons.helpers.PHOTO_REMOVED
import org.fossify.commons.helpers.PHOTO_UNCHANGED
import org.fossify.commons.helpers.SAVE_DISCARD_PROMPT_INTERVAL
import org.fossify.commons.helpers.SHOW_ADDRESSES_FIELD
import org.fossify.commons.helpers.SHOW_CONTACT_SOURCE_FIELD
import org.fossify.commons.helpers.SHOW_EMAILS_FIELD
import org.fossify.commons.helpers.SHOW_EVENTS_FIELD
import org.fossify.commons.helpers.SHOW_FIRST_NAME_FIELD
import org.fossify.commons.helpers.SHOW_GROUPS_FIELD
import org.fossify.commons.helpers.SHOW_IMS_FIELD
import org.fossify.commons.helpers.SHOW_MIDDLE_NAME_FIELD
import org.fossify.commons.helpers.SHOW_NICKNAME_FIELD
import org.fossify.commons.helpers.SHOW_NOTES_FIELD
import org.fossify.commons.helpers.SHOW_ORGANIZATION_FIELD
import org.fossify.commons.helpers.SHOW_PHONE_NUMBERS_FIELD
import org.fossify.commons.helpers.SHOW_PREFIX_FIELD
import org.fossify.commons.helpers.SHOW_RINGTONE_FIELD
import org.fossify.commons.helpers.SHOW_STRUCTURED_ADDRESSES_FIELD
import org.fossify.commons.helpers.SHOW_SUFFIX_FIELD
import org.fossify.commons.helpers.SHOW_SURNAME_FIELD
import org.fossify.commons.helpers.SHOW_WEBSITES_FIELD
import org.fossify.commons.helpers.SILENT
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.RadioItem
import org.fossify.commons.models.contacts.Address
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.Email
import org.fossify.commons.models.contacts.Event
import org.fossify.commons.models.contacts.Group
import org.fossify.commons.models.contacts.IM
import org.fossify.commons.models.contacts.Organization
import org.fossify.commons.views.MyAutoCompleteTextView
import com.shomer.contacts.R
import com.shomer.contacts.dpad.isMenuKey
import com.shomer.contacts.dpad.ReleaseKeyPress
import com.shomer.contacts.helpers.dpadPopupMenu
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.helpers.findDuplicatesOfContact
import com.shomer.contacts.helpers.firstRow
import com.shomer.contacts.helpers.ContactsChanges
import com.shomer.contacts.adapters.AutoCompleteTextViewAdapter
import com.shomer.contacts.databinding.ActivityEditContactBinding
import com.shomer.contacts.databinding.ItemEditAddressBinding
import com.shomer.contacts.databinding.ItemEditEmailBinding
import com.shomer.contacts.databinding.ItemEditGroupBinding
import com.shomer.contacts.databinding.ItemEditImBinding
import com.shomer.contacts.databinding.ItemEditPhoneNumberBinding
import com.shomer.contacts.databinding.ItemEditStructuredAddressBinding
import com.shomer.contacts.databinding.ItemEditWebsiteBinding
import com.shomer.contacts.databinding.ItemEventBinding
import com.shomer.contacts.dialogs.CustomLabelDialog
import com.shomer.contacts.dialogs.ManageVisibleFieldsDialog
import com.shomer.contacts.dialogs.MyDatePickerDialog
import com.shomer.contacts.dialogs.SelectGroupsDialog
import com.shomer.contacts.extensions.config
import com.shomer.contacts.extensions.getCachePhotoUri
import com.shomer.contacts.extensions.showContactSourcePicker
import com.shomer.contacts.helpers.AtomicContactWrites
import com.shomer.contacts.helpers.ContactRevision
import com.shomer.contacts.helpers.EditorAccount
import org.fossify.commons.databases.ContactsDatabase
import java.util.concurrent.Callable
import com.shomer.contacts.helpers.ADD_NEW_CONTACT_NUMBER
import com.shomer.contacts.helpers.KEY_NAME
import java.util.LinkedList
import java.util.Locale

open class EditContactActivity : ContactActivity() {
    companion object {
        private const val DPAD_MENU_ADD_FIELD = 1001
        private const val DPAD_MENU_FAVORITE = 1002
        private const val DPAD_MENU_PHOTO = 1003
        private const val INTENT_TAKE_PHOTO = 1
        private const val INTENT_CHOOSE_PHOTO = 2
        private const val INTENT_CROP_PHOTO = 3
        private const val CROPPED_PHOTO_SIZE = 512
        private const val STATE_PHOTO = "edit_contact_pending_photo"
        private const val PHOTO_RESULT_CODE = "result_code"
        private const val PHOTO_RESULT_URI = "result_uri"

        private const val TAKE_PHOTO = 1
        private const val CHOOSE_PHOTO = 2
        private const val REMOVE_PHOTO = 3
        private val photoReader = ThreadPoolExecutor(0, 2, 30, TimeUnit.SECONDS, SynchronousQueue())
    }

    private var mLastSavePromptTS = 0L
    private var wasActivityInitialized = false
    private data class PhotoRequest(val kind: Int, val owner: Contact, val ticket: Long,
        val output: File? = null, val input: File? = null)
    private var pendingPhoto: PhotoRequest? = null
    private var restoringPhoto: Bundle? = null
    private var savedPhoto: PhotoRequest? = null
    private var photoTicket = 0L
    private val saveGate = ContactWriteGate()
    private var sourceRevision = 0
    private var originalGroupIds = emptySet<Long?>()
    private var baselineContact: Contact? = null
    /** The form as it was first shown, with what another app put in it. */
    private var shownForm: List<Any?>? = null
    protected open val externalContactEntry = false
    private val loadGeneration = ContactLoadGeneration()
    private var highlightLastPhoneNumber = false
    private var highlightLastEmail = false
    private var numberViewToColor: EditText? = null
    private var emailViewToColor: EditText? = null
    private var originalContactSource = ""
    private val binding by viewBinding(ActivityEditContactBinding::inflate)

    enum class PrimaryNumberStatus {
        UNCHANGED, STARRED, UNSTARRED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoringPhoto = savedInstanceState?.getBundle(STATE_PHOTO)
        setContentView(binding.root)

        if (checkAppSideloading()) {
            return
        }

        // the bottom inset shrinks the scroll view instead of padding it: Android's ScrollView ignores its padding when
        // it scrolls to the focused row, the last row (Save) ended up under the navigation bar
        setupEdgeToEdge(
            padTopSystem = listOf(binding.contactScrollview),
            padBottomImeAndSystem = listOf(binding.contactWrapper)
        )
        setupMenu()
        setupDpadRows()

        val action = intent.action
        if (externalContactEntry && action != Intent.ACTION_EDIT && action != Intent.ACTION_INSERT) {
            showUnavailableContact()
            return
        }
        if (externalContactEntry && action == Intent.ACTION_EDIT) {
            handlePermission(PERMISSION_READ_CONTACTS) {
                if (it) {
                    handlePermission(PERMISSION_WRITE_CONTACTS) {
                        if (it) {
                            initContact()
                        } else {
                            toast(org.fossify.commons.R.string.no_contacts_permission)
                            hideKeyboard()
                            finish()
                        }
                    }
                } else {
                    toast(org.fossify.commons.R.string.no_contacts_permission)
                    hideKeyboard()
                    finish()
                }
            }
        } else {
            initContact()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val request = pendingPhoto
        val state = request?.let(::stateForPhotoRequest) ?: restoringPhoto
        if (state != null) outState.putBundle(STATE_PHOTO, state)
        savedPhoto = request?.takeIf { state != null }
    }

    // Persist only app-owned temporary file names and an exact provider revision, never a draft/photo blob.
    // Old private contacts have no durable revision, so an unprovable owner continues to fail closed.
    private fun stateForPhotoRequest(request: PhotoRequest): Bundle? {
        val revision = originalRevision
        if (request.owner.id != 0 && (request.owner.isPrivate() || revision == null)) return null
        return Bundle().apply {
            putInt("kind", request.kind)
            putInt("owner_id", request.owner.id)
            putString("source_action", intent.action)
            putString("source_data", intent.dataString)
            putString("input_name", request.input?.name)
            putString("output_name", request.output?.name)
            if (revision != null) {
                putInt("raw_id", revision.rawId)
                putLong("version", revision.version)
                putLong("aggregate", revision.aggregate ?: Long.MIN_VALUE)
                putString("account_name", revision.account.name)
                putString("account_type", revision.account.type)
                putString("account_dataset", revision.account.dataSet)
            }
        }
    }

    private fun restoredPhotoFile(state: Bundle, key: String): File? {
        val name = state.getString(key) ?: return null
        if (!name.startsWith("contacts-photo-") || !name.endsWith(".jpg") ||
            name.length > 100 || name.any { !it.isLetterOrDigit() && it != '-' && it != '.' }
        ) return null
        return runCatching {
            val dir = File(cacheDir, "my_cache").canonicalFile
            val file = File(dir, name)
            file.takeIf { it.isFile && it.canonicalFile == file }
        }.getOrNull()
    }

    private fun restorePhotoRequest(owner: Contact) {
        val state = restoringPhoto ?: return
        restoringPhoto = null
        val kind = state.getInt("kind")
        val input = restoredPhotoFile(state, "input_name")
        val output = restoredPhotoFile(state, "output_name")
        val revision = originalRevision
        val sameOwner = state.getInt("owner_id", -1) == owner.id &&
            state.getString("source_action") == intent.action && state.getString("source_data") == intent.dataString &&
            (owner.id == 0 || (revision != null && !owner.isPrivate() &&
                state.getInt("raw_id", -1) == revision.rawId && state.getLong("version", -1L) == revision.version &&
                state.getLong("aggregate", Long.MIN_VALUE) == (revision.aggregate ?: Long.MIN_VALUE) &&
                state.getString("account_name") == revision.account.name &&
                state.getString("account_type") == revision.account.type &&
                state.getString("account_dataset") == revision.account.dataSet))
        val complete = when (kind) {
            INTENT_TAKE_PHOTO -> output != null
            INTENT_CHOOSE_PHOTO -> true
            INTENT_CROP_PHOTO -> input != null && output != null
            else -> false
        }
        if (!sameOwner || !complete) {
            input?.delete()
            output?.delete()
            toast(R.string.contacts_photo_retry)
            return
        }

        pendingPhoto = PhotoRequest(kind, owner, ++photoTicket, output, input)
        if (state.containsKey(PHOTO_RESULT_CODE)) {
            val restored = state.getString(PHOTO_RESULT_URI)?.let { Intent().setData(Uri.parse(it)) }
            receivePhotoResult(kind, state.getInt(PHOTO_RESULT_CODE), restored)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (requestCode !in INTENT_TAKE_PHOTO..INTENT_CROP_PHOTO) return
        val restore = restoringPhoto
        if (restore != null) {
            if (restore.getInt("kind") == requestCode) {
                restore.putInt(PHOTO_RESULT_CODE, resultCode)
                restore.putString(PHOTO_RESULT_URI, resultData?.dataString)
            }
            return
        }
        receivePhotoResult(requestCode, resultCode, resultData)
    }

    private fun receivePhotoResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        val request = pendingPhoto
        if (request?.kind != requestCode) {
            if (request == null && resultCode == RESULT_OK) toast(R.string.contacts_photo_retry)
            return
        }
        pendingPhoto = null
        if (resultCode != RESULT_OK || !photoRequestCurrent(request)) {
            request.output?.delete()
            request.input?.delete()
            return
        }
        if (requestCode == INTENT_CROP_PHOTO) {
            request.input?.delete()
            val output = request.output
            if (output == null) {
                toast(R.string.contacts_photo_retry)
                return
            }
            readPhoto(request, onDiscard = { output.delete() }, read = {
                if (isPhotoFile(output, verifyCrop = true)) output else null
            }) applyPhoto@{ verified ->
                if (verified == null) {
                    output.delete()
                    toast(R.string.contacts_photo_retry)
                    return@applyPhoto
                }
                updateContactPhoto(getCachePhotoUri(verified).toString(), binding.contactPhoto, binding.contactPhotoBottomShadow)
            }
        } else {
            prepareCrop(request, resultData?.data)
        }
    }

    private val originalFieldOrigins = java.util.WeakHashMap<View, Int>()
    private var originalRevision: ContactRevision? = null
    private var editorAccount: EditorAccount = EditorAccount.PRIVATE
    private fun rawRevision(id: Int) = AtomicContactWrites(this).revision(id)

    private fun sourceStillCurrent(original: Contact, expected: ContactRevision?): Boolean {
        if (original.id == 0) return true
        if (!original.isPrivate()) return expected != null && rawRevision(original.id) == expected
        val current = ContactsHelper(this).getContactWithId(original.id, true) ?: return false
        return sameContactSnapshot(original, current)
    }

    private fun initContact() {
        if (isFinishing || isDestroyed || saveGate.active || deleteGate.active) return
        val request = loadGeneration.next()
        val requestIntent = intent
        val action = requestIntent.action
        val explicitId = if (externalContactEntry) 0 else requestIntent.getIntExtra(CONTACT_ID, 0)
        val data = requestIntent.data
        val needsExistingContact = explicitId != 0 || action == Intent.ACTION_EDIT ||
            (action == ADD_NEW_CONTACT_NUMBER && data != null)
        if (!needsExistingContact) {
            originalRevision = null
            contact = null
            gotContact()
            return
        }

        ensureBackgroundThread {
            val loaded = runCatching {
                val privateId = !externalContactEntry && requestIntent.getBooleanExtra(IS_PRIVATE, false)
                val id = if (explicitId != 0) {
                    explicitId
                } else {
                    resolveEditContactId(data, privateId)
                }
                if (id <= 0) return@runCatching null
                val revision = if (privateId) null else rawRevision(id) ?: return@runCatching null
                val record = ContactsHelper(this).getContactWithId(id, privateId) ?: return@runCatching null
                if (!privateId && rawRevision(id) != revision) return@runCatching null
                record to revision
            }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed || !loadGeneration.isCurrent(request) || saveGate.active || deleteGate.active) return@runOnUiThread
                if (loaded == null) {
                    showUnavailableContact()
                } else {
                    contact = loaded.first
                    originalRevision = loaded.second
                    gotContact()
                }
            }
        }
    }

    private fun resolveEditContactId(data: Uri?, isPrivate: Boolean): Int {
        if (data == null) return 0
        val segments = data.pathSegments
        if (isPrivate) {
            return segments.lastOrNull()?.takeIf { it.startsWith("local_") }?.removePrefix("local_")?.toIntOrNull() ?: 0
        }
        if (!isPublicContactReference(data.scheme, data.authority, segments)) return 0
        return when {
            segments.first() == "raw_contacts" -> segments.last().toIntOrNull() ?: 0
            segments.getOrNull(1) == "lookup" -> getLookupUriRawId(data)
            else -> getContactUriRawId(data)
        }
    }

    private fun showUnavailableContact() {
        toast(R.string.contact_unavailable)
        hideKeyboard()
        finish()
    }

    private fun gotContact() {
        binding.contactScrollview.beVisible()
        val existing = contact != null
        if (!existing) setupNewContact()
        val loaded = contact ?: return
        originalFieldOrigins.clear()
        baselineContact = loaded.copy(
            phoneNumbers = ArrayList(loaded.phoneNumbers),
            emails = ArrayList(loaded.emails),
            groups = ArrayList(loaded.groups)
        )
        if (existing) {
            listOf(binding.contactNumbersHolder, binding.contactEmailsHolder, binding.contactAddressesHolder,
                binding.contactImsHolder, binding.contactEventsHolder, binding.contactWebsitesHolder).forEach { it.removeAllViews() }
            setupEditContact()
            originalRingtone = loaded.ringtone
        }
        originalGroupIds = loaded.groups.map { it.id }.toSet()
        val action = intent.action
        if (((contact!!.id == 0 && action == Intent.ACTION_INSERT) || action == ADD_NEW_CONTACT_NUMBER) && intent.extras != null) {
            val phoneNumber = getPhoneNumberFromIntent(intent)
            if (phoneNumber != null) {
                contact!!.phoneNumbers.add(PhoneNumber(phoneNumber, DEFAULT_PHONE_NUMBER_TYPE, "", phoneNumber.normalizePhoneNumber()))
                if (phoneNumber.isNotEmpty() && action == ADD_NEW_CONTACT_NUMBER) {
                    highlightLastPhoneNumber = true
                }
            }

            val email = getEmailFromIntent(intent)
            if (email != null) {
                val newEmail = Email(email, DEFAULT_EMAIL_TYPE, "")
                contact!!.emails.add(newEmail)
                highlightLastEmail = true
            }

            ContactPrefill.field(intent, KEY_NAME)?.let { contact!!.firstName = it }

            val data = runCatching { intent.extras?.getParcelableArrayList<ContentValues>("data") }.getOrNull()
            if (data != null) {
                runCatching { parseIntentData(data) }
            }
            setupEditContact()
        }

        setupTypePickers()
        setupRingtone()

        if (contact!!.photoUri.isEmpty() && contact!!.photo == null) {
            showPhotoPlaceholder(binding.contactPhoto)
            binding.contactPhotoBottomShadow.beGone()
        } else {
            updateContactPhoto(contact!!.photoUri, binding.contactPhoto, binding.contactPhotoBottomShadow, contact!!.photo)
        }

        val textColor = getProperTextColor()
        arrayOf(
            binding.contactNameImage,
            binding.contactNumbersImage,
            binding.contactEmailsImage,
            binding.contactAddressesImage,
            binding.contactImsImage,
            binding.contactEventsImage,
            binding.contactNotesImage,
            binding.contactRingtoneImage,
            binding.contactOrganizationImage,
            binding.contactWebsitesImage,
            binding.contactGroupsImage,
            binding.contactSourceImage,
            binding.dpadEditAddFieldIcon
        ).forEach {
            it.applyColorFilter(textColor)
        }

        binding.dpadEditSaveIcon.applyColorFilter(ContextCompat.getColor(this, R.color.dpad_save_green))
        binding.dpadEditCancelIcon.applyColorFilter(ContextCompat.getColor(this, R.color.dpad_cancel_red))

        val properPrimaryColor = getProperPrimaryColor()
        arrayOf(
            binding.contactNumbersAddNew, binding.contactEmailsAddNew, binding.contactAddressesAddNew, binding.contactImsAddNew, binding.contactEventsAddNew,
            binding.contactWebsitesAddNew, binding.contactGroupsAddNew
        ).forEach {
            it.applyColorFilter(properPrimaryColor)
        }

        arrayOf(
            binding.contactNumbersAddNew.background,
            binding.contactEmailsAddNew.background,
            binding.contactAddressesAddNew.background,
            binding.contactImsAddNew.background,
            binding.contactEventsAddNew.background,
            binding.contactWebsitesAddNew.background,
            binding.contactGroupsAddNew.background
        ).forEach {
            it.applyColorFilter(textColor)
        }

        binding.contactToggleFavorite.setOnClickListener { toggleFavorite() }
        binding.contactPhoto.setOnClickListener { trySetPhoto() }
        binding.contactChangePhoto.setOnClickListener { trySetPhoto() }
        binding.contactNumbersAddNew.setOnClickListener { addNewPhoneNumberField() }
        binding.contactEmailsAddNew.setOnClickListener { addNewEmailField() }
        binding.contactAddressesAddNew.setOnClickListener { addNewAddressField() }
        binding.contactImsAddNew.setOnClickListener { addNewIMField() }
        binding.contactEventsAddNew.setOnClickListener { addNewEventField() }
        binding.contactWebsitesAddNew.setOnClickListener { addNewWebsiteField() }
        binding.contactGroupsAddNew.setOnClickListener { showSelectGroupsDialog() }
        binding.contactSource.setOnClickListener { showSelectContactSourceDialog() }

        binding.contactChangePhoto.setOnLongClickListener { toast(R.string.change_photo); true; }

        setupFieldVisibility()
        applyDpadSectionVisibility()

        binding.contactToggleFavorite.apply {
            setImageDrawable(getStarDrawable(contact!!.starred == 1))
            tag = contact!!.starred
            setOnLongClickListener { toast(R.string.toggle_favorite); true; }
        }

        val nameTextViews = arrayOf(binding.contactFirstName, binding.contactMiddleName, binding.contactSurname).filter { it.isVisible() }
        if (nameTextViews.isNotEmpty()) {
            setupAutoComplete(nameTextViews)
        }

        updateTextColors(binding.contactScrollview)
        numberViewToColor?.setTextColor(properPrimaryColor)
        emailViewToColor?.setTextColor(properPrimaryColor)
        wasActivityInitialized = true

        binding.contactToolbar.menu.apply {
            findItem(R.id.delete).isVisible = contact?.id != 0
            findItem(R.id.share).isVisible = contact?.id != 0
            findItem(R.id.open_with).isVisible = contact?.id != 0 && contact?.isPrivate() == false
        }

        applyDpadHighlights()
        // after the rest of the setup, which clears the focus while hiding the keyboard
        binding.contactHolder.post { focusFirstName() }
        shownForm = form()
        restorePhotoRequest(loaded)
    }

    // ---- keypad (D-pad) editor ----

    private val dpadAddedSections = HashSet<Int>()

    private fun setupDpadRows() {
        binding.dpadEditRowSave.setOnClickListener { saveContact() }
        binding.dpadEditRowCancel.setOnClickListener {
            maybeShowUnsavedChangesDialog {
                hideKeyboard()
                finish()
            }
        }
        binding.dpadEditRowAddField.setOnClickListener { showAddFieldMenu() }
        listOf(binding.dpadEditRowSave, binding.dpadEditRowCancel, binding.dpadEditRowAddField, binding.contactPhoto).forEach { it.applyDpadFocusHighlight() }

        binding.contactPhoto.apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
        }
    }

    /** section container to "is shown by the user's field settings" (set by setupFieldVisibility) */
    private fun dpadSections(): List<Triple<Int, View, Boolean>> {
        val c = contact!!
        return listOf(
            Triple(R.string.phone_numbers, binding.dpadEditSectionNumbers, true),
            Triple(R.string.emails, binding.dpadEditSectionEmails, c.emails.isNotEmpty()),
            Triple(R.string.addresses, binding.dpadEditSectionAddresses, c.addresses.isNotEmpty()),
            Triple(R.string.instant_messaging, binding.dpadEditSectionIms, c.IMs.isNotEmpty()),
            Triple(R.string.events, binding.dpadEditSectionEvents, c.events.isNotEmpty()),
            Triple(org.fossify.commons.R.string.notes, binding.dpadEditSectionNotes, c.notes.isNotEmpty()),
            Triple(R.string.organization, binding.dpadEditSectionOrganization, c.organization.isNotEmpty()),
            Triple(R.string.websites, binding.dpadEditSectionWebsites, c.websites.isNotEmpty()),
            Triple(R.string.groups, binding.dpadEditSectionGroups, c.groups.isNotEmpty()),
            Triple(R.string.ringtone, binding.dpadEditSectionRingtone, !c.ringtone.isNullOrEmpty())
        )
    }

    /** Whether the user's "shown fields" setting allows a section, setupFieldVisibility() sets this on its content. */
    private fun isSectionAllowed(section: View): Boolean {
        val content = when (section) {
            binding.dpadEditSectionNumbers -> binding.contactNumbersHolder
            binding.dpadEditSectionEmails -> binding.contactEmailsHolder
            binding.dpadEditSectionAddresses -> binding.contactAddressesHolder
            binding.dpadEditSectionIms -> binding.contactImsHolder
            binding.dpadEditSectionEvents -> binding.contactEventsHolder
            binding.dpadEditSectionNotes -> binding.contactNotes
            binding.dpadEditSectionOrganization -> binding.contactOrganizationCompany
            binding.dpadEditSectionWebsites -> binding.contactWebsitesHolder
            binding.dpadEditSectionGroups -> binding.contactGroupsHolder
            binding.dpadEditSectionRingtone -> binding.contactRingtone
            else -> return true
        }
        return content.isVisible()
    }

    /** Only filled sections are shown, others can be added with the "Add field" row. */
    private fun applyDpadSectionVisibility() {
        dpadSections().forEach { (titleId, section, hasData) ->
            section.beVisibleIf(isSectionAllowed(section) && (hasData || titleId in dpadAddedSections))
        }

        binding.dpadEditSectionSource.beVisibleIf(binding.contactSource.isVisible())
        listOf(
            binding.contactNumbersAddNew, binding.contactEmailsAddNew, binding.contactAddressesAddNew, binding.contactImsAddNew,
            binding.contactEventsAddNew, binding.contactWebsitesAddNew, binding.contactGroupsAddNew
        ).forEach { it.beGone() }
    }

    /** Clickable bits (number types, dates, groups, ringtone, account…) get the D-pad highlight. */
    private fun applyDpadHighlights(view: View = binding.contactHolder) {
        if (view is EditText) {
            return
        }

        if (view.isClickable && view.isVisible() && view.visibility == View.VISIBLE) {
            view.isFocusable = true
            view.applyDpadFocusHighlight()
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                applyDpadHighlights(view.getChildAt(i))
            }
        }
    }

    private fun focusFirstName() {
        val focused = currentFocus
        if (focused != null && focused.isShown && focused != binding.contactScrollview) {
            return
        }

        listOf(binding.contactFirstName, binding.contactSurname, binding.contactPrefix, binding.contactNickname)
            .firstOrNull { it.isShown }
            ?.apply {
                requestFocusFromTouch()
                setSelection(text.length)
            }
    }

    private fun showAddFieldMenu() {
        this.dpadPopupMenu(binding.dpadEditRowAddField).apply {
            dpadSections().forEachIndexed { index, (titleId, section, _) ->
                if (isSectionAllowed(section)) {
                    menu.add(0, titleId, index, titleId)
                }
            }
            setOnMenuItemClickListener {
                addDpadField(it.itemId)
                true
            }
            show()
        }
    }

    private fun addDpadField(titleId: Int) {
        val section = dpadSections().firstOrNull { it.first == titleId }?.second ?: return
        val wasShown = section.isVisible()
        dpadAddedSections.add(titleId)
        section.beVisible()

        fun focusFirstEmpty(holder: ViewGroup, addNew: () -> Unit) {
            val emptyField = (0 until holder.childCount)
                .mapNotNull { holder.getChildAt(it).findFirstEditText() }
                .firstOrNull { it.text.isEmpty() }
            if (wasShown || emptyField == null) {
                addNew()
            } else {
                emptyField.requestFocusFromTouch()
            }
        }

        when (titleId) {
            R.string.phone_numbers -> focusFirstEmpty(binding.contactNumbersHolder) { addNewPhoneNumberField() }
            R.string.emails -> focusFirstEmpty(binding.contactEmailsHolder) { addNewEmailField() }
            R.string.addresses -> focusFirstEmpty(binding.contactAddressesHolder) { addNewAddressField() }
            R.string.instant_messaging -> focusFirstEmpty(binding.contactImsHolder) { addNewIMField() }
            R.string.websites -> focusFirstEmpty(binding.contactWebsitesHolder) { addNewWebsiteField() }
            org.fossify.commons.R.string.notes -> binding.contactNotes.requestFocusFromTouch()
            R.string.organization -> binding.contactOrganizationCompany.requestFocusFromTouch()
            R.string.groups -> showSelectGroupsDialog()
            R.string.ringtone -> binding.contactRingtone.performClick()
            R.string.events -> {
                if (wasShown) {
                    addNewEventField()
                }
                val holder = binding.contactEventsHolder
                holder.getChildAt(holder.childCount - 1)?.findViewById<View>(R.id.contact_event)?.apply {
                    requestFocusFromTouch()
                    performClick()
                }
            }
        }

        binding.contactHolder.post { applyDpadHighlights() }
    }

    private fun View.findFirstEditText(): EditText? {
        if (this is EditText) {
            return this
        }

        if (this is ViewGroup) {
            for (i in 0 until childCount) {
                getChildAt(i).findFirstEditText()?.let { return it }
            }
        }
        return null
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (saveGate.active || deleteGate.active) return true
        return super.dispatchTouchEvent(event)
    }

    private val menuKeyPress = ReleaseKeyPress()
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            menuKeyPress.cancel()
            cancelNameAutocomplete()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_SOFT_RIGHT)) {
            cancelNameAutocomplete()
        }
        if ((saveGate.active || deleteGate.active) && !event.isSystem) return true
        if (isMenuKey(event.keyCode)) {
            // open on key up, otherwise the popup gets the key up and stops reacting to keys
            if (menuKeyPress.handle(event, contact != null)) {
                showDpadMenu()
            }
            return true
        }

        // up/down walks through the form in reading order, one element at a time: top to bottom, and within a row
        // left to right (number → default star → type → next number…), the same way back with up.
        // Single-line fields (e.g. name autocompletion) would otherwise keep the keys.
        val focused = currentFocus
        val isVertical = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode == KeyEvent.KEYCODE_DPAD_UP
        if (event.action == KeyEvent.ACTION_DOWN && isVertical && focused != null) {
            val keepsKeys = focused is EditText && (focused.lineCount > 1 || (focused as? AutoCompleteTextView)?.isPopupShowing == true)
            val stops = ArrayList<View>().also { binding.contactHolder.addFocusables(it, View.FOCUS_FORWARD) }.filter { it.isShown }
            val index = stops.indexOf(focused)
            if (!keepsKeys && index != -1) {
                val isDown = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                stops.getOrNull(if (isDown) index + 1 else index - 1)?.requestFocus(if (isDown) View.FOCUS_DOWN else View.FOCUS_UP)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun showDpadMenu() {
        val anchor = currentFocus ?: binding.contactPhoto
        this.dpadPopupMenu(anchor).apply {
            // "Save" is the last item, so Menu + OK can't save by accident
            menu.add(0, DPAD_MENU_ADD_FIELD, 1, R.string.dpad_add_field)
            menu.add(
                0, DPAD_MENU_FAVORITE, 2,
                if (isContactStarred()) org.fossify.commons.R.string.remove_from_favorites else org.fossify.commons.R.string.add_to_favorites
            )
            menu.add(0, DPAD_MENU_PHOTO, 3, R.string.change_photo)

            val toolbarMenu = binding.contactToolbar.menu
            listOf(R.id.share, R.id.delete, R.id.open_with, R.id.manage_visible_fields).forEachIndexed { index, id ->
                val item = toolbarMenu.findItem(id)
                if (item.isVisible) {
                    menu.add(0, id, 4 + index, item.title)
                }
            }
            menu.add(0, R.id.save, 100, org.fossify.commons.R.string.save)

            setOnMenuItemClickListener {
                when (it.itemId) {
                    DPAD_MENU_ADD_FIELD -> showAddFieldMenu()
                    DPAD_MENU_FAVORITE -> toggleFavorite()
                    DPAD_MENU_PHOTO -> trySetPhoto()
                    else -> toolbarMenu.performIdentifierAction(it.itemId, 0)
                }
                true
            }
            show()
        }
    }

    override fun onPause() {
        super.onPause()
        cancelNameAutocomplete()
        // the contact list reloads after editing, also for contacts the system doesn't notify about
        ContactsChanges.pending = true
    }

    override fun onBackPressedCompat(): Boolean {
        maybeShowUnsavedChangesDialog {
            performDefaultBack()
        }
        return true
    }

    private fun maybeShowUnsavedChangesDialog(discard: () -> Unit) {
        if (saveGate.active || deleteGate.active) return
        if (hasContactChanged()) {
            if (System.currentTimeMillis() - mLastSavePromptTS <= SAVE_DISCARD_PROMPT_INTERVAL) return
            mLastSavePromptTS = System.currentTimeMillis()
            val prompt = getAlertDialogBuilder()
                .setMessage(org.fossify.commons.R.string.save_before_closing)
                .setNegativeButton(org.fossify.commons.R.string.cancel, null)
                .setNeutralButton(R.string.contacts_discard_edits) { _, _ -> discard() }
                .setPositiveButton(org.fossify.commons.R.string.save) { dialog, _ ->
                    dialog.dismiss()
                    binding.root.post { if (!isFinishing && !isDestroyed) saveContact() }
                }
                .show()
            installOwnedDialogButtons(prompt, this, androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE)

        } else {
            discard()
        }
    }

    private fun setupMenu() {
        binding.contactToolbar.menu.apply {
            findItem(R.id.save).setOnMenuItemClickListener {
                saveContact()
                true
            }

            findItem(R.id.share).setOnMenuItemClickListener {
                shareContact(contact!!)
                true
            }

            findItem(R.id.open_with).setOnMenuItemClickListener {
                openWith()
                true
            }

            findItem(R.id.delete).setOnMenuItemClickListener {
                contact?.let { target ->
                    if (!saveGate.active) {
                        val expected = baselineContact?.copy(source = originalContactSource) ?: return@setOnMenuItemClickListener true
                        confirmContactDeletion(listOf(expected), originalRevision, fromEditor = true) {
                            !saveGate.active && contact === target
                        }
                    }
                }
                true
            }

            findItem(R.id.manage_visible_fields).setOnMenuItemClickListener {
                ManageVisibleFieldsDialog(this@EditContactActivity) {
                    if (contact != null && !saveGate.active && !deleteGate.active) setupFieldVisibility()
                }
                true
            }
        }

        binding.contactToolbar.setNavigationOnClickListener {
            maybeShowUnsavedChangesDialog {
                hideKeyboard()
                finish()
            }
        }
    }

    private fun form(): List<Any?> {
        val draft = fillContactValues()
        return listOf(draft.copy(groups = ArrayList(draft.groups)), draft.source, draft.ringtone, draft.groups.map { it.id }.toSet(), editorAccount)
    }

    /** Something was written here that closing this form would lose; what another app put in it doesn't count. */
    internal fun hasUnsavedInput(): Boolean {
        if (saveGate.active || deleteGate.active || pendingPhoto != null) return true
        val shown = shownForm ?: return false
        return contact != null && form() != shown
    }

    private fun hasContactChanged(): Boolean {
        val current = contact ?: return false
        val draft = fillContactValues()
        val baseline = baselineContact ?: return false
        return (originalRevision?.let { it.account != editorAccount } == true) ||
            baseline.copy(source = originalContactSource) != draft ||
            originalContactSource != draft.source || originalRingtone != draft.ringtone ||
            originalGroupIds != current.groups.map { it.id }.toSet()
    }

    private fun openWith() {
        Intent().apply {
            action = Intent.ACTION_EDIT
            data = getContactPublicUri(contact!!)
            launchActivityIntent(this)
        }
    }

    private fun photoRequestCurrent(request: PhotoRequest): Boolean =
        request.ticket == photoTicket && contact === request.owner && !isDestroyed && !isFinishing &&
            !saveGate.active && !deleteGate.active

    private fun newPhotoCache(): File {
        val dir = File(cacheDir, "my_cache")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Photo cache unavailable")
        return File.createTempFile("contacts-photo-", ".jpg", dir)
    }

    override fun onDestroy() {
        photoTicket++
        pendingPhoto?.let { request ->
            if (isFinishing || request !== savedPhoto) {
                request.input?.delete()
                request.output?.delete()
            }
        }
        if (isFinishing) restoringPhoto?.let { state ->
            restoredPhotoFile(state, "input_name")?.delete()
            restoredPhotoFile(state, "output_name")?.delete()
        }
        pendingPhoto = null
        restoringPhoto = null
        super.onDestroy()
    }

    private fun isPhotoFile(file: File, verifyCrop: Boolean = false): Boolean {
        if (file.length() !in 1L..MAX_CONTACT_PHOTO_INPUT_BYTES) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        if (!verifyCrop) return true
        // The requested crop is 512x512. Accept reasonable vendor variance without decoding an ignored-size result.
        val extent = maxOf(bounds.outWidth, bounds.outHeight)
        if (extent > 2048) return false
        val sample = when {
            extent > 1024 -> 4
            extent > 512 -> 2
            else -> 1
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return false
        decoded.recycle()
        return true
    }

    private fun readPhoto(request: PhotoRequest, onDiscard: () -> Unit = {}, read: () -> File?,
        complete: (File?) -> Unit) {
        try {
            photoReader.execute {
                val ready = runCatching(read).getOrNull()
                runOnUiThread {
                    if (photoRequestCurrent(request)) {
                        complete(ready)
                    } else {
                        ready?.delete()
                        onDiscard()
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            onDiscard()
            if (photoRequestCurrent(request)) toast(R.string.contacts_photo_retry)
        }
    }

    private fun prepareCrop(request: PhotoRequest, reportedUri: Uri?) {
        val cameraOutput = request.output
        val source = reportedUri?.takeIf { it.scheme == "content" }
        if (cameraOutput == null && source == null) {
            toast(R.string.contacts_photo_retry)
            return
        }
        readPhoto(request, onDiscard = { cameraOutput?.delete() }, read = {
            if (cameraOutput != null && isPhotoFile(cameraOutput)) return@readPhoto cameraOutput
            cameraOutput?.delete()
            // A picker grants this app read access. Hand the crop app only our own staged copy.
            val uri = source ?: return@readPhoto null
            val staged = newPhotoCache()
            var retained = false
            try {
                val input = contentResolver.openInputStream(uri) ?: throw IOException("Cannot read contact photo")
                input.use { raw -> staged.outputStream().use { copyContactPhotoInput(raw, it) } }
                retained = isPhotoFile(staged)
                staged.takeIf { retained }
            } finally {
                if (!retained) staged.delete()
            }
        }) { photo ->
            if (photo == null) {
                toast(R.string.contacts_photo_retry)
                return@readPhoto
            }
            // The gallery's crop screen may need touch on the Flip 2, so the photo is cut to a centred square here.
            readPhoto(request, onDiscard = { photo.delete() }, read = {
                try {
                    cropPhotoSquare(photo)
                } finally {
                    photo.delete()
                }
            }) applyPhoto@{ cropped ->
                if (cropped == null) {
                    toast(R.string.contacts_photo_retry)
                    return@applyPhoto
                }
                updateContactPhoto(getCachePhotoUri(cropped).toString(), binding.contactPhoto, binding.contactPhotoBottomShadow)
            }
        }
    }

    // Centred square, turned upright by the camera's EXIF orientation and scaled to 512x512, written to our own cache.
    private fun cropPhotoSquare(input: File): File? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(input.absolutePath, bounds)
        val side = minOf(bounds.outWidth, bounds.outHeight)
        val extent = maxOf(bounds.outWidth, bounds.outHeight)
        if (side <= 0) return null
        var sample = 1
        while (side / (sample * 2) >= CROPPED_PHOTO_SIZE || extent / sample > 4096) sample *= 2
        val decoded = BitmapFactory.decodeFile(input.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        try {
            val square = minOf(decoded.width, decoded.height)
            val rotation = runCatching {
                when (ExifInterface(input.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }.getOrDefault(0f)
            val matrix = Matrix().apply {
                val scale = CROPPED_PHOTO_SIZE.toFloat() / square
                postScale(scale, scale)
                postRotate(rotation)
            }
            val cropped = Bitmap.createBitmap(decoded, (decoded.width - square) / 2, (decoded.height - square) / 2,
                square, square, matrix, true)
            val output = newPhotoCache()
            var written = false
            try {
                written = output.outputStream().use { cropped.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            } finally {
                if (cropped !== decoded) cropped.recycle()
                if (!written) output.delete()
            }
            return output.takeIf { written }
        } finally {
            decoded.recycle()
        }
    }

    private fun setupFieldVisibility() {
        val showFields = config.showContactFields
        if (showFields and (SHOW_PREFIX_FIELD or SHOW_FIRST_NAME_FIELD or SHOW_MIDDLE_NAME_FIELD or SHOW_SURNAME_FIELD or SHOW_SUFFIX_FIELD) == 0) {
            binding.contactNameImage.beInvisible()
        } else {
            binding.contactNameImage.beVisible()
        }

        binding.contactPrefix.beVisibleIf(showFields and SHOW_PREFIX_FIELD != 0)
        binding.contactFirstName.beVisibleIf(showFields and SHOW_FIRST_NAME_FIELD != 0)
        binding.contactMiddleName.beVisibleIf(showFields and SHOW_MIDDLE_NAME_FIELD != 0)
        binding.contactSurname.beVisibleIf(showFields and SHOW_SURNAME_FIELD != 0)
        binding.contactSuffix.beVisibleIf(showFields and SHOW_SUFFIX_FIELD != 0)
        binding.contactNickname.beVisibleIf(showFields and SHOW_NICKNAME_FIELD != 0)

        binding.contactSource.beVisibleIf(showFields and SHOW_CONTACT_SOURCE_FIELD != 0)
        binding.contactSourceImage.beVisibleIf(showFields and SHOW_CONTACT_SOURCE_FIELD != 0)

        val arePhoneNumbersVisible = showFields and SHOW_PHONE_NUMBERS_FIELD != 0
        binding.contactNumbersImage.beVisibleIf(arePhoneNumbersVisible)
        binding.contactNumbersHolder.beVisibleIf(arePhoneNumbersVisible)
        binding.contactNumbersAddNew.beVisibleIf(arePhoneNumbersVisible)

        val areEmailsVisible = showFields and SHOW_EMAILS_FIELD != 0
        binding.contactEmailsImage.beVisibleIf(areEmailsVisible)
        binding.contactEmailsHolder.beVisibleIf(areEmailsVisible)
        binding.contactEmailsAddNew.beVisibleIf(areEmailsVisible)

        val areAddressesVisible = showFields and SHOW_ADDRESSES_FIELD != 0
        binding.contactAddressesImage.beVisibleIf(areAddressesVisible)
        binding.contactAddressesHolder.beVisibleIf(areAddressesVisible)
        binding.contactAddressesAddNew.beVisibleIf(areAddressesVisible)

        val areIMsVisible = showFields and SHOW_IMS_FIELD != 0
        binding.contactImsImage.beVisibleIf(areIMsVisible)
        binding.contactImsHolder.beVisibleIf(areIMsVisible)
        binding.contactImsAddNew.beVisibleIf(areIMsVisible)

        val isOrganizationVisible = showFields and SHOW_ORGANIZATION_FIELD != 0
        binding.contactOrganizationCompany.beVisibleIf(isOrganizationVisible)
        binding.contactOrganizationJobPosition.beVisibleIf(isOrganizationVisible)
        binding.contactOrganizationImage.beVisibleIf(isOrganizationVisible)

        val areEventsVisible = showFields and SHOW_EVENTS_FIELD != 0
        binding.contactEventsImage.beVisibleIf(areEventsVisible)
        binding.contactEventsHolder.beVisibleIf(areEventsVisible)
        binding.contactEventsAddNew.beVisibleIf(areEventsVisible)

        val areWebsitesVisible = showFields and SHOW_WEBSITES_FIELD != 0
        binding.contactWebsitesImage.beVisibleIf(areWebsitesVisible)
        binding.contactWebsitesHolder.beVisibleIf(areWebsitesVisible)
        binding.contactWebsitesAddNew.beVisibleIf(areWebsitesVisible)

        val areGroupsVisible = showFields and SHOW_GROUPS_FIELD != 0
        binding.contactGroupsImage.beVisibleIf(areGroupsVisible)
        binding.contactGroupsHolder.beVisibleIf(areGroupsVisible)
        binding.contactGroupsAddNew.beVisibleIf(areGroupsVisible)

        val areNotesVisible = showFields and SHOW_NOTES_FIELD != 0
        binding.contactNotes.beVisibleIf(areNotesVisible)
        binding.contactNotesImage.beVisibleIf(areNotesVisible)

        val isRingtoneVisible = showFields and SHOW_RINGTONE_FIELD != 0
        binding.contactRingtone.beVisibleIf(isRingtoneVisible)
        binding.contactRingtoneImage.beVisibleIf(isRingtoneVisible)
    }

    private fun setupEditContact() {
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        setupNames()
        setupPhoneNumbers()
        setupEmails()
        setupAddresses()
        setupIMs()
        setupNotes()
        setupOrganization()
        setupWebsites()
        setupEvents()
        setupGroups()
        setupContactSource()
    }

    private fun setupNames() {
        contact!!.apply {
            binding.contactPrefix.setText(prefix)
            binding.contactFirstName.setText(firstName)
            binding.contactMiddleName.setText(middleName)
            binding.contactSurname.setText(surname)
            binding.contactSuffix.setText(suffix)
            binding.contactNickname.setText(nickname)
        }
    }

    private fun trackFieldOrigin(field: View, index: Int) {
        val source = baselineContact ?: return
        val count = when (field.parent) {
            binding.contactNumbersHolder -> source.phoneNumbers.size
            binding.contactEmailsHolder -> source.emails.size
            binding.contactAddressesHolder -> source.addresses.size
            binding.contactImsHolder -> source.IMs.size
            binding.contactEventsHolder -> source.events.size
            binding.contactWebsitesHolder -> source.websites.size
            else -> 0
        }
        if (index < count) originalFieldOrigins[field] = index else originalFieldOrigins.remove(field)
    }

    private fun setupPhoneNumbers() {
        val phoneNumbers = contact!!.phoneNumbers

        phoneNumbers.forEachIndexed { index, number ->
            val numberHolderView = binding.contactNumbersHolder.getChildAt(index)
            val numberHolder = if (numberHolderView == null) {
                ItemEditPhoneNumberBinding.inflate(layoutInflater, binding.contactNumbersHolder, false).apply {
                    binding.contactNumbersHolder.addView(root)
                }
            } else {
                ItemEditPhoneNumberBinding.bind(numberHolderView)
            }

            trackFieldOrigin(numberHolder.root, index)
            numberHolder.apply {
                // shown formatted for the phone's country like in the contact detail; an unchanged number
                // is saved back in its original form, see getFilledPhoneNumbers()
                val shownNumber = if (config.formatPhoneNumbers) number.value.formatPhoneNumber() else number.value
                contactNumber.setText(shownNumber)
                contactNumber.setTag(R.id.dpad_number_shown, shownNumber)
                contactNumber.setTag(R.id.dpad_number_original, number.value)
                contactNumber.tag = number.normalizedNumber
                setupPhoneNumberTypePicker(contactNumberType, number.type, number.label)
                if (highlightLastPhoneNumber && index == phoneNumbers.size - 1) {
                    numberViewToColor = contactNumber
                }

                defaultToggleIcon.tag = if (number.isPrimary) 1 else 0
            }
        }

        initNumberHolders()
    }

    private fun setDefaultNumber(selected: ImageView) {
        val numbersCount = binding.contactNumbersHolder.childCount
        for (i in 0 until numbersCount) {
            val toggleIcon = ItemEditPhoneNumberBinding.bind(binding.contactNumbersHolder.getChildAt(i)).defaultToggleIcon
            if (toggleIcon != selected) {
                toggleIcon.tag = 0
            }
        }

        selected.tag = if (selected.tag == 1) 0 else 1

        initNumberHolders()
    }

    private fun initNumberHolders() {
        val numbersCount = binding.contactNumbersHolder.childCount

        if (numbersCount == 1) {
            ItemEditPhoneNumberBinding.bind(binding.contactNumbersHolder.getChildAt(0)).defaultToggleIcon.beGone()
            return
        }

        for (i in 0 until numbersCount) {
            val toggleIcon = ItemEditPhoneNumberBinding.bind(binding.contactNumbersHolder.getChildAt(i)).defaultToggleIcon
            val isPrimary = toggleIcon.tag == 1

            val drawableId = if (isPrimary) {
                org.fossify.commons.R.drawable.ic_star_vector
            } else {
                org.fossify.commons.R.drawable.ic_star_outline_vector
            }

            val drawable = ContextCompat.getDrawable(this@EditContactActivity, drawableId)
            drawable?.apply {
                mutate()
                setTint(getProperTextColor())
            }

            toggleIcon.setImageDrawable(drawable)
            toggleIcon.beVisible()
            toggleIcon.setOnClickListener {
                setDefaultNumber(toggleIcon)
            }
        }
    }

    private fun setupEmails() {
        contact!!.emails.forEachIndexed { index, email ->
            val emailHolderView = binding.contactEmailsHolder.getChildAt(index)
            val emailHolder = if (emailHolderView == null) {
                ItemEditEmailBinding.inflate(layoutInflater, binding.contactEmailsHolder, false).apply {
                    binding.contactEmailsHolder.addView(root)
                }
            } else {
                ItemEditEmailBinding.bind(emailHolderView)
            }

            trackFieldOrigin(emailHolder.root, index)
            emailHolder.apply {
                contactEmail.setText(email.value)
                setupEmailTypePicker(contactEmailType, email.type, email.label)
                if (highlightLastEmail && index == contact!!.emails.size - 1) {
                    emailViewToColor = contactEmail
                }
            }
        }
    }

    private fun setupAddresses() {
        if (binding.contactAddressesHolder.childCount > 0 &&
            (binding.contactAddressesHolder.getChildAt(0).id == R.id.contact_structured_address_holder) !=
                (config.showContactFields and SHOW_STRUCTURED_ADDRESSES_FIELD != 0)) {
            // Config was changed with edit view loaded
            binding.contactAddressesHolder.removeAllViews()
        }
        contact!!.addresses.forEachIndexed { index, address ->
            var addressHolderView = binding.contactAddressesHolder.getChildAt(index)
            if (config.showContactFields and SHOW_STRUCTURED_ADDRESSES_FIELD != 0) {
                var structuredAddressHolder = if (addressHolderView == null) {
                    ItemEditStructuredAddressBinding.inflate(layoutInflater, binding.contactAddressesHolder, false).apply {
                        binding.contactAddressesHolder.addView(root)
                    }
                } else {
                    ItemEditStructuredAddressBinding.bind(addressHolderView)
                }

                trackFieldOrigin(structuredAddressHolder.root, index)
                structuredAddressHolder.apply {
                    contactStreet.setText(address.street)
                    contactNeighborhood.setText(address.neighborhood)
                    contactCity.setText(address.city)
                    contactPostcode.setText(address.postcode)
                    contactPobox.setText(address.pobox)
                    contactRegion.setText(address.region)
                    contactCountry.setText(address.country)
                    setupAddressTypePicker(contactStructuredAddressType, address.type, address.label)
                }
            } else {
                val addressHolder = if (addressHolderView == null) {
                    ItemEditAddressBinding.inflate(layoutInflater, binding.contactAddressesHolder, false).apply {
                        binding.contactAddressesHolder.addView(root)
                    }
                } else {
                    ItemEditAddressBinding.bind(addressHolderView)
                }

                trackFieldOrigin(addressHolder.root, index)
                addressHolder.apply {
                    contactAddress.setText(address.value)
                    setupAddressTypePicker(contactAddressType, address.type, address.label)
                }
            }
        }
    }

    private fun setupIMs() {
        contact!!.IMs.forEachIndexed { index, IM ->
            val imHolderView = binding.contactImsHolder.getChildAt(index)
            val imHolder = if (imHolderView == null) {
                ItemEditImBinding.inflate(layoutInflater, binding.contactImsHolder, false).apply {
                    binding.contactImsHolder.addView(root)
                }
            } else {
                ItemEditImBinding.bind(imHolderView)
            }

            trackFieldOrigin(imHolder.root, index)
            imHolder.apply {
                contactIm.setText(IM.value)
                setupIMTypePicker(contactImType, IM.type, IM.label)
            }
        }
    }

    private fun setupNotes() {
        binding.contactNotes.setText(contact!!.notes)
    }

    private fun setupRingtone() {
        binding.contactRingtone.setOnClickListener {
            hideKeyboard()
            val ringtonePickerIntent = getRingtonePickerIntent()
            try {
                startActivityForResult(ringtonePickerIntent, INTENT_SELECT_RINGTONE)
            } catch (e: Exception) {
                val currentRingtone = contact!!.ringtone ?: getDefaultAlarmSound(RingtoneManager.TYPE_RINGTONE).uri
                SelectAlarmSoundDialog(this, currentRingtone, AudioManager.STREAM_RING, PICK_RINGTONE_INTENT_ID, RingtoneManager.TYPE_RINGTONE, true,
                    onAlarmPicked = {
                        contact!!.ringtone = it?.uri
                        binding.contactRingtone.text = it?.title
                    }, onAlarmSoundDeleted = {}
                )
            }
        }

        val ringtone = contact!!.ringtone
        if (ringtone?.isEmpty() == true) {
            binding.contactRingtone.text = getString(org.fossify.commons.R.string.no_sound)
        } else if (ringtone?.isNotEmpty() == true) {
            if (ringtone == SILENT) {
                binding.contactRingtone.text = getString(org.fossify.commons.R.string.no_sound)
            } else {
                binding.contactRingtone.text = getRingtoneTitle(Uri.parse(ringtone))
            }
        } else {
            val default = getDefaultAlarmSound(RingtoneManager.TYPE_RINGTONE)
            binding.contactRingtone.text = default.title
        }
    }

    private fun setupOrganization() {
        binding.contactOrganizationCompany.setText(contact!!.organization.company)
        binding.contactOrganizationJobPosition.setText(contact!!.organization.jobPosition)
    }

    private fun setupWebsites() {
        contact!!.websites.forEachIndexed { index, website ->
            val websitesHolderView = binding.contactWebsitesHolder.getChildAt(index)
            val websitesHolder = if (websitesHolderView == null) {
                ItemEditWebsiteBinding.inflate(layoutInflater, binding.contactWebsitesHolder, false).apply {
                    binding.contactWebsitesHolder.addView(root)
                }
            } else {
                ItemEditWebsiteBinding.bind(websitesHolderView)
            }

            trackFieldOrigin(websitesHolder.root, index)
            websitesHolder.contactWebsite.setText(website)
        }
    }

    private fun setupEvents() {
        contact!!.events.forEachIndexed { index, event ->
            val eventHolderView = binding.contactEventsHolder.getChildAt(index)
            val eventHolder = if (eventHolderView == null) {
                ItemEventBinding.inflate(layoutInflater, binding.contactEventsHolder, false).apply {
                    binding.contactEventsHolder.addView(root)
                }
            } else {
                ItemEventBinding.bind(eventHolderView)
            }

            trackFieldOrigin(eventHolder.root, index)
            eventHolder.apply {
                val contactEvent = contactEvent.apply {
                    event.value.getDateTimeFromDateString(true, this)
                    tag = event.value
                    alpha = 1f
                }

                setupEventTypePicker(this, event.type)

                contactEventRemove.apply {
                    beVisible()
                    applyColorFilter(getProperPrimaryColor())
                    background.applyColorFilter(getProperTextColor())
                    setOnClickListener {
                        resetContactEvent(contactEvent, this)
                    }
                }
            }
        }
    }

    private fun setupGroups() {
        binding.contactGroupsHolder.removeAllViews()
        val groups = contact!!.groups
        groups.forEachIndexed { index, group ->
            val groupHolderView = binding.contactGroupsHolder.getChildAt(index)
            val groupHolder = if (groupHolderView == null) {
                ItemEditGroupBinding.inflate(layoutInflater, binding.contactGroupsHolder, false).apply {
                    binding.contactGroupsHolder.addView(root)
                }
            } else {
                ItemEditGroupBinding.bind(groupHolderView)
            }

            groupHolder.apply {
                contactGroup.apply {
                    text = group.title
                    setTextColor(getProperTextColor())
                    tag = group.id
                    alpha = 1f
                }

                root.setOnClickListener {
                    showSelectGroupsDialog()
                }

                contactGroupRemove.apply {
                    beVisible()
                    applyColorFilter(getProperPrimaryColor())
                    background.applyColorFilter(getProperTextColor())
                    setOnClickListener {
                        removeGroup(group.id!!)
                    }
                }
            }
        }

        if (groups.isEmpty()) {
            ItemEditGroupBinding.inflate(layoutInflater, binding.contactGroupsHolder, false).apply {
                contactGroup.apply {
                    alpha = 0.5f
                    text = getString(R.string.no_groups)
                    setTextColor(getProperTextColor())
                }

                binding.contactGroupsHolder.addView(root)
                contactGroupRemove.beGone()
                root.setOnClickListener {
                    showSelectGroupsDialog()
                }
            }
        }
    }

    private fun setupContactSource() {
        originalContactSource = contact!!.source
        editorAccount = if (contact!!.isPrivate()) EditorAccount.PRIVATE else originalRevision?.account ?: editorAccount
        updateSourceLabel(originalContactSource)
    }

    private fun updateSourceLabel(source: String) {
        getPublicContactSource(source) { label ->
            runOnUiThread {
                if (!isDestroyed && !isFinishing && contact?.source == source) {
                    binding.contactSource.text = label.ifEmpty { getString(R.string.phone_storage) }
                }
            }
        }
    }

    private fun setupNewContact() {
        editorAccount = if (!hasContactPermissions() || config.lastUsedContactSource == SMT_PRIVATE) EditorAccount.PRIVATE
            else runCatching { EditorAccount.local(this) }.getOrDefault(EditorAccount.PRIVATE)
        originalContactSource = editorAccount.source
        contact = getEmptyContact().copy(source = originalContactSource)
        updateSourceLabel(originalContactSource)
    }

    private fun setupTypePickers() {
        if (contact!!.phoneNumbers.isEmpty()) {
            val numberHolder = ItemEditPhoneNumberBinding.bind(binding.contactNumbersHolder.firstRow { ItemEditPhoneNumberBinding.inflate(layoutInflater, it, false).root })
            numberHolder.contactNumberType.apply {
                setupPhoneNumberTypePicker(this, DEFAULT_PHONE_NUMBER_TYPE, "")
            }
        }

        if (contact!!.emails.isEmpty()) {
            val emailHolder = ItemEditEmailBinding.bind(binding.contactEmailsHolder.firstRow { ItemEditEmailBinding.inflate(layoutInflater, it, false).root })
            emailHolder.contactEmailType.apply {
                setupEmailTypePicker(this, DEFAULT_EMAIL_TYPE, "")
            }
        }

        if (contact!!.addresses.isEmpty()) {
            addNewAddressField()
        }

        if (contact!!.IMs.isEmpty()) {
            val IMHolder = ItemEditImBinding.bind(binding.contactImsHolder.firstRow { ItemEditImBinding.inflate(layoutInflater, it, false).root })
            IMHolder.contactImType.apply {
                setupIMTypePicker(this, DEFAULT_IM_TYPE, "")
            }
        }

        if (contact!!.events.isEmpty()) {
            val eventHolder = ItemEventBinding.bind(binding.contactEventsHolder.firstRow { ItemEventBinding.inflate(layoutInflater, it, false).root })
            eventHolder.apply {
                setupEventTypePicker(this)
            }
        }

        if (contact!!.groups.isEmpty()) {
            val groupsHolder = ItemEditGroupBinding.bind(binding.contactGroupsHolder.getChildAt(0))
            groupsHolder.contactGroup.apply {
                setupGroupsPicker(this)
            }
        }
    }

    private fun setupPhoneNumberTypePicker(numberTypeField: TextView, type: Int, label: String) {
        numberTypeField.apply {
            text = getPhoneNumberTypeText(type, label)
            setOnClickListener {
                showNumberTypePicker(it as TextView)
            }
        }
    }

    private fun setupEmailTypePicker(emailTypeField: TextView, type: Int, label: String) {
        emailTypeField.apply {
            text = getEmailTypeText(type, label)
            setOnClickListener {
                showEmailTypePicker(it as TextView)
            }
        }
    }

    private fun setupAddressTypePicker(addressTypeField: TextView, type: Int, label: String) {
        addressTypeField.apply {
            text = getAddressTypeText(type, label)
            setOnClickListener {
                showAddressTypePicker(it as TextView)
            }
        }
    }

    private fun setupIMTypePicker(imTypeField: TextView, type: Int, label: String) {
        imTypeField.apply {
            text = getIMTypeText(type, label)
            setOnClickListener {
                showIMTypePicker(it as TextView)
            }
        }
    }

    private fun setupEventTypePicker(eventHolder: ItemEventBinding, type: Int = DEFAULT_EVENT_TYPE) {
        eventHolder.contactEventType.apply {
            setText(getEventTextId(type))
            setOnClickListener {
                showEventTypePicker(it as TextView)
            }
        }

        val eventField = eventHolder.contactEvent
        eventField.setOnClickListener {
            MyDatePickerDialog(this, eventField.tag?.toString() ?: "") { dateTag ->
                eventField.apply {
                    dateTag.getDateTimeFromDateString(true, this)
                    tag = dateTag
                    alpha = 1f
                }
            }
        }

        eventHolder.contactEventRemove.apply {
            applyColorFilter(getProperPrimaryColor())
            background.applyColorFilter(getProperTextColor())
            setOnClickListener {
                resetContactEvent(eventField, this@apply)
            }
        }
    }

    private fun setupGroupsPicker(groupTitleField: TextView, group: Group? = null) {
        groupTitleField.apply {
            text = group?.title ?: getString(R.string.no_groups)
            alpha = if (group == null) 0.5f else 1f
            setOnClickListener {
                showSelectGroupsDialog()
            }
        }
    }

    private fun resetContactEvent(contactEvent: TextView, removeContactEventButton: ImageView) {
        contactEvent.apply {
            text = getString(org.fossify.commons.R.string.unknown)
            tag = ""
            alpha = 0.5f
        }
        removeContactEventButton.beGone()
    }

    private fun removeGroup(id: Long) {
        contact!!.groups = contact!!.groups.filterTo(arrayListOf()) { it.id != id }
        setupGroups()
    }

    private fun showNumberTypePicker(numberTypeField: TextView) {
        val items = arrayListOf(
            RadioItem(Phone.TYPE_MOBILE, getString(org.fossify.commons.R.string.mobile)),
            RadioItem(Phone.TYPE_HOME, getString(org.fossify.commons.R.string.home)),
            RadioItem(Phone.TYPE_WORK, getString(org.fossify.commons.R.string.work)),
            RadioItem(Phone.TYPE_MAIN, getString(org.fossify.commons.R.string.main_number)),
            RadioItem(Phone.TYPE_FAX_WORK, getString(org.fossify.commons.R.string.work_fax)),
            RadioItem(Phone.TYPE_FAX_HOME, getString(org.fossify.commons.R.string.home_fax)),
            RadioItem(Phone.TYPE_PAGER, getString(org.fossify.commons.R.string.pager)),
            RadioItem(Phone.TYPE_OTHER, getString(org.fossify.commons.R.string.other)),
            RadioItem(Phone.TYPE_CUSTOM, getString(org.fossify.commons.R.string.custom))
        )

        val currentNumberTypeId = getPhoneNumberTypeId(numberTypeField.value)
        DpadRadioGroupDialog(this, items, currentNumberTypeId) {
            if (it as Int == Phone.TYPE_CUSTOM) {
                CustomLabelDialog(this) {
                    numberTypeField.text = it
                }
            } else {
                numberTypeField.text = getPhoneNumberTypeText(it, "")
            }
        }
    }

    private fun showEmailTypePicker(emailTypeField: TextView) {
        val items = arrayListOf(
            RadioItem(CommonDataKinds.Email.TYPE_HOME, getString(org.fossify.commons.R.string.home)),
            RadioItem(CommonDataKinds.Email.TYPE_WORK, getString(org.fossify.commons.R.string.work)),
            RadioItem(CommonDataKinds.Email.TYPE_MOBILE, getString(org.fossify.commons.R.string.mobile)),
            RadioItem(CommonDataKinds.Email.TYPE_OTHER, getString(org.fossify.commons.R.string.other)),
            RadioItem(CommonDataKinds.Email.TYPE_CUSTOM, getString(org.fossify.commons.R.string.custom))
        )

        val currentEmailTypeId = getEmailTypeId(emailTypeField.value)
        DpadRadioGroupDialog(this, items, currentEmailTypeId) {
            if (it as Int == CommonDataKinds.Email.TYPE_CUSTOM) {
                CustomLabelDialog(this) {
                    emailTypeField.text = it
                }
            } else {
                emailTypeField.text = getEmailTypeText(it, "")
            }
        }
    }

    private fun showAddressTypePicker(addressTypeField: TextView) {
        val items = arrayListOf(
            RadioItem(StructuredPostal.TYPE_HOME, getString(org.fossify.commons.R.string.home)),
            RadioItem(StructuredPostal.TYPE_WORK, getString(org.fossify.commons.R.string.work)),
            RadioItem(StructuredPostal.TYPE_OTHER, getString(org.fossify.commons.R.string.other)),
            RadioItem(StructuredPostal.TYPE_CUSTOM, getString(org.fossify.commons.R.string.custom))
        )

        val currentAddressTypeId = getAddressTypeId(addressTypeField.value)
        DpadRadioGroupDialog(this, items, currentAddressTypeId) {
            if (it as Int == StructuredPostal.TYPE_CUSTOM) {
                CustomLabelDialog(this) {
                    addressTypeField.text = it
                }
            } else {
                addressTypeField.text = getAddressTypeText(it, "")
            }
        }
    }

    private fun showIMTypePicker(imTypeField: TextView) {
        val items = arrayListOf(
            RadioItem(Im.PROTOCOL_AIM, getString(R.string.aim)),
            RadioItem(Im.PROTOCOL_MSN, getString(R.string.windows_live)),
            RadioItem(Im.PROTOCOL_YAHOO, getString(R.string.yahoo)),
            RadioItem(Im.PROTOCOL_SKYPE, getString(R.string.skype)),
            RadioItem(Im.PROTOCOL_QQ, getString(R.string.qq)),
            RadioItem(Im.PROTOCOL_GOOGLE_TALK, getString(R.string.hangouts)),
            RadioItem(Im.PROTOCOL_ICQ, getString(R.string.icq)),
            RadioItem(Im.PROTOCOL_JABBER, getString(R.string.jabber)),
            RadioItem(Im.PROTOCOL_CUSTOM, getString(org.fossify.commons.R.string.custom))
        )

        val currentIMTypeId = getIMTypeId(imTypeField.value)
        DpadRadioGroupDialog(this, items, currentIMTypeId) {
            if (it as Int == Im.PROTOCOL_CUSTOM) {
                CustomLabelDialog(this) {
                    imTypeField.text = it
                }
            } else {
                imTypeField.text = getIMTypeText(it, "")
            }
        }
    }

    private fun showEventTypePicker(eventTypeField: TextView) {
        val items = arrayListOf(
            RadioItem(CommonDataKinds.Event.TYPE_ANNIVERSARY, getString(org.fossify.commons.R.string.anniversary)),
            RadioItem(CommonDataKinds.Event.TYPE_BIRTHDAY, getString(org.fossify.commons.R.string.birthday)),
            RadioItem(CommonDataKinds.Event.TYPE_OTHER, getString(org.fossify.commons.R.string.other))
        )

        val currentEventTypeId = getEventTypeId(eventTypeField.value)
        DpadRadioGroupDialog(this, items, currentEventTypeId) {
            eventTypeField.setText(getEventTextId(it as Int))
        }
    }

    private fun showSelectGroupsDialog() {
        SelectGroupsDialog(this@EditContactActivity, contact!!.groups) {
            contact!!.groups = it
            setupGroups()
        }
    }

    private fun showSelectContactSourceDialog() {
        val target = contact ?: return
        if (saveGate.active || deleteGate.active) return
        val requestRevision = ++sourceRevision
        showContactSourcePicker(editorAccount) { selected, label ->
            runOnUiThread {
                if (isDestroyed || isFinishing || saveGate.active || deleteGate.active || contact !== target || sourceRevision != requestRevision) return@runOnUiThread
                editorAccount = selected
                target.source = selected.source
                binding.contactSource.text = label.ifEmpty { getString(R.string.phone_storage) }
            }
        }
    }

    private var movePreviewOpen = false

    private fun saveContact(confirmedCopyOnly: Boolean? = null) {
        if (saveGate.active || deleteGate.active || movePreviewOpen || contact == null) {
            return
        }

        val contactFields = arrayListOf(
            binding.contactPrefix, binding.contactFirstName, binding.contactMiddleName, binding.contactSurname, binding.contactSuffix, binding.contactNickname,
            binding.contactNotes, binding.contactOrganizationCompany, binding.contactOrganizationJobPosition
        )

        if (contactFields.all { it.value.isEmpty() }) {
            if (currentContactPhotoPath.isEmpty() &&
                getFilledPhoneNumbers().isEmpty() &&
                getFilledEmails().isEmpty() &&
                getFilledAddresses().isEmpty() &&
                getFilledIMs().isEmpty() &&
                getFilledEvents().isEmpty() &&
                getFilledWebsites().isEmpty()
            ) {
                toast(R.string.fields_empty)
                return
            }
        }

        val original = baselineContact?.copy(source = originalContactSource) ?: return
        val origins = mutableMapOf<String, List<Int?>>()
        val draft = fillContactValues(origins)
        val destination = editorAccount
        val from = if (original.isPrivate()) EditorAccount.PRIVATE else originalRevision?.account
        val moving = original.id != 0 && from != destination
        if ((!draft.isPrivate() || (moving && !original.isPrivate())) && !hasContactPermissions()) {
            toast(R.string.contact_write_permission_required)
            return
        }
        if (moving && confirmedCopyOnly == null) {
            if (!saveGate.begin()) return
            val expected = originalRevision
            val target = contact
            ensureBackgroundThread {
                val preview = runCatching {
                    if (!sourceStillCurrent(original, expected)) return@runCatching null
                    if (original.isPrivate()) original.photo != null || original.photoUri.isNotBlank()
                    else expected?.let { AtomicContactWrites(this).hasUnrepresentedMoveData(original, it) } ?: true
                }.getOrNull()
                runOnUiThread {
                    saveGate.finish()
                    if (isDestroyed || isFinishing || !hasWindowFocus() || contact !== target || editorAccount != destination) return@runOnUiThread
                    if (preview == null) {
                        toast(R.string.contacts_changed_during_edit)
                        return@runOnUiThread
                    }
                    val message = when {
                        preview -> R.string.contacts_confirm_copy_only
                        draft.groups.isNotEmpty() -> R.string.contact_move_without_groups
                        else -> R.string.contacts_confirm_account_move
                    }
                    movePreviewOpen = true
                    val dialog = showOwnedDpadConfirmation(this, getString(message)) {
                        movePreviewOpen = false
                        if (contact === target && editorAccount == destination) saveContact(confirmedCopyOnly = preview)
                    }
                    if (dialog == null) movePreviewOpen = false else dialog.setOnDismissListener { movePreviewOpen = false }
                }
            }
            return
        }
        if (!saveGate.begin()) return
        ++sourceRevision
        hideKeyboard()

        val expected = originalRevision
        if (original.id == 0) toast(R.string.inserting)
        ensureBackgroundThread {
            val provider = AtomicContactWrites(this)
            val result = runCatching {
                val helper = ContactsHelper(this)
                fun insert(target: Contact): Boolean =
                    if (destination.privateStore) helper.insertContact(target) else provider.insert(target, destination)
                fun privateWrite(action: () -> Boolean): Boolean {
                    val db = ContactsDatabase.getInstance(applicationContext) ?: return false
                    return db.runInTransaction(Callable {
                        if (!sourceStillCurrent(original, null)) false
                        else {
                            check(action()) { "Private contact write did not complete" }
                            true
                        }
                    })
                }
                val photoChanged = original.photoUri != draft.photoUri ||
                    (original.isPrivate() && (original.photo == null) != (draft.photo == null))
                when {
                    moving -> moveContact(
                        insert = {
                            if (!sourceStillCurrent(original, expected)) false
                            else insert(draft.copy(id = 0, contactId = 0, groups = arrayListOf()))
                        },
                        removeOriginal = {
                            if (confirmedCopyOnly == true) false
                            else if (original.isPrivate()) {
                                if (original.photo != null || original.photoUri.isNotBlank()) false
                                else deletePrivateContactSnapshot(original)
                            } else expected?.let {
                                !provider.hasUnrepresentedMoveData(original, it) && provider.delete(it)
                            } == true
                        }
                    )
                    original.id == 0 -> if (insert(draft)) ContactWriteResult.SAVED else ContactWriteResult.FAILED
                    original.isPrivate() -> if (privateWrite {
                        helper.updateContact(draft, getPhotoUpdateStatus(original.photoUri, draft.photoUri))
                    }) ContactWriteResult.SAVED else ContactWriteResult.FAILED
                    expected != null && provider.update(original, draft, expected, photoChanged, origins) -> ContactWriteResult.SAVED
                    else -> ContactWriteResult.FAILED
                }
            }.getOrElse {
                if (original.id != 0 && !runCatching { sourceStillCurrent(original, expected) }.getOrDefault(false))
                    ContactWriteResult.STALE else ContactWriteResult.FAILED
            }
            completeSave(result, draft.source)
        }
    }

    private fun completeSave(result: ContactWriteResult, source: String) {
        runOnUiThread {
            saveGate.finish()
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (result == ContactWriteResult.FAILED || result == ContactWriteResult.STALE) {
                toast(if (result == ContactWriteResult.STALE) R.string.contacts_changed_during_edit else R.string.contact_save_failed)
                return@runOnUiThread
            }
            config.lastUsedContactSource = source
            ContactsChanges.pending = true
            if (result == ContactWriteResult.COPY_SAVED) toast(R.string.contact_move_copy_only)
            setResult(Activity.RESULT_OK)
            hideKeyboard()
            finish()
        }
    }

    private fun fillContactValues(origins: MutableMap<String, List<Int?>>? = null): Contact {
        fun <T> tracked(mime: String, collect: ((View) -> Unit) -> T): T {
            val list = arrayListOf<Int?>()
            val result = collect { list += originalFieldOrigins[it] }
            origins?.put(mime, list)
            return result
        }
        val filledPhoneNumbers = tracked(Phone.CONTENT_ITEM_TYPE, ::getFilledPhoneNumbers)
        val filledEmails = tracked(CommonDataKinds.Email.CONTENT_ITEM_TYPE, ::getFilledEmails)
        val filledAddresses = tracked(StructuredPostal.CONTENT_ITEM_TYPE, ::getFilledAddresses)
        val filledIMs = tracked(Im.CONTENT_ITEM_TYPE, ::getFilledIMs)
        val filledEvents = tracked(CommonDataKinds.Event.CONTENT_ITEM_TYPE, ::getFilledEvents)
        val filledWebsites = tracked(Website.CONTENT_ITEM_TYPE, ::getFilledWebsites)

        val newContact = contact!!.copy(
            prefix = binding.contactPrefix.value,
            firstName = binding.contactFirstName.value,
            middleName = binding.contactMiddleName.value,
            surname = binding.contactSurname.value,
            suffix = binding.contactSuffix.value,
            nickname = binding.contactNickname.value,
            photoUri = currentContactPhotoPath,
            phoneNumbers = filledPhoneNumbers,
            emails = filledEmails,
            addresses = filledAddresses,
            IMs = filledIMs,
            events = filledEvents,
            starred = if (isContactStarred()) 1 else 0,
            notes = binding.contactNotes.value,
            websites = filledWebsites,
        )

        val company = binding.contactOrganizationCompany.value
        val jobPosition = binding.contactOrganizationJobPosition.value
        newContact.organization = Organization(company, jobPosition)
        return newContact
    }

    private fun getFilledPhoneNumbers(record: (View) -> Unit = {}): ArrayList<PhoneNumber> {
        val phoneNumbers = ArrayList<PhoneNumber>()
        val numbersCount = binding.contactNumbersHolder.childCount
        for (i in 0 until numbersCount) {
            val numberHolder = ItemEditPhoneNumberBinding.bind(binding.contactNumbersHolder.getChildAt(i))
            val typedNumber = numberHolder.contactNumber.value
            val number = if (typedNumber == numberHolder.contactNumber.getTag(R.id.dpad_number_shown)) {
                numberHolder.contactNumber.getTag(R.id.dpad_number_original) as String
            } else {
                typedNumber
            }
            val numberType = getPhoneNumberTypeId(numberHolder.contactNumberType.value)
            val numberLabel = if (numberType == Phone.TYPE_CUSTOM) numberHolder.contactNumberType.value else ""

            if (number.isNotEmpty()) {
                var normalizedNumber = number.normalizePhoneNumber()

                // fix a glitch when onBackPressed the app thinks that a number changed because we fetched
                // normalized number +421903123456, then at getting it from the input field we get 0903123456, can happen at WhatsApp contacts
                val fetchedNormalizedNumber = numberHolder.contactNumber.tag?.toString() ?: ""
                if (PhoneNumberUtils.compare(number.normalizePhoneNumber(), fetchedNormalizedNumber)) {
                    normalizedNumber = fetchedNormalizedNumber
                }

                val isPrimary = numberHolder.defaultToggleIcon.tag == 1
                record(numberHolder.root)
                phoneNumbers.add(PhoneNumber(number, numberType, numberLabel, normalizedNumber, isPrimary))
            }
        }
        return phoneNumbers
    }

    private fun getFilledEmails(record: (View) -> Unit = {}): ArrayList<Email> {
        val emails = ArrayList<Email>()
        val emailsCount = binding.contactEmailsHolder.childCount
        for (i in 0 until emailsCount) {
            val emailHolder = ItemEditEmailBinding.bind(binding.contactEmailsHolder.getChildAt(i))
            val email = emailHolder.contactEmail.value
            val emailType = getEmailTypeId(emailHolder.contactEmailType.value)
            val emailLabel = if (emailType == CommonDataKinds.Email.TYPE_CUSTOM) emailHolder.contactEmailType.value else ""

            if (email.isNotEmpty()) {
                record(emailHolder.root)
                emails.add(Email(email, emailType, emailLabel))
            }
        }
        return emails
    }

    private fun getFilledAddresses(record: (View) -> Unit = {}): ArrayList<Address> {
        val addresses = ArrayList<Address>()
        val addressesCount = binding.contactAddressesHolder.childCount
        for (i in 0 until addressesCount) {
            val addressHolderView = binding.contactAddressesHolder.getChildAt(i)
            // Don't rely on config.showContactFields since that might just have changed
            if (addressHolderView.id == R.id.contact_structured_address_holder) {
                val structuredAddressHolder = ItemEditStructuredAddressBinding.bind(addressHolderView)
                val street = structuredAddressHolder.contactStreet.value
                val neighborhood = structuredAddressHolder.contactNeighborhood.value
                val city = structuredAddressHolder.contactCity.value
                val postcode = structuredAddressHolder.contactPostcode.value
                val pobox = structuredAddressHolder.contactPobox.value
                val region = structuredAddressHolder.contactRegion.value
                val country = structuredAddressHolder.contactCountry.value

                /* from DAVdroid */
                val lineStreet = arrayOf(street, pobox, neighborhood).filter { it.isNotEmpty() }.joinToString(" ")
                val lineLocality = arrayOf(postcode, city).filter { it.isNotEmpty() }.joinToString(" ")
                val lines = LinkedList<String>()
                if (lineStreet.isNotEmpty()) lines += lineStreet
                if (lineLocality.isNotEmpty()) lines += lineLocality
                if (region.isNotEmpty()) lines += region
                if (country.isNotEmpty()) lines += country.uppercase(Locale.getDefault())
                val address  = lines.joinToString("\n")
                val addressType = getAddressTypeId(structuredAddressHolder.contactStructuredAddressType.value)
                val addressLabel = if (addressType == StructuredPostal.TYPE_CUSTOM)
                     structuredAddressHolder.contactStructuredAddressType.value else ""

                val original = originalFieldOrigins[addressHolderView]?.let { baselineContact?.addresses?.getOrNull(it) }
                val untouchedParts = original != null && original.country == country && original.region == region &&
                    original.city == city && original.postcode == postcode && original.pobox == pobox &&
                    original.street == street && original.neighborhood == neighborhood
                val displayAddress = if (untouchedParts) checkNotNull(original).value else address
                if (displayAddress.isNotEmpty()) {
                    record(addressHolderView)
                    addresses.add(Address(displayAddress, addressType, addressLabel, country, region, city, postcode, pobox,
                            street, neighborhood))
                }
            } else {
                val addressHolder = ItemEditAddressBinding.bind(addressHolderView)
                val address = addressHolder.contactAddress.value
                val addressType = getAddressTypeId(addressHolder.contactAddressType.value)
                val addressLabel = if (addressType == StructuredPostal.TYPE_CUSTOM) addressHolder.contactAddressType.value else ""

                if (address.isNotEmpty()) {
                    record(addressHolderView)
                    // DumberKit: an address left as it was keeps its separate parts (city, postcode…), which this
                    // single field doesn't show; without them it counted as changed and saving lost them
                    val original = originalFieldOrigins[addressHolderView]?.let { baselineContact?.addresses?.getOrNull(it) }
                    if (original != null && original.value == address && original.type == addressType && original.label == addressLabel) {
                        addresses.add(original)
                    } else {
                        addresses.add(original?.copy(value = address, type = addressType, label = addressLabel)
                            ?: Address(address, addressType, addressLabel, "", "", "", "", "", "", ""))
                    }
                }
            }
        }
        return addresses
    }

    private fun getFilledIMs(record: (View) -> Unit = {}): ArrayList<IM> {
        val IMs = ArrayList<IM>()
        val IMsCount = binding.contactImsHolder.childCount
        for (i in 0 until IMsCount) {
            val IMsHolder = ItemEditImBinding.bind(binding.contactImsHolder.getChildAt(i))
            val IM = IMsHolder.contactIm.value
            val IMType = getIMTypeId(IMsHolder.contactImType.value)
            val IMLabel = if (IMType == Im.PROTOCOL_CUSTOM) IMsHolder.contactImType.value else ""

            if (IM.isNotEmpty()) {
                record(IMsHolder.root)
                IMs.add(IM(IM, IMType, IMLabel))
            }
        }
        return IMs
    }

    private fun getFilledEvents(record: (View) -> Unit = {}): ArrayList<Event> {
        val unknown = getString(org.fossify.commons.R.string.unknown)
        val events = ArrayList<Event>()
        val eventsCount = binding.contactEventsHolder.childCount
        for (i in 0 until eventsCount) {
            val eventHolder = ItemEventBinding.bind(binding.contactEventsHolder.getChildAt(i))
            val event = eventHolder.contactEvent.value
            val eventType = getEventTypeId(eventHolder.contactEventType.value)

            if (event.isNotEmpty() && event != unknown) {
                record(eventHolder.root)
                events.add(Event(eventHolder.contactEvent.tag.toString(), eventType))
            }
        }
        return events
    }

    private fun getFilledWebsites(record: (View) -> Unit = {}): ArrayList<String> {
        val websites = ArrayList<String>()
        val websitesCount = binding.contactWebsitesHolder.childCount
        for (i in 0 until websitesCount) {
            val websiteHolder = ItemEditWebsiteBinding.bind(binding.contactWebsitesHolder.getChildAt(i))
            val website = websiteHolder.contactWebsite.value
            if (website.isNotEmpty()) {
                record(websiteHolder.root)
                websites.add(website)
            }
        }
        return websites
    }


    private fun getPrimaryNumberStatus(oldPrimary: PhoneNumber?, newPrimary: PhoneNumber?): PrimaryNumberStatus {
        return if (oldPrimary != null && newPrimary != null && oldPrimary != newPrimary) {
            PrimaryNumberStatus.STARRED
        } else if (oldPrimary == null && newPrimary != null) {
            PrimaryNumberStatus.STARRED
        } else if (oldPrimary != null && newPrimary == null) {
            PrimaryNumberStatus.UNSTARRED
        } else {
            PrimaryNumberStatus.UNCHANGED
        }
    }

    private fun getPhotoUpdateStatus(oldUri: String, newUri: String): Int {
        return if (oldUri.isEmpty() && newUri.isNotEmpty()) {
            PHOTO_ADDED
        } else if (oldUri.isNotEmpty() && newUri.isEmpty()) {
            PHOTO_REMOVED
        } else if (oldUri != newUri) {
            PHOTO_CHANGED
        } else {
            PHOTO_UNCHANGED
        }
    }

    private fun addNewPhoneNumberField() {
        val numberHolder = ItemEditPhoneNumberBinding.inflate(layoutInflater, binding.contactNumbersHolder, false)
        updateTextColors(numberHolder.root)
        setupPhoneNumberTypePicker(numberHolder.contactNumberType, DEFAULT_PHONE_NUMBER_TYPE, "")
        binding.contactNumbersHolder.addView(numberHolder.root)
        binding.contactNumbersHolder.onGlobalLayout {
            numberHolder.contactNumber.requestFocus()
            showKeyboard(numberHolder.contactNumber)
        }
        numberHolder.defaultToggleIcon.tag = 0
        initNumberHolders()
    }

    private fun addNewEmailField() {
        val emailHolder = ItemEditEmailBinding.inflate(layoutInflater, binding.contactEmailsHolder, false)
        updateTextColors(emailHolder.root)
        setupEmailTypePicker(emailHolder.contactEmailType, DEFAULT_EMAIL_TYPE, "")
        binding.contactEmailsHolder.addView(emailHolder.root)
        binding.contactEmailsHolder.onGlobalLayout {
            emailHolder.contactEmail.requestFocus()
            showKeyboard(emailHolder.contactEmail)
        }
    }

    private fun addNewAddressField() {
        if (config.showContactFields and SHOW_STRUCTURED_ADDRESSES_FIELD != 0) {
            val structutedAddressHolder = ItemEditStructuredAddressBinding.inflate(layoutInflater,
                binding.contactAddressesHolder, false)
            updateTextColors(structutedAddressHolder.root)
            setupAddressTypePicker(structutedAddressHolder.contactStructuredAddressType, DEFAULT_ADDRESS_TYPE, "")
            binding.contactAddressesHolder.addView(structutedAddressHolder.root)
            binding.contactAddressesHolder.onGlobalLayout {
                structutedAddressHolder.contactStreet.requestFocus()
                showKeyboard(structutedAddressHolder.contactStreet)
            }
        } else {
            val addressHolder = ItemEditAddressBinding.inflate(layoutInflater, binding.contactAddressesHolder, false)
            updateTextColors(addressHolder.root)
            setupAddressTypePicker(addressHolder.contactAddressType, DEFAULT_ADDRESS_TYPE, "")
            binding.contactAddressesHolder.addView(addressHolder.root)
            binding.contactAddressesHolder.onGlobalLayout {
                addressHolder.contactAddress.requestFocus()
                showKeyboard(addressHolder.contactAddress)
            }
        }
    }

    private fun addNewIMField() {
        val IMHolder = ItemEditImBinding.inflate(layoutInflater, binding.contactImsHolder, false)
        updateTextColors(IMHolder.root)
        setupIMTypePicker(IMHolder.contactImType, DEFAULT_IM_TYPE, "")
        binding.contactImsHolder.addView(IMHolder.root)
        binding.contactImsHolder.onGlobalLayout {
            IMHolder.contactIm.requestFocus()
            showKeyboard(IMHolder.contactIm)
        }
    }

    private fun addNewEventField() {
        val eventHolder = ItemEventBinding.inflate(layoutInflater, binding.contactEventsHolder, false)
        updateTextColors(eventHolder.root)
        setupEventTypePicker(eventHolder)
        binding.contactEventsHolder.addView(eventHolder.root)
    }

    private fun toggleFavorite() {
        val isStarred = isContactStarred()
        binding.contactToggleFavorite.apply {
            setImageDrawable(getStarDrawable(!isStarred))
            tag = if (isStarred) 0 else 1

            setOnLongClickListener { toast(R.string.toggle_favorite); true; }
        }
    }

    private fun addNewWebsiteField() {
        val websitesHolder = ItemEditWebsiteBinding.inflate(layoutInflater, binding.contactWebsitesHolder, false)
        updateTextColors(websitesHolder.root)
        binding.contactWebsitesHolder.addView(websitesHolder.root)
        binding.contactWebsitesHolder.onGlobalLayout {
            websitesHolder.contactWebsite.requestFocus()
            showKeyboard(websitesHolder.contactWebsite)
        }
    }

    private fun isContactStarred() = binding.contactToggleFavorite.tag == 1

    private fun getStarDrawable(on: Boolean) =
        resources.getDrawable(if (on) org.fossify.commons.R.drawable.ic_star_vector else org.fossify.commons.R.drawable.ic_star_outline_vector)

    private fun trySetPhoto() {
        val displayed = contact ?: return
        if (pendingPhoto != null || restoringPhoto != null || saveGate.active || deleteGate.active) return
        val items = arrayListOf(
            RadioItem(TAKE_PHOTO, getString(org.fossify.commons.R.string.take_photo)),
            RadioItem(CHOOSE_PHOTO, getString(org.fossify.commons.R.string.choose_photo))
        )

        if (currentContactPhotoPath.isNotEmpty() || displayed.photo != null) {
            items.add(RadioItem(REMOVE_PHOTO, getString(R.string.remove_photo)))
        }

        DpadRadioGroupDialog(this, items) {
            if (displayed !== contact || pendingPhoto != null || saveGate.active || deleteGate.active) return@DpadRadioGroupDialog
            when (it as Int) {
                TAKE_PHOTO -> startTakePhotoIntent()
                CHOOSE_PHOTO -> startChoosePhotoIntent()
                else -> {
                    photoTicket++
                    showPhotoPlaceholder(binding.contactPhoto)
                    binding.contactPhotoBottomShadow.beGone()
                }
            }
        }
    }

    private fun parseIntentData(data: ArrayList<ContentValues>) {
        data.forEach {
            when (it.get(StructuredName.MIMETYPE)) {
                CommonDataKinds.Email.CONTENT_ITEM_TYPE -> parseEmail(it)
                StructuredPostal.CONTENT_ITEM_TYPE -> parseAddress(it)
                CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> parseOrganization(it)
                CommonDataKinds.Event.CONTENT_ITEM_TYPE -> parseEvent(it)
                Website.CONTENT_ITEM_TYPE -> parseWebsite(it)
                Note.CONTENT_ITEM_TYPE -> parseNote(it)
            }
        }
    }

    private fun parseEmail(contentValues: ContentValues) {
        val type = contentValues.getAsInteger(CommonDataKinds.Email.DATA2) ?: DEFAULT_EMAIL_TYPE
        val emailValue = contentValues.getAsString(CommonDataKinds.Email.DATA1) ?: return
        val email = Email(emailValue, type, "")
        contact!!.emails.add(email)
    }

    private fun parseAddress(contentValues: ContentValues) {
        val type = contentValues.getAsInteger(StructuredPostal.DATA2) ?: DEFAULT_ADDRESS_TYPE
        val addressValue = contentValues.getAsString(StructuredPostal.DATA4)
                ?: contentValues.getAsString(StructuredPostal.DATA1) ?: return
        val country = contentValues.getAsString(StructuredPostal.COUNTRY)
        val region = contentValues.getAsString(StructuredPostal.REGION)
        val city = contentValues.getAsString(StructuredPostal.CITY)
        val postcode = contentValues.getAsString(StructuredPostal.POSTCODE)
        val pobox = contentValues.getAsString(StructuredPostal.POBOX)
        val street = contentValues.getAsString(StructuredPostal.STREET)
        val neighborhood = contentValues.getAsString(StructuredPostal.NEIGHBORHOOD)
        val address = Address(addressValue, type, "", country, region, city, postcode, pobox, street, neighborhood)
        contact!!.addresses.add(address)
    }

    private fun parseOrganization(contentValues: ContentValues) {
        val company = contentValues.getAsString(CommonDataKinds.Organization.DATA1) ?: ""
        val jobPosition = contentValues.getAsString(CommonDataKinds.Organization.DATA4) ?: ""
        contact!!.organization = Organization(company, jobPosition)
    }

    private fun parseEvent(contentValues: ContentValues) {
        val type = contentValues.getAsInteger(CommonDataKinds.Event.DATA2) ?: DEFAULT_EVENT_TYPE
        val eventValue = contentValues.getAsString(CommonDataKinds.Event.DATA1) ?: return
        val event = Event(eventValue, type)
        contact!!.events.add(event)
    }

    private fun parseWebsite(contentValues: ContentValues) {
        val website = contentValues.getAsString(Website.DATA1) ?: return
        contact!!.websites.add(website)
    }

    private fun parseNote(contentValues: ContentValues) {
        val note = contentValues.getAsString(Note.DATA1) ?: return
        contact!!.notes = note
    }

    private fun launchPhotoIntent(intent: Intent, kind: Int) {
        try {
            startActivityForResult(intent, kind)
        } catch (e: Exception) {
            pendingPhoto?.input?.delete()
            pendingPhoto?.output?.delete()
            pendingPhoto = null
            if (e is ActivityNotFoundException) toast(org.fossify.commons.R.string.no_app_found)
            else toast(R.string.contacts_photo_retry)
        }
    }

    private fun startTakePhotoIntent() {
        val target = contact ?: return
        hideKeyboard()
        val output = runCatching(::newPhotoCache).getOrElse {
            toast(R.string.contacts_photo_retry)
            return
        }
        val uri = getCachePhotoUri(output)
        pendingPhoto = PhotoRequest(INTENT_TAKE_PHOTO, target, ++photoTicket, output = output)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri("Contact photo output", uri)
        launchPhotoIntent(intent, INTENT_TAKE_PHOTO)
    }

    private fun startChoosePhotoIntent() {
        val target = contact ?: return
        hideKeyboard()
        pendingPhoto = PhotoRequest(INTENT_CHOOSE_PHOTO, target, ++photoTicket)
        val intent = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        try {
            startActivityForResult(intent, INTENT_CHOOSE_PHOTO)
        } catch (_: ActivityNotFoundException) {
            // Some keypad ROMs have a Gallery picker but no generic document picker.
            launchPhotoIntent(Intent(Intent.ACTION_PICK).setType("image/*"), INTENT_CHOOSE_PHOTO)
        } catch (_: Exception) {
            pendingPhoto = null
            toast(R.string.contacts_photo_retry)
        }
    }

    override fun customRingtoneSelected(ringtonePath: String) {
        val target = contact ?: return
        if (saveGate.active || deleteGate.active) return
        target.ringtone = ringtonePath
        binding.contactRingtone.text = ringtonePath.getFilenameFromPath()
    }

    override fun systemRingtoneSelected(uri: Uri?) {
        val target = contact ?: return
        if (saveGate.active || deleteGate.active) return
        target.ringtone = uri?.toString().orEmpty()
        binding.contactRingtone.text = getRingtoneTitle(uri)
    }

    private fun getPhoneNumberTypeId(value: String) = when (value) {
        getString(org.fossify.commons.R.string.mobile) -> Phone.TYPE_MOBILE
        getString(org.fossify.commons.R.string.home) -> Phone.TYPE_HOME
        getString(org.fossify.commons.R.string.work) -> Phone.TYPE_WORK
        getString(org.fossify.commons.R.string.main_number) -> Phone.TYPE_MAIN
        getString(org.fossify.commons.R.string.work_fax) -> Phone.TYPE_FAX_WORK
        getString(org.fossify.commons.R.string.home_fax) -> Phone.TYPE_FAX_HOME
        getString(org.fossify.commons.R.string.pager) -> Phone.TYPE_PAGER
        getString(org.fossify.commons.R.string.other) -> Phone.TYPE_OTHER
        else -> Phone.TYPE_CUSTOM
    }

    private fun getEmailTypeId(value: String) = when (value) {
        getString(org.fossify.commons.R.string.home) -> CommonDataKinds.Email.TYPE_HOME
        getString(org.fossify.commons.R.string.work) -> CommonDataKinds.Email.TYPE_WORK
        getString(org.fossify.commons.R.string.mobile) -> CommonDataKinds.Email.TYPE_MOBILE
        getString(org.fossify.commons.R.string.other) -> CommonDataKinds.Email.TYPE_OTHER
        else -> CommonDataKinds.Email.TYPE_CUSTOM
    }

    private fun getEventTypeId(value: String) = when (value) {
        getString(org.fossify.commons.R.string.anniversary) -> CommonDataKinds.Event.TYPE_ANNIVERSARY
        getString(org.fossify.commons.R.string.birthday) -> CommonDataKinds.Event.TYPE_BIRTHDAY
        else -> CommonDataKinds.Event.TYPE_OTHER
    }

    private fun getAddressTypeId(value: String) = when (value) {
        getString(org.fossify.commons.R.string.home) -> StructuredPostal.TYPE_HOME
        getString(org.fossify.commons.R.string.work) -> StructuredPostal.TYPE_WORK
        getString(org.fossify.commons.R.string.other) -> StructuredPostal.TYPE_OTHER
        else -> StructuredPostal.TYPE_CUSTOM
    }

    private fun getIMTypeId(value: String) = when (value) {
        getString(R.string.aim) -> Im.PROTOCOL_AIM
        getString(R.string.windows_live) -> Im.PROTOCOL_MSN
        getString(R.string.yahoo) -> Im.PROTOCOL_YAHOO
        getString(R.string.skype) -> Im.PROTOCOL_SKYPE
        getString(R.string.qq) -> Im.PROTOCOL_QQ
        getString(R.string.hangouts) -> Im.PROTOCOL_GOOGLE_TALK
        getString(R.string.icq) -> Im.PROTOCOL_ICQ
        getString(R.string.jabber) -> Im.PROTOCOL_JABBER
        else -> Im.PROTOCOL_CUSTOM
    }

    private var nameAutocompleteBinding = 0L
    private var nameAutocompleteLoading = false
    private var nameAutocompleteEpoch = 0L
    private var nameAutocompleteField: MyAutoCompleteTextView? = null
    private var nameAutocompleteText: String? = null

    private fun cancelNameAutocomplete() {
        nameAutocompleteEpoch++
        nameAutocompleteField = null
        nameAutocompleteText = null
    }

    private val nameAutocompleteWatchers = mutableMapOf<MyAutoCompleteTextView, android.text.TextWatcher>()

    private fun setupAutoComplete(nameTextViews: List<MyAutoCompleteTextView>) {
        cancelNameAutocomplete()
        val load = ++nameAutocompleteBinding
        nameAutocompleteLoading=true
        val lists=(application as App).contactLists
        val policy=ListPolicy.capture(this)
        lists.prepare(policy)
        lists.read(policy) { snapshot ->
            if(isFinishing || isDestroyed || nameAutocompleteBinding!=load) return@read
            if(snapshot==null || !lists.current(snapshot)) {
                nameAutocompleteLoading=false
                return@read
            }
            if(!lists.runAction {
                val suggestions=NameSuggestionIndex(snapshot.rows) { ListOrdering.name(it,policy.surnameFirst) }
                runOnUiThread {
                    if(isFinishing || isDestroyed || nameAutocompleteBinding!=load) return@runOnUiThread
                    nameAutocompleteLoading=false
                    if(!lists.current(snapshot)) return@runOnUiThread
                    for(view in nameTextViews) {
                        val adapter=AutoCompleteTextViewAdapter(this,snapshot.rows,suggestions) { query ->
                            if(lists.current(snapshot) && nameAutocompleteField===view && nameAutocompleteText==query &&
                                view.isAttachedToWindow && view.hasFocus() && view.hasWindowFocus() && !isFinishing &&
                                !isDestroyed && !saveGate.active && !deleteGate.active && view.text.toString()==query)
                                nameAutocompleteEpoch else null
                        }
                        view.setAdapter(adapter)
                        nameAutocompleteWatchers.remove(view)?.let(view::removeTextChangedListener)
                        nameAutocompleteWatchers[view]=view.doAfterTextChanged {
                            if(view.isPerformingCompletion || !view.hasFocus() || !view.hasWindowFocus()) return@doAfterTextChanged
                            if(!lists.current(snapshot)) {
                                view.dismissDropDown()
                                if(!nameAutocompleteLoading) setupAutoComplete(nameTextViews)
                                return@doAfterTextChanged
                            }
                            nameAutocompleteEpoch++
                            nameAutocompleteField=view
                            nameAutocompleteText=it?.toString()
                        }
                        view.setOnItemClickListener { _,_,position,_ ->
                            if(!lists.current(snapshot)) {
                                cancelNameAutocomplete()
                                view.dismissDropDown()
                                return@setOnItemClickListener
                            }
                            val selectedContact=adapter.resultList.getOrNull(position) ?: return@setOnItemClickListener
                            cancelNameAutocomplete()
                            if(binding.contactFirstName.isVisible()) binding.contactFirstName.setText(selectedContact.firstName,false)
                            if(binding.contactMiddleName.isVisible()) binding.contactMiddleName.setText(selectedContact.middleName,false)
                            if(binding.contactSurname.isVisible()) binding.contactSurname.setText(selectedContact.surname,false)
                            cancelNameAutocomplete()
                        }
                    }
                }
            }) nameAutocompleteLoading=false
        }
    }

}

/** Exported system entry; never consumes this app’s internal contact IDs. */
class ExternalEditContactActivity : EditContactActivity() {
    override val externalContactEntry = true
}
