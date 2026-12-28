package com.shomer.contacts.helpers

import android.content.Context
import org.fossify.commons.helpers.BaseConfig
import org.fossify.commons.helpers.SHOW_TABS

class Config(context: Context) : BaseConfig(context) {
    private val application=context.applicationContext
    companion object {
        fun newInstance(context: Context) = Config(context)
    }

    /** Separate from the upstream preference, which older Shomer builds forced on. */
    var sharePrivateContactsExternally: Boolean
        get() = prefs.getBoolean("share_private_with_verified_phone_v3", false)
        set(enabled) {
            if(enabled==sharePrivateContactsExternally) return
            prefs.edit().putBoolean("share_private_with_verified_phone_v3", enabled).apply()
            ContactsChanges.notifyCompanion(application)
        }

    /** Keys only by default: touches are ignored in the whole app unless this is on (Settings). */
    var dpadTouchEnabled: Boolean
        get() = prefs.getBoolean(DPAD_TOUCH_ENABLED, false)
        set(dpadTouchEnabled) = prefs.edit().putBoolean(DPAD_TOUCH_ENABLED, dpadTouchEnabled).apply()

    var showTabs: Int
        get() = prefs.getInt(SHOW_TABS, ALL_TABS_MASK)
        set(showTabs) = prefs.edit().putInt(SHOW_TABS, showTabs).apply()

    var automaticBackupProblem: Boolean
        get() = prefs.getBoolean("automatic_backup_problem", false)
        set(value) = prefs.edit().putBoolean("automatic_backup_problem", value).apply()

    /**
     * What the owner left out of automatic backups ([ExportAccounts.key]); everything else is saved, accounts and
     * imports added later too. The older list of ticked accounts missed those, so it is dropped, not read.
     */
    var autoBackupLeftOut: Set<String>
        get() = prefs.getStringSet("backup_left_out_accounts_v3", setOf())!!.toSet()
        set(leftOut) = prefs.edit().remove("approved_backup_accounts_v2")
            .putStringSet("backup_left_out_accounts_v3", leftOut.toSet()).apply()

}
