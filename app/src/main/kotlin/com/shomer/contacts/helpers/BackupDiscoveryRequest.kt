package com.shomer.contacts.helpers

import android.os.CancellationSignal
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Owned by one main-thread discovery generation. Provider cancellation may do Binder work. */
internal class BackupDiscoveryRequest(private val cancelExecutor: Executor = canceller) {
    val signal = CancellationSignal()
    var task: Future<*>? = null

    fun cancel() {
        val pending = task ?: return
        task = null
        // A Future interrupt alone is not delivered as provider query cancellation.
        pending.cancel(true)
        cancelExecutor.execute { signal.cancel() }
    }

    private companion object {
        // At most two discovery queries run at once. Bound any queued best-effort cancellation.
        val canceller = ThreadPoolExecutor(2, 2, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(2),
            ThreadPoolExecutor.DiscardPolicy()).apply { allowCoreThreadTimeOut(true) }
    }
}
