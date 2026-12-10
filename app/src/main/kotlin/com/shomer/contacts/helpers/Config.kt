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
        get() = prefs.getBoolean("share_private_contacts_externally_v2", false)
        set(enabled) = prefs.edit().putBoolean("share_private_contacts_externally_v2", enabled).apply()

    /** Keys only by default: touches are ignored in the whole app unless this is on (Settings). */
    var dpadTouchEnabled: Boolean
        get() = prefs.getBoolean(DPAD_TOUCH_ENABLED, false)
        set(dpadTouchEnabled) = prefs.edit().putBoolean(DPAD_TOUCH_ENABLED, dpadTouchEnabled).apply()

    var showTabs: Int
        get() = prefs.getInt(SHOW_TABS, ALL_TABS_MASK)
        set(showTabs) = prefs.edit().putInt(SHOW_TABS, showTabs).apply()

    var autoBackupContactSources: Set<String>
        get() = prefs.getStringSet(AUTO_BACKUP_CONTACT_SOURCES, setOf())!!
        set(autoBackupContactSources) = prefs.edit().remove(AUTO_BACKUP_CONTACT_SOURCES).putStringSet(AUTO_BACKUP_CONTACT_SOURCES, autoBackupContactSources)
            .apply()

}
