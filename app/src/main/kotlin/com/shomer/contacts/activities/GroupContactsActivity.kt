package com.shomer.contacts.activities

import com.shomer.contacts.helpers.MessageKeyTarget
import com.shomer.contacts.helpers.getVisibleContacts
import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.Group
import com.shomer.contacts.R
import com.shomer.contacts.adapters.ContactsAdapter
import com.shomer.contacts.databinding.ActivityGroupContactsBinding
import com.shomer.contacts.dialogs.SelectContactsDialog
import com.shomer.contacts.extensions.callContact
import com.shomer.contacts.extensions.handleGenericContactClick
import com.shomer.contacts.extensions.sendSmsToContact
import com.shomer.contacts.extensions.viewContact
import com.shomer.contacts.dpad.isMenuKey
import com.shomer.contacts.dpad.ReleaseKeyPress
import com.shomer.contacts.dpad.isFreshContactPress
import com.shomer.contacts.dpad.stepRow
import com.shomer.contacts.helpers.GROUP
import com.shomer.contacts.helpers.ContactsListState
import com.shomer.contacts.helpers.ContactChangeBatch
import com.shomer.contacts.helpers.GroupRosterProof
import com.shomer.contacts.helpers.groupProof
import com.shomer.contacts.helpers.updateGroupMemberRingtone
import com.shomer.contacts.helpers.LOCATION_GROUP_CONTACTS
import com.shomer.contacts.helpers.makeRoundAddButton
import com.shomer.contacts.helpers.dpadCompactTopBar
import com.shomer.contacts.helpers.dpadPopupMenu
import com.shomer.contacts.helpers.focusItem
import com.shomer.contacts.helpers.focusedAdapterPosition
import com.shomer.contacts.interfaces.RefreshContactsListener
import com.shomer.contacts.interfaces.RemoveFromGroupListener

class GroupContactsActivity : SimpleActivity(), RemoveFromGroupListener, RefreshContactsListener, MessageKeyTarget {
    private var allContacts = ArrayList<Contact>()
    private var groupContacts = ArrayList<Contact>()
    private var wasInit = false
    private val refreshState = ContactsListState()
    private var pendingRingtoneProof: GroupRosterProof? = null
    private var ringtoneWriteInProgress = false
    private val memberLoad = com.shomer.contacts.helpers.ProviderLoadDeadline()
    private var confirmingMembers = false
    private val binding by viewBinding(ActivityGroupContactsBinding::inflate)
    lateinit var group: Group

    private companion object {
        const val INTENT_SELECT_RINGTONE = 600
        const val STATE_RINGTONE_GROUP = "ringtone_group"
        const val STATE_RINGTONE_PROOF = "ringtone_proof"
        const val STATE_RINGTONE_INTERRUPTED = "ringtone_interrupted"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        updateTextColors(binding.groupContactsCoordinator)

        setupEdgeToEdge(
            padBottomImeAndSystem = listOf(binding.groupContactsList)
        )
        setupMaterialScrollListener(binding.groupContactsList, binding.groupContactsAppbar)

        val supplied = intent.extras?.getSerializable(GROUP) as? Group
        if (supplied?.id == null) {
            finish()
            return
        }
        group = supplied
        savedInstanceState?.let { state ->
            val groupId = state.getLong(STATE_RINGTONE_GROUP)
            val digest = state.getString(STATE_RINGTONE_PROOF)
            if (groupId == supplied.id && digest != null) {
                pendingRingtoneProof = GroupRosterProof.restore(groupId, digest)
            }
            if (state.getBoolean(STATE_RINGTONE_INTERRUPTED)) {
                toast(R.string.contacts_group_ringtone_interrupted)
            }
        }
        binding.groupContactsToolbar.title = group.title

        // keypad phones: no floating button and no toolbar icons, everything is in the Menu key's popup
        binding.groupContactsFab.beGone()
        binding.groupContactsToolbar.menu.clear()
        binding.groupContactsPlaceholder2.makeRoundAddButton(getString(R.string.add_contacts))

        binding.groupContactsPlaceholder2.setOnClickListener {
            fabClicked()
        }

        val properPrimaryColor = getProperPrimaryColor()
        binding.groupContactsFastscroller.updateColors(properPrimaryColor)
    }

