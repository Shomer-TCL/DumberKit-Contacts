package com.shomer.contacts

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import com.shomer.contacts.extensions.config
import com.shomer.contacts.receivers.BootCompletedReceiver
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class ContactManifestPrivacyTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun privateContactsRequireTheSystemPermissionAndExplicitOptIn() {
        val info = app.packageManager.resolveContentProvider("${app.packageName}.contactsprovider", 0)!!
        assertEquals(Manifest.permission.READ_CONTACTS, info.readPermission)
        assertFalse(app.config.sharePrivateContactsExternally)
        app.config.sharePrivateContactsExternally = true
        assertTrue(app.config.sharePrivateContactsExternally)
        app.config.sharePrivateContactsExternally = false
    }

    @Test fun fileProviderCanOnlyShareTheTwoDedicatedCacheFolders() {
        val authority = "${app.packageName}.provider"
        val provider = app.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)!!
        assertFalse(provider.exported)
        for (directory in arrayOf("contacts", "my_cache")) {
            val file = File(File(app.cacheDir, directory), "test.tmp")
            assertEquals("content", FileProvider.getUriForFile(app, authority, file).scheme)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(app, authority, File(app.filesDir, "not-for-sharing"))
        }
    }

    @Test fun privateStoreExcludedFromAndroidApplicationBackupAndContactsCannotDirectDial() {
        assertEquals(0, app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP)
        val own = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        assertFalse(own.requestedPermissions.orEmpty().contains(Manifest.permission.CALL_PHONE))
    }

    @Test fun bootReceiverIsNotAnExternalEntryPoint() {
        val receiver = app.packageManager.getReceiverInfo(ComponentName(app, BootCompletedReceiver::class.java), 0)
        assertFalse(receiver.exported)
    }
}
