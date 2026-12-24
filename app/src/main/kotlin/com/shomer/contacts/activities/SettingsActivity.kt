package com.shomer.contacts.activities

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.View
import android.widget.Toast
import com.shomer.contacts.helpers.getAllContactsWithLocal
import org.fossify.commons.dialogs.FilePickerDialog
import com.shomer.contacts.dialogs.DpadRadioGroupDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import org.fossify.commons.models.RadioItem
import com.shomer.contacts.R
import com.shomer.contacts.dpad.pageStep
import com.shomer.contacts.helpers.applyDpadFocusHighlight
import com.shomer.contacts.helpers.applyTouchInputSetting
import com.shomer.contacts.helpers.dpadCompactTopBar
import com.shomer.contacts.databinding.ActivitySettingsBinding
import com.shomer.contacts.dialogs.ExportContactsDialog
import com.shomer.contacts.dialogs.ManageAutoBackupsDialog
import com.shomer.contacts.dialogs.ManageVisibleFieldsDialog
import com.shomer.contacts.dialogs.ManageVisibleTabsDialog
import com.shomer.contacts.extensions.*
import com.shomer.contacts.helpers.tabsList
import com.shomer.contacts.helpers.PendingExportSources
import com.shomer.contacts.helpers.VcfExporter
import com.shomer.contacts.helpers.VCardImportJobs
import com.shomer.contacts.dialogs.showVCardImportStatus
import com.shomer.contacts.dialogs.ImportContactsDialog
import com.shomer.contacts.helpers.ContactSetSelection
import com.shomer.contacts.helpers.ContactSetTooLargeException
import com.shomer.contacts.helpers.VerifiedContactSet
import com.shomer.contacts.helpers.ProviderLoadDeadline
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference
import com.shomer.contacts.helpers.BackupDiscoveryRequest
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import android.net.Uri
import android.provider.DocumentsContract
import com.shomer.contacts.helpers.ContactBackupParts
import com.shomer.contacts.helpers.ExportAccounts
import com.shomer.contacts.helpers.BackupPart
import java.util.Locale
import java.io.File
import kotlin.system.exitProcess

class SettingsActivity : SimpleActivity() {
    companion object {
        const val SHOW_VCARD_IMPORT = "show_vcard_import"
        private const val PICK_IMPORT_SOURCE_INTENT = 1
        private const val PICK_EXPORT_FILE_INTENT = 2
        private const val PICK_IMPORT_SET_FOLDER = 3
        private val manifestDiscovery = ThreadPoolExecutor(0, 2, 30, TimeUnit.SECONDS, SynchronousQueue())
        private const val PENDING_EXPORT_SOURCES = "approved_export_sources_v2"
        private const val PENDING_EXPORT_NAME = "approved_export_name_v2"
    }

    private val binding by viewBinding(ActivitySettingsBinding::inflate)

