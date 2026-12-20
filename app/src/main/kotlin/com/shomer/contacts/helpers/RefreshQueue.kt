package com.shomer.contacts.helpers

/** One provider read per screen. Deadline expiry makes the reply stale, not physically canceled. */
internal class RefreshQueue {
    class Request internal constructor(val mask: Int, internal val replayOnTimeout: Boolean)
    data class Completion(val publish: Boolean, val refreshMask: Int, val nextTimeoutReplay: Boolean)

    private var current: Request? = null
    private var waiting = 0
    private var timedOut = false
    private var closed = false

    fun begin(mask: Int, replayOnTimeout: Boolean = true): Request? {
        if (closed) return null
        waiting = waiting or mask
        if (current != null) return null
        return Request(waiting, replayOnTimeout).also {
            current = it
            waiting = 0
            timedOut = false
        }
    }

    fun deadlineExpired(request: Request): Boolean {
        if (current !== request || timedOut) return false
        timedOut = true
        return true
    }

    /** Only the matching provider callback can release the read slot. */
    fun complete(request: Request): Completion? {
        if (current !== request) return null
        current = null
        if (waiting == 0) return Completion(!timedOut, 0, true)
        waiting = waiting or request.mask
        if (timedOut && !request.replayOnTimeout) {
            // Preserve new work for the next explicit refresh without provider spin during a prolonged failure.
            return Completion(false, 0, false)
        }
        val next = waiting
        waiting = 0
        return Completion(false, next, !timedOut)
    }

    fun close() {
        closed = true
        current = null
        waiting = 0
    }
}
