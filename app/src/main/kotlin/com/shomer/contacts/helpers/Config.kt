package com.shomer.contacts.helpers

import android.content.Context
import org.fossify.commons.helpers.BaseConfig
import org.fossify.commons.helpers.SHOW_TABS

class Config(context: Context) : BaseConfig(context) {
    companion object {
        fun newInstance(context: Context) = Config(context)
    }

    /** Separate from the upstream preference, which older Shomer builds forced on. */
    var sharePrivateContactsExternally: Boolean
        get() = prefs.getBoolean("share_private_with_verified_phone_v3", false)
        set(enabled) = prefs.edit().putBoolean("share_private_with_verified_phone_v3", enabled).apply()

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

    var autoBackupContactSources: Set<String>
        get() = prefs.getStringSet("approved_backup_accounts_v2", setOf())!!
        set(autoBackupContactSources) = prefs.edit().remove("approved_backup_accounts_v2").putStringSet("approved_backup_accounts_v2", autoBackupContactSources)
            .apply()

}
