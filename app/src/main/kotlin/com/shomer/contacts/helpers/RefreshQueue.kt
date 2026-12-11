package com.shomer.contacts.helpers

/** Main-thread gate. Requests received during an in-flight list load are coalesced, not lost. */
internal class RefreshQueue {
    private var running = false
    private var waiting = 0

    fun begin(mask: Int): Boolean {
        if (running) {
            waiting = waiting or mask
            return false
        }
        running = true
        return true
    }

    fun complete(): Int {
        running = false
        return waiting.also { waiting = 0 }
    }
}
