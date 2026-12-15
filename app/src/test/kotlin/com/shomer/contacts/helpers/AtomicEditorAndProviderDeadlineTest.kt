package com.shomer.contacts.helpers

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.ContactsContract
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], manifest = Config.NONE)
class AtomicEditorAndProviderDeadlineTest {
    private val firstAccount = EditorAccount("Phone", "device.local")
    private val secondAccount = EditorAccount("Phone", "sync.account")
    private val revision = ContactRevision(12, 55, 9, firstAccount)

    @Test fun sameNameDoesNotMakeTwoAccountsTheSameAndRevisionIsScoped() {
        assertNotEquals(firstAccount, secondAccount)
        val (sql, args) = revision.selector()
        assertTrue(sql.contains("version = ?"))
        assertTrue(sql.contains("data_set IS NULL"))
        assertTrue(sql.contains("account_type = ?"))
        assertArrayEquals(arrayOf("12", "55", "9", "0", "Phone", "device.local"), args)
    }

    @Test fun aFailedProviderAssertionNeverReachesTheDelete() {
        val synthetic = object : ContentProvider() {
            var deletes = 0
            var checks = 0
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
                sortOrder: String?): MatrixCursor {
                checks++
                assertTrue(selection.orEmpty().contains("version"))
                assertTrue(selectionArgs.orEmpty().contains("55"))
                return MatrixCursor(arrayOf("_id")) // No record with this revision.
            }
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun getType(uri: Uri): String? = null
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int { deletes++; return 1 }
        }
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, synthetic)
        assertTrue(runCatching { AtomicContactWrites(RuntimeEnvironment.getApplication()).delete(revision) }.isFailure)
        assertEquals(1, synthetic.checks)
        assertEquals(0, synthetic.deletes)
    }

    @Test fun onlyChangedFieldFamiliesGetReplacementOperations() {
        val name = EditableDataRow("name", mapOf("given" to "Ada"))
        val phone = EditableDataRow("phone", mapOf("number" to "100"))
        val modified = EditableDataRow("phone", mapOf("number" to "200"))
        assertEquals(setOf("phone"), changedFieldFamilies(listOf(name, phone), listOf(name, modified)))
        assertTrue(changedFieldFamilies(listOf(name), listOf(name)).isEmpty())
    }

    @Test fun explicitCancellationDropsLateResultAndTimeoutWithoutBlockingNextSelection() {
        val deadline = ProviderLoadDeadline(10)
        var timedOut = 0
        val abandoned = deadline.begin { timedOut++ }
        deadline.cancel()
        assertFalse(deadline.finish(abandoned))
        val next = deadline.begin { timedOut++ }
        assertFalse(deadline.finish(abandoned))
        assertTrue(deadline.finish(next))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(11))
        assertEquals(0, timedOut)
    }

    @Test fun timeoutReleasesOnlyItsOwnProviderGenerationAndLateResultsAreRejected() {
        val deadline = ProviderLoadDeadline(10)
        var timedOut = 0
        val first = deadline.begin { timedOut++ }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(11))
        assertEquals(1, timedOut)
        assertFalse(deadline.finish(first))
        val second = deadline.begin { timedOut++ }
        assertFalse(deadline.finish(first))
        assertTrue(deadline.finish(second))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(11))
        assertEquals(1, timedOut)
    }

    @Test fun backupDiscoveryCancelsItsFutureAndOnlyItsOwnProviderSignal() {
        val dispatched = ArrayDeque<Runnable>()
        val executor = java.util.concurrent.Executor { dispatched.addLast(it) }
        val first = BackupDiscoveryRequest(executor)
        val second = BackupDiscoveryRequest(executor)
        val firstFuture = java.util.concurrent.FutureTask(Runnable {}, Unit)
        val secondFuture = java.util.concurrent.FutureTask(Runnable {}, Unit)
        first.task = firstFuture
        second.task = secondFuture

        first.cancel()
        first.cancel()
        assertTrue(firstFuture.isCancelled)
        assertFalse(first.signal.isCanceled)
        assertEquals(1, dispatched.size)
        dispatched.removeFirst().run()
        assertTrue(first.signal.isCanceled)
        assertFalse(second.signal.isCanceled)
        assertFalse(secondFuture.isCancelled)
    }
}