    override fun onResume() {
        super.onResume()
        if (!::group.isInitialized || isFinishing) return
        refreshContacts()
        setupTopAppBar(binding.groupContactsAppbar, NavigationIcon.None)
        dpadCompactTopBar(binding.groupContactsAppbar, null)
    }

    private var groupNavigation = 0L
    private val menuKeyPress = ReleaseKeyPress()
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            groupNavigation++
            menuKeyPress.cancel()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) groupNavigation++
        // open the popup on key up, otherwise the popup receives the MENU key up and stops reacting to keys
        if (isMenuKey(event.keyCode)) {
            if (menuKeyPress.handle(event)) {
                showMoreMenu()
            }
            return true
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            val contact = getFocusedContact()
            when (event.keyCode) {
                KeyEvent.KEYCODE_CALL -> if (contact != null) {
                    if (isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) callContact(contact)
                    return true
                }

                KeyEvent.KEYCODE_POUND -> if (contact != null) {
                    if (isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) {
                        messageContact(contact)
                    }
                    return true
                }

                // exactly one row per press
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (contact != null &&
                    binding.groupContactsList.stepRow(if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1)
                ) {
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun messageContact(contact: Contact) = sendSmsToContact(contact) {
        (binding.groupContactsList.adapter as? ContactsAdapter)?.contactItems?.any { it === contact } == true
    }

    /** The Messages key: a message to the contact the green key would call. */
    override fun onMessageKey(): Boolean {
        messageContact(getFocusedContact() ?: return false)
        return true
    }

    private fun getFocusedContact(): Contact? {
        val position = binding.groupContactsList.focusedAdapterPosition()
        return (binding.groupContactsList.adapter as? ContactsAdapter)?.contactItems?.getOrNull(position)
    }

    private fun showMoreMenu() {
        dpadPopupMenu(binding.groupContactsToolbar).apply {
            menu.add(0, R.id.dpad_group_add_contacts, 0, R.string.add_contacts)
            menu.add(0, R.id.send_sms_to_group, 1, R.string.send_sms_to_group)
            menu.add(0, R.id.send_email_to_group, 2, R.string.send_email_to_group)
            menu.add(0, R.id.assign_ringtone_to_group, 3, R.string.ringtone)
            setOnMenuItemClickListener { onMenuItemClicked(it.itemId) }
            setGravity(Gravity.END)
            show()
        }
    }

    private fun onMenuItemClicked(id: Int): Boolean {
        when (id) {
            R.id.dpad_group_add_contacts -> if (wasInit) fabClicked()
            R.id.send_sms_to_group -> sendSMSToGroup()
            R.id.send_email_to_group -> sendEmailToGroup()
            R.id.assign_ringtone_to_group -> assignRingtoneToGroup()
            else -> return false
        }
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingRingtoneProof?.let {
            outState.putLong(STATE_RINGTONE_GROUP, it.groupId)
            outState.putString(STATE_RINGTONE_PROOF, it.digest)
        }
        // Never replay a write whose outcome was not observed.
        outState.putBoolean(STATE_RINGTONE_INTERRUPTED, ringtoneWriteInProgress)
        super.onSaveInstanceState(outState)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (requestCode != INTENT_SELECT_RINGTONE) return
        val proof = pendingRingtoneProof
        pendingRingtoneProof = null
        if (resultCode != Activity.RESULT_OK) return
        if (proof == null || !::group.isInitialized || proof.groupId != group.id) {
            toast(R.string.contacts_group_ringtone_retry)
            return
        }
        val chosen = runCatching {
            val extras = checkNotNull(resultData?.extras)
            check(extras.containsKey(RingtoneManager.EXTRA_RINGTONE_PICKED_URI))
            val value = extras.get(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            check(value == null || value is Uri)
            value as? Uri
        }
        if (chosen.isFailure) {
            toast(R.string.contacts_group_ringtone_retry)
            return
        }
        ringtoneWriteInProgress = true
        withFreshMembers(proof, onUnavailable = { ringtoneWriteInProgress = false }) { members ->
            setRingtoneOnSelected(proof.groupId, ContactChangeBatch(members), chosen.getOrNull())
        }
    }

    private fun fabClicked() {
        SelectContactsDialog(this, allContacts, true, false, groupContacts) { addedContacts, removedContacts ->
            ensureBackgroundThread {
                addContactsToGroup(addedContacts, group.id!!)
                removeContactsFromGroup(removedContacts, group.id!!)
                refreshContacts()
            }
        }
    }

    private fun refreshContacts() {
        runOnUiThread {
            if (!::group.isInitialized || isFinishing || isDestroyed) return@runOnUiThread
            val request = refreshState.beginGroups()
            val positionOwner = getFocusedContact()
            val navigation = groupNavigation
            val initial = !wasInit
            val groupId = group.id
            getVisibleContacts { contacts ->
                val all = ArrayList(contacts)
                val members = all.filterTo(ArrayList()) { entry -> entry.groups.any { it.id == groupId } }
                runOnUiThread publish@{
                    if (!refreshState.isCurrentGroups(request) || isFinishing || isDestroyed) return@publish
                    wasInit = true
                    allContacts = all
                    groupContacts = members
                    binding.groupContactsPlaceholder2.beVisibleIf(members.isEmpty())
                    binding.groupContactsPlaceholder.beVisibleIf(members.isEmpty())
                    binding.groupContactsFastscroller.beVisibleIf(members.isNotEmpty())
                    updateContacts(ArrayList(members))
                    if (initial || positionOwner != null) focusContent(positionOwner, navigation)
                }
            }
        }
    }

    /** Re-read the actual provider membership and displayed details, never a saved Contact object. */
    private fun withFreshMembers(
        expected: GroupRosterProof?,
        onUnavailable: () -> Unit = {},
        action: (ArrayList<Contact>) -> Unit
    ) {
        if (!::group.isInitialized || confirmingMembers || isFinishing || isDestroyed) {
            onUnavailable()
            return
        }
        if (expected == null || expected.groupId != group.id) {
            toast(org.fossify.commons.R.string.no_contacts_found)
            onUnavailable()
            return
        }
        val id = expected.groupId
        confirmingMembers = true
        val request = memberLoad.begin {
            confirmingMembers = false
            onUnavailable()
            if (!isFinishing && !isDestroyed) toast(R.string.contacts_load_timed_out)
        }
        ensureBackgroundThread {
            getVisibleContacts { contacts ->
                val fresh = contacts.filterTo(ArrayList()) { person -> person.groups.any { it.id == id } }
                val actual = groupProof(id, fresh)
                runOnUiThread {
                    if (!memberLoad.finish(request)) return@runOnUiThread
                    confirmingMembers = false
                    if (isFinishing || isDestroyed || group.id != id) {
                        onUnavailable()
                        return@runOnUiThread
                    }
                    if (expected != actual) {
                        onUnavailable()
                        toast(R.string.contacts_group_members_changed)
                        refreshContacts()
                    } else action(fresh)
                }
            }
        }
    }

    override fun onDestroy() {
        memberLoad.cancel()
        super.onDestroy()
    }

    private fun displayedProof() =
        if (::group.isInitialized) group.id?.let { groupProof(it, groupContacts) } else null

    private fun sendSMSToGroup() = withFreshMembers(displayedProof()) { sendSMSToContacts(it) }

    private fun sendEmailToGroup() = withFreshMembers(displayedProof()) { sendEmailToContacts(it) }

    private fun assignRingtoneToGroup() {
        if (pendingRingtoneProof != null || ringtoneWriteInProgress) return
        val proof = displayedProof()
        withFreshMembers(proof) {
            if (proof == null) return@withFreshMembers
            pendingRingtoneProof = proof
            try {
                startActivityForResult(getRingtonePickerIntent(), INTENT_SELECT_RINGTONE)
            } catch (e: Exception) {
                pendingRingtoneProof = null
                showErrorToast(e)
            }
        }
    }

    private fun updateContacts(contacts: ArrayList<Contact>) {
        val currAdapter = binding.groupContactsList.adapter
        if (currAdapter == null) {
            ContactsAdapter(
                this,
                contactItems = contacts,
                recyclerView = binding.groupContactsList,
                location = LOCATION_GROUP_CONTACTS,
                removeListener = this,
                refreshListener = this,
                itemClick = {
                    contactClicked(it as Contact)
                },
                profileIconClick = {
                    viewContact(it as Contact)
                }
            ).apply {
                binding.groupContactsList.adapter = this
            }

            if (areSystemAnimationsEnabled) {
                binding.groupContactsList.scheduleLayoutAnimation()
            }
        } else {
            (currAdapter as ContactsAdapter).updateItems(contacts)
        }
    }

    /** The first contact, or the "Add contacts" link of an empty group, unless something in the list has the focus. */
    private fun focusContent(anchor: Contact? = null, navigation: Long = groupNavigation) {
        binding.groupContactsList.post {
            if (navigation != groupNavigation || !hasWindowFocus() || isDestroyed || isFinishing) return@post
            if (anchor != null) {
                val adapter = binding.groupContactsList.adapter as? ContactsAdapter
                val index = adapter?.contactItems?.indexOfFirst {
                    it.id == anchor.id && it.isPrivate() == anchor.isPrivate()
                } ?: -1
                if (index >= 0) binding.groupContactsList.focusItem(index)
                else if (groupContacts.isEmpty()) binding.groupContactsPlaceholder2.requestFocus()
                else binding.groupContactsAppbar.requestFocusFromTouch()
            } else if (binding.groupContactsList.focusedAdapterPosition() < 0) {
                if (groupContacts.isEmpty()) binding.groupContactsPlaceholder2.requestFocus()
                else binding.groupContactsList.focusItem(0)
            }
        }
    }

    override fun refreshContacts(refreshTabsMask: Int) {
        refreshContacts()
    }

    override fun contactClicked(contact: Contact) {
        handleGenericContactClick(contact)
    }

    override fun removeFromGroup(contacts: ArrayList<Contact>) {
        ensureBackgroundThread {
            removeContactsFromGroup(contacts, group.id!!)
            refreshContacts()
        }
    }

    private fun getDefaultRingtoneUri() = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_RINGTONE)

    private fun getRingtonePickerIntent(): Intent {
        val defaultRingtoneUri = getDefaultRingtoneUri()

        return Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, defaultRingtoneUri)
            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, defaultRingtoneUri)
        }
    }

    private fun setRingtoneOnSelected(groupId: Long, batch: ContactChangeBatch<Contact>, uri: Uri?) {
        if (!batch.begin()) {
            ringtoneWriteInProgress = false
            return
        }
        val path = ContactChangeBatch.ringtoneValue(uri?.toString())
        ensureBackgroundThread {
            val result = batch.apply { updateGroupMemberRingtone(groupId, it, path) }
            runOnUiThread {
                ringtoneWriteInProgress = false
                if (result.failed > 0 && !isFinishing && !isDestroyed) toast(
                    if (result.saved == 0) R.string.contact_ringtone_failed else R.string.contacts_batch_partial
                )
            }
        }
    }
}
