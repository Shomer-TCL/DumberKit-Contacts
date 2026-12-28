package com.shomer.contacts.contentproviders

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Process
import android.content.pm.PackageManager
import com.shomer.contacts.BuildConfig
import com.google.gson.Gson
import org.fossify.commons.helpers.LocalContactsHelper
import org.fossify.commons.helpers.MyContactsContentProvider
import com.shomer.contacts.extensions.config
import com.shomer.contacts.helpers.ContactsChanges

class MyContactsContentProvider : ContentProvider() {
    override fun insert(uri: Uri, contentValues: ContentValues?) = null

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val app = context ?: return null
        if (uri.pathSegments != listOf("contacts")) return null
        val uid = Binder.getCallingUid()
        val phone = if (BuildConfig.DEBUG) "com.shomer.phone.debug" else "com.shomer.phone"
        val isCompanion = uid != Process.myUid() &&
            app.packageManager.checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH &&
            app.packageManager.getPackagesForUid(uid)?.singleOrNull() == phone
        if (uid != Process.myUid() && !isCompanion) return null
        val mayShare = PrivateContactVisibility.allowsRead(uid, Process.myUid(),
            app.config.sharePrivateContactsExternally, isCompanion)
        run {
            val matrixCursor = MatrixCursor(
                arrayOf(
                    MyContactsContentProvider.COL_RAW_ID,
                    MyContactsContentProvider.COL_CONTACT_ID,
                    MyContactsContentProvider.COL_NAME,
                    MyContactsContentProvider.COL_PHOTO_URI,
                    MyContactsContentProvider.COL_PHONE_NUMBERS,
                    MyContactsContentProvider.COL_BIRTHDAYS,
                    MyContactsContentProvider.COL_ANNIVERSARIES
                )
            )

            // Both intentional opt-out (empty) and actual rows can be invalidated without PII.
            runCatching { matrixCursor.setNotificationUri(app.contentResolver, ContactsChanges.companionUri) }
            // A verified companion can distinguish intentional opt-out (empty) from unavailable (null).
            if (!mayShare) return matrixCursor
            val favoritesOnly = selectionArgs?.getOrNull(0)?.equals("1") ?: false
            val withPhoneNumbersOnly = selectionArgs?.getOrNull(1)?.equals("1") ?: true

            val gson = Gson()
            LocalContactsHelper(app).getPrivateSimpleContactsSync(favoritesOnly, withPhoneNumbersOnly).forEach {
                val phoneNumbers = gson.toJson(it.phoneNumbers)
                val birthdays = gson.toJson(it.birthdays)
                val anniversaries = gson.toJson(it.anniversaries)

                matrixCursor.newRow()
                    .add(MyContactsContentProvider.COL_RAW_ID, it.rawId)
                    .add(MyContactsContentProvider.COL_CONTACT_ID, it.contactId)
                    .add(MyContactsContentProvider.COL_NAME, it.name)
                    .add(MyContactsContentProvider.COL_PHOTO_URI, it.photoUri)
                    .add(MyContactsContentProvider.COL_PHONE_NUMBERS, phoneNumbers)
                    .add(MyContactsContentProvider.COL_BIRTHDAYS, birthdays)
                    .add(MyContactsContentProvider.COL_ANNIVERSARIES, anniversaries)
            }

            return matrixCursor
        }
    }

    override fun onCreate() = true

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun getType(uri: Uri) = ""
}

/** The manifest checks the caller's Contacts permission; the preference gates only cross-app reads. */
internal object PrivateContactVisibility {
    fun allowsRead(callerUid: Int, appUid: Int, sharingEnabled: Boolean, verifiedPhone: Boolean): Boolean =
        callerUid == appUid || (sharingEnabled && verifiedPhone)
}
