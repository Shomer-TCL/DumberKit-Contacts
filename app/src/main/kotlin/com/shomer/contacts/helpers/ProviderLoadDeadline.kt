package com.shomer.contacts.helpers

import android.os.Handler
import android.os.Looper

/** One main-thread request. A hung or late provider can't keep the refresh gate forever. */
internal class ProviderLoadDeadline(private val millis: Long = 10_000L) {
    private val handler = Handler(Looper.getMainLooper())
    private var sequence = 0L
    private var pending: Runnable? = null

    fun begin(onTimeout: () -> Unit): Long {
        cancel()
        val id = sequence
        val runnable = Runnable {
            if (finish(id)) onTimeout()
        }
        pending = runnable
        handler.postDelayed(runnable, millis)
        return id
    }

    fun finish(id: Long): Boolean {
        if (id != sequence || pending == null) return false
        cancel()
        return true
    }

    fun cancel() {
        pending?.let(handler::removeCallbacks)
        pending = null
        sequence++
    }
}