    private val pendingExportSources = PendingExportSources()
    private var pendingExportName: String? = null
    private val manifestDeadline = ProviderLoadDeadline()
    private var manifestRequest: BackupDiscoveryRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingExportSources.restore(savedInstanceState?.getStringArrayList(PENDING_EXPORT_SOURCES))
        pendingExportName = savedInstanceState?.getString(PENDING_EXPORT_NAME)
        setContentView(binding.root)
        // the bottom inset shrinks the scroll view instead of padding it: Android's NestedScrollView ignores its padding when
        // it scrolls to the focused row, the last row ended up under the navigation bar
        setupEdgeToEdge(moveBottomSystem = listOf(binding.settingsNestedScrollview))
        setupMaterialScrollListener(binding.settingsNestedScrollview, binding.settingsAppbar)
        val imports = VCardImportJobs.get(this)
        binding.contactsImport.setSingleLine(false)
        imports.updates.observe(this) { status ->
            val label = getString(R.string.contacts_import_choose_type)
            binding.contactsImport.text = if (status == null) label else "$label\n${status.describe(this)}"
        }
        if (savedInstanceState == null && intent.getBooleanExtra(SHOW_VCARD_IMPORT, false) && imports.current() != null) {
            showVCardImportStatus(this, importAnother = ::tryImportContacts)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // one row at a time, or a fixed scroll step where the next row is far
        if (binding.settingsNestedScrollview.pageStep(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        ensureAutomaticBackupScheduled()
        setupTopAppBar(binding.settingsAppbar, NavigationIcon.None)
        dpadCompactTopBar(binding.settingsAppbar, binding.settingsNestedScrollview)

        setupCustomizeColors()
        setupManageShownContactFields()
        setupManageShownTabs()
        setupFontSize()
        setupUseEnglish()
        setupLanguage()
        setupShowContactThumbnails()
        setupShowPhoneNumbers()
        setupEnableNumberFormatting()
        setupShowContactsWithNumbers()
        setupStartNameWithSurname()
        setupMergeDuplicateContacts()
        setupShowCallConfirmation()
        setupTouchInput()
        setupShowDialpadButton()
        setupShowPrivateContacts()
        setupOnContactClick()
        setupDefaultTab()
        setupEnableAutomaticBackups()
        setupManageAutomaticBackups()
        setupExportContacts()
        setupImportContacts()
        updateTextColors(binding.settingsHolder)

        arrayOf(
            binding.settingsColorCustomizationSectionLabel,
            binding.settingsGeneralSettingsLabel,
            binding.settingsMainScreenLabel,
            binding.settingsListViewLabel,
            binding.settingsBackupsLabel,
            binding.settingsMigratingLabel
        ).forEach {
            it.setTextColor(getProperPrimaryColor())
        }

        setupDpadNavigation()
    }

    /** Give keypad users a visible focus highlight and a first row to start on. */
    private fun setupDpadNavigation() {
        // the floating dialpad button doesn't exist in this app anymore
        binding.settingsShowDialpadButtonHolder.beGone()

        val items = ArrayList<View>()
        fun collect(view: View) {
            if (view.isClickable && view.id != View.NO_ID && resources.getResourceEntryName(view.id).endsWith("_holder")) {
                items.add(view)
                return
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    collect(view.getChildAt(i))
                }
            }
        }
        collect(binding.settingsHolder)
        items.forEach {
            it.isFocusable = true
            it.applyDpadFocusHighlight()
        }

        binding.settingsHolder.post {
            val focused = currentFocus
            if (focused == null || focused == binding.settingsNestedScrollview) {
                items.firstOrNull { it.isShown }?.requestFocusFromTouch()
            }
        }
    }

    private fun setupCustomizeColors() {
        binding.settingsColorCustomizationHolder.setOnClickListener {
            openColorCustomization()
        }
    }

    private fun setupManageShownContactFields() {
        binding.settingsManageContactFieldsHolder.setOnClickListener {
            ManageVisibleFieldsDialog(this) {}
        }
    }

    private fun setupManageShownTabs() {
        binding.settingsManageShownTabsHolder.setOnClickListener {
            ManageVisibleTabsDialog(this) { binding.settingsDefaultTab.text = getDefaultTabText() }
        }
    }

    private fun setupDefaultTab() {
        binding.settingsDefaultTab.text = getDefaultTabText()
        binding.settingsDefaultTabHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(TAB_CONTACTS, getString(org.fossify.commons.R.string.contacts_tab)),
                RadioItem(TAB_FAVORITES, getString(org.fossify.commons.R.string.favorites_tab)),
                RadioItem(TAB_GROUPS, getString(org.fossify.commons.R.string.groups_tab)),
                RadioItem(TAB_LAST_USED, getString(org.fossify.commons.R.string.last_used_tab))
            ).filterTo(ArrayList()) { it.id == TAB_LAST_USED || config.showTabs and it.id != 0 }

            DpadRadioGroupDialog(this@SettingsActivity, items, effectiveDefaultTab()) {
                config.defaultTab = it as Int
                binding.settingsDefaultTab.text = getDefaultTabText()
            }
        }
    }

    private fun effectiveDefaultTab(): Int {
        val saved = config.defaultTab
        if (saved == TAB_LAST_USED) return saved
        val visible = tabsList.filter { config.showTabs and it != 0 }
        return saved.takeIf { it in visible } ?: visible.firstOrNull() ?: TAB_LAST_USED
    }

    private fun getDefaultTabText() = getString(
        when (effectiveDefaultTab()) {
            TAB_CONTACTS -> org.fossify.commons.R.string.contacts_tab
            TAB_FAVORITES -> org.fossify.commons.R.string.favorites_tab
            TAB_GROUPS -> org.fossify.commons.R.string.groups_tab
            else -> org.fossify.commons.R.string.last_used_tab
        }
    )

    private fun setupFontSize() {
        binding.settingsFontSize.text = getFontSizeText()
        binding.settingsFontSizeHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(FONT_SIZE_SMALL, getString(org.fossify.commons.R.string.small)),
                RadioItem(FONT_SIZE_MEDIUM, getString(org.fossify.commons.R.string.medium)),
                RadioItem(FONT_SIZE_LARGE, getString(org.fossify.commons.R.string.large)),
                RadioItem(FONT_SIZE_EXTRA_LARGE, getString(org.fossify.commons.R.string.extra_large))
            )

            DpadRadioGroupDialog(this@SettingsActivity, items, config.fontSize) {
                config.fontSize = it as Int
                binding.settingsFontSize.text = getFontSizeText()
            }
        }
    }

    private fun setupUseEnglish() {
        binding.settingsUseEnglishHolder.beVisibleIf((config.wasUseEnglishToggled || Locale.getDefault().language != "en") && !isTiramisuPlus())
        binding.settingsUseEnglish.isChecked = config.useEnglish
        binding.settingsUseEnglishHolder.setOnClickListener {
            binding.settingsUseEnglish.toggle()
            config.useEnglish = binding.settingsUseEnglish.isChecked
            exitProcess(0)
        }
    }

    private fun setupLanguage() {
        binding.settingsLanguage.text = Locale.getDefault().displayLanguage
        binding.settingsLanguageHolder.beVisibleIf(isTiramisuPlus())
        binding.settingsLanguageHolder.setOnClickListener {
            launchChangeAppLanguageIntent()
        }
    }

    private fun setupShowContactThumbnails() {
        binding.settingsShowContactThumbnails.isChecked = config.showContactThumbnails
        binding.settingsShowContactThumbnailsHolder.setOnClickListener {
            binding.settingsShowContactThumbnails.toggle()
            config.showContactThumbnails = binding.settingsShowContactThumbnails.isChecked
        }
    }

    private fun setupEnableNumberFormatting(){
        binding.settingsFormatPhoneNumbers.isChecked = config.formatPhoneNumbers
        binding.settingsFormatPhoneNumbersHolder.setOnClickListener{
            binding.settingsFormatPhoneNumbers.toggle()
            config.formatPhoneNumbers = binding.settingsFormatPhoneNumbers.isChecked
        }
    }

    private fun setupShowPhoneNumbers() {
        binding.settingsShowPhoneNumbers.isChecked = config.showPhoneNumbers
        binding.settingsShowPhoneNumbersHolder.setOnClickListener {
            binding.settingsShowPhoneNumbers.toggle()
            config.showPhoneNumbers = binding.settingsShowPhoneNumbers.isChecked
        }
    }

    private fun setupShowContactsWithNumbers() {
        binding.settingsShowOnlyContactsWithNumbers.isChecked = config.showOnlyContactsWithNumbers
        binding.settingsShowOnlyContactsWithNumbersHolder.setOnClickListener {
            binding.settingsShowOnlyContactsWithNumbers.toggle()
            config.showOnlyContactsWithNumbers = binding.settingsShowOnlyContactsWithNumbers.isChecked
        }
    }

    private fun setupStartNameWithSurname() {
        binding.settingsStartNameWithSurname.isChecked = config.startNameWithSurname
        binding.settingsStartNameWithSurnameHolder.setOnClickListener {
            binding.settingsStartNameWithSurname.toggle()
            config.startNameWithSurname = binding.settingsStartNameWithSurname.isChecked
        }
    }

    private fun setupShowDialpadButton() {
        binding.settingsShowDialpadButton.isChecked = config.showDialpadButton
        binding.settingsShowDialpadButtonHolder.setOnClickListener {
            binding.settingsShowDialpadButton.toggle()
            config.showDialpadButton = binding.settingsShowDialpadButton.isChecked
        }
    }

    /** Like Commons' startCustomizationActivity, which refuses to open in apps with a package name not its own. */
    private fun openColorCustomization() {
        Intent(applicationContext, org.fossify.commons.activities.CustomizationActivity::class.java).apply {
            putExtra(APP_ICON_IDS, getAppIconIDs())
            putExtra(APP_LAUNCHER_NAME, getAppLauncherName())
            startActivity(this)
        }
    }

    private fun setupShowPrivateContacts() {
        binding.settingsShowPrivateContacts.setText(R.string.contacts_share_private_with_permitted_apps)
        binding.settingsShowPrivateContacts.isChecked = config.sharePrivateContactsExternally
        binding.settingsShowPrivateContactsHolder.setOnClickListener {
            binding.settingsShowPrivateContacts.toggle()
            config.sharePrivateContactsExternally = binding.settingsShowPrivateContacts.isChecked
        }
    }

    private fun setupOnContactClick() {
        binding.settingsOnContactClick.text = getOnContactClickText()
        binding.settingsOnContactClickHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(ON_CLICK_CALL_CONTACT, getString(org.fossify.commons.R.string.call_contact)),
                RadioItem(ON_CLICK_VIEW_CONTACT, getString(org.fossify.commons.R.string.view_contact)),
                RadioItem(ON_CLICK_EDIT_CONTACT, getString(org.fossify.commons.R.string.edit_contact))
            )

            DpadRadioGroupDialog(this@SettingsActivity, items, config.onContactClick) {
                config.onContactClick = it as Int
                binding.settingsOnContactClick.text = getOnContactClickText()
            }
        }
    }

    private fun getOnContactClickText() = getString(
        when (config.onContactClick) {
            ON_CLICK_CALL_CONTACT -> org.fossify.commons.R.string.call_contact
            ON_CLICK_VIEW_CONTACT -> org.fossify.commons.R.string.view_contact
            else -> org.fossify.commons.R.string.edit_contact
        }
    )

    private fun setupTouchInput() {
        binding.settingsTouchInput.isChecked = config.dpadTouchEnabled
        binding.settingsTouchInputHolder.setOnClickListener {
            binding.settingsTouchInput.toggle()
            config.dpadTouchEnabled = binding.settingsTouchInput.isChecked
            applyTouchInputSetting()
        }
    }

    private fun setupShowCallConfirmation() {
        binding.settingsShowCallConfirmation.isChecked = config.showCallConfirmation
        binding.settingsShowCallConfirmationHolder.setOnClickListener {
            binding.settingsShowCallConfirmation.toggle()
            config.showCallConfirmation = binding.settingsShowCallConfirmation.isChecked
        }
    }

    private fun setupMergeDuplicateContacts() {
        binding.settingsMergeDuplicateContacts.isChecked = config.mergeDuplicateContacts
        binding.settingsMergeDuplicateContactsHolder.setOnClickListener {
            binding.settingsMergeDuplicateContacts.toggle()
            config.mergeDuplicateContacts = binding.settingsMergeDuplicateContacts.isChecked
        }
    }

    private fun setupEnableAutomaticBackups() {
        binding.settingsBackupsLabel.beVisibleIf(isRPlus())
        binding.settingsEnableAutomaticBackupsHolder.beVisibleIf(isRPlus())
        binding.settingsEnableAutomaticBackups.isChecked = config.autoBackup
        binding.settingsEnableAutomaticBackupsHolder.setOnClickListener {
            val wasBackupDisabled = !config.autoBackup
            if (wasBackupDisabled) {
                ManageAutoBackupsDialog(
                    activity = this,
                    onSuccess = {
                        enableOrDisableAutomaticBackups(true)
                        // The first backup is made now, not only at six the next morning.
                        ensureAutomaticBackupScheduled()
                    }
                )
            } else {
                enableOrDisableAutomaticBackups(false)
                cancelScheduledAutomaticBackup()
            }
        }
    }

    private fun setupManageAutomaticBackups() {
        val last = config.lastAutoBackupTime
        val label = when {
            config.automaticBackupProblem -> getString(R.string.contacts_backup_retry_settings)
            last > 0 -> getString(R.string.contacts_backup_last_saved, DateUtils.formatDateTime(this, last,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL))
            else -> getString(org.fossify.commons.R.string.manage_automatic_backups)
        }
        binding.settingsManageAutomaticBackups.text = label
        binding.settingsManageAutomaticBackupsHolder.beVisibleIf(isRPlus() && config.autoBackup)
        binding.settingsManageAutomaticBackupsHolder.setOnClickListener {
            ManageAutoBackupsDialog(
                activity = this,
                onSuccess = {
                    config.automaticBackupProblem = false
                    setupManageAutomaticBackups()
                    ensureAutomaticBackupScheduled()
                }
            )
        }
    }

    private fun enableOrDisableAutomaticBackups(enable: Boolean) {
        config.autoBackup = enable
        binding.settingsEnableAutomaticBackups.isChecked = enable
        binding.settingsManageAutomaticBackupsHolder.beVisibleIf(enable)
    }

    private fun setupExportContacts() {
        binding.contactsExportHolder.setOnClickListener {
            tryExportContacts()
        }
    }

    private fun setupImportContacts() {
        binding.contactsImportHolder.setOnClickListener {
            if (VCardImportJobs.get(this).current() == null) {
                tryImportContacts()
            } else {
                showVCardImportStatus(this, importAnother = ::tryImportContacts)
            }
        }
    }

    private fun tryImportContacts() {
        val choices = arrayListOf(
            RadioItem(0, getString(R.string.contacts_import_single_vcard)),
            RadioItem(1, getString(R.string.contacts_import_backup_set)),
        )
        DpadRadioGroupDialog(this, choices, titleId = R.string.contacts_import_choose_type) { choice ->
            if (choice == 0) pickSingleVCard() else pickBackupFolder()
        }
    }

    private fun pickBackupFolder() {
        cancelManifestDiscovery()
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                PICK_IMPORT_SET_FOLDER)
        } catch (_: ActivityNotFoundException) {
            toast(org.fossify.commons.R.string.system_service_disabled, Toast.LENGTH_LONG)
        } catch (_: SecurityException) {
            toast(R.string.contacts_set_folder_error, Toast.LENGTH_LONG)
        }
    }

    private fun findBackupSets(tree: Uri) {
        cancelManifestDiscovery()
        val owner = WeakReference(this)
        val app = applicationContext
        val discovery = BackupDiscoveryRequest()
        val handler = Handler(Looper.getMainLooper())
        val request = manifestDeadline.begin {
            cancelManifestRequest()
            toast(R.string.contacts_set_folder_error, Toast.LENGTH_LONG)
        }
        try {
            discovery.task = manifestDiscovery.submit {
                val result = runCatching { VerifiedContactSet.manifestNames(app, tree, discovery.signal) }
                handler.post { owner.get()?.finishBackupDiscovery(request, tree, result) }
            }
            manifestRequest = discovery
        } catch (_: RejectedExecutionException) {
            finishBackupDiscovery(request, tree, Result.failure(IllegalStateException("Backup folder is busy")))
        }
    }

    private fun finishBackupDiscovery(request: Long, tree: Uri, result: Result<List<String>>) {
        if (!manifestDeadline.finish(request)) return
        manifestRequest = null
        if (isFinishing || isDestroyed) return
        val names = result.getOrNull()
        when {
            names == null || names.size > 64 -> toast(R.string.contacts_set_folder_error, Toast.LENGTH_LONG)
            names.isEmpty() -> toast(R.string.contacts_set_no_manifest, Toast.LENGTH_LONG)
            names.size == 1 -> ImportContactsDialog(this, ContactSetSelection(tree, names.single())) {}
            else -> {
                val choices = names.mapIndexed { index, label -> RadioItem(index, label) }
                DpadRadioGroupDialog(this, ArrayList(choices), titleId = R.string.contacts_set_choose_manifest) { selected ->
                    val name = (selected as? Int)?.let(names::getOrNull) ?: return@DpadRadioGroupDialog
                    ImportContactsDialog(this, ContactSetSelection(tree, name)) {}
                }
            }
        }
    }

    private fun cancelManifestDiscovery() {
        manifestDeadline.cancel()
        cancelManifestRequest()
    }

    private fun cancelManifestRequest() {
        val pending = manifestRequest
        manifestRequest = null
        pending?.cancel()
    }

    override fun onStop() {
        cancelManifestDiscovery()
        super.onStop()
    }

    private fun pickSingleVCard() {
        if (isQPlus()) {
            Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/x-vcard"

                try {
                    startActivityForResult(this, PICK_IMPORT_SOURCE_INTENT)
                } catch (e: ActivityNotFoundException) {
                    toast(org.fossify.commons.R.string.system_service_disabled, Toast.LENGTH_LONG)
                } catch (e: Exception) {
                    showErrorToast(e)
                }
            }
        } else {
            handlePermission(PERMISSION_READ_STORAGE) {
                if (it) {
                    importContacts()
                }
            }
        }
    }

    private fun importContacts() {
        FilePickerDialog(this) {
            showImportContactsDialog(it) {}
        }
    }

    private fun tryExportContacts() {
        if (!hasPermission(PERMISSION_READ_CONTACTS)) {
            handlePermission(PERMISSION_READ_CONTACTS) { granted ->
                if (granted && !isFinishing && !isDestroyed) tryExportContacts()
                else toast(R.string.contacts_export_requires_read)
            }
            return
        }
        if (isQPlus()) {
            ExportContactsDialog(this, config.lastExportPath, true) { file, approved ->
                pendingExportSources.remember(approved)
                pendingExportName = file.name
                try {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_EXPORT_FILE_INTENT)
                } catch (_: Exception) {
                    pendingExportSources.take()
                    pendingExportName = null
                    toast(org.fossify.commons.R.string.no_app_found)
                }
            }
        } else {
            handlePermission(PERMISSION_WRITE_STORAGE) { granted ->
                if (granted) ExportContactsDialog(this, config.lastExportPath, false) { file, approved ->
                    exportContactsTo(approved, file.name, folder = file.parentFile)
                }
            }
        }
    }

    private fun exportContactsTo(approved: Set<String>, filename: String, folder: File? = null, tree: Uri? = null) {
        if (approved.isEmpty()) return
        val app = applicationContext
        app.getAllContactsWithLocal { contacts ->
            ensureBackgroundThread {
                var parts = emptyList<BackupPart>()
                val outcome = runCatching {
                    val selected = ExportAccounts.filter(app, contacts, approved)
                    if (selected.isEmpty()) return@runCatching 0
                    val parent = tree?.let { DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it)) }
                    val existing = if (parent != null) ContactBackupParts.existingNames(app, parent)
                        else requireNotNull(folder).list()?.toSet().orEmpty()
                    parts = ContactBackupParts.stage(app, filename, selected) { it in existing }
                    val allowed = { app.hasPermission(PERMISSION_READ_CONTACTS) }
                    if (parent != null) ContactBackupParts.writeTree(app, parent, parts, allowed)
                    else ContactBackupParts.writeLocal(requireNotNull(folder), parts, allowed)
                }
                parts.forEach { it.file.delete() }
                runOnUiThread {
                    outcome.onSuccess { count ->
                        if (count == 0) toast(org.fossify.commons.R.string.no_entries_for_exporting)
                        else toast(getString(R.string.contacts_backup_parts_saved, count))
                    }.onFailure { error ->
                        toast(if (error is ContactSetTooLargeException) R.string.contacts_set_export_too_large
                            else org.fossify.commons.R.string.exporting_failed, Toast.LENGTH_LONG)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingExportSources.snapshot()?.let { outState.putStringArrayList(PENDING_EXPORT_SOURCES, it) }
        outState.putString(PENDING_EXPORT_NAME, pendingExportName)
        super.onSaveInstanceState(outState)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (requestCode == PICK_IMPORT_SOURCE_INTENT && resultCode == Activity.RESULT_OK) {
            val uri = resultData?.data
            if (uri == null) toast(R.string.contacts_import_no_selected_file, Toast.LENGTH_LONG)
            else tryImportContactsFromFile(uri) {}
        } else if (requestCode == PICK_IMPORT_SET_FOLDER && resultCode == Activity.RESULT_OK) {
            val uri = resultData?.data
            if (uri == null) toast(R.string.contacts_set_folder_error, Toast.LENGTH_LONG)
            else findBackupSets(uri)
        } else if (requestCode == PICK_EXPORT_FILE_INTENT) {
            val sources = pendingExportSources.take()
            val name = pendingExportName.also { pendingExportName = null }
            val uri = resultData?.data
            if (resultCode != Activity.RESULT_OK || uri == null) return
            if (sources.isNullOrEmpty() || name == null || uri.scheme != "content" || !DocumentsContract.isTreeUri(uri)) {
                toast(R.string.contacts_export_choose_sources_again)
                return
            }
            exportContactsTo(sources, name, tree = uri)
        }
    }
}
