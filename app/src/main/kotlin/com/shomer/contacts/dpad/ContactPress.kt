package com.shomer.contacts.dpad

import android.view.KeyEvent

internal fun isFreshContactPress(action: Int, repeatCount: Int, cancelled: Boolean) =
    action == KeyEvent.ACTION_DOWN && repeatCount == 0 && !cancelled

/** Tracks the search editor's complete OK press without forwarding its release to a result row. */
internal class ContactPress {
    data class Identity(val key: Int, val downTime: Long, val device: Int)
    enum class End { IGNORE, CONSUMED, CONFIRM }
    private var active: Identity? = null
    private var armed = false

    fun begin(identity: Identity) { active = identity; armed = true }
    fun consumes(identity: Identity) = active == identity
    fun disarm() { armed = false }
    fun cancel() { active = null; armed = false }

    fun release(identity: Identity, cancelled: Boolean, stillInEditor: Boolean): End {
        if (!consumes(identity)) return End.IGNORE
        val confirm = armed && !cancelled && stillInEditor
        cancel()
        return if (confirm) End.CONFIRM else End.CONSUMED
    }
}

/** Protects auxiliary screens against a held/released OK operating on a different focused view. */
internal class FocusedContactPress<T : Any> {
    enum class Result { PASS, CONSUME, CLICK, HOLD }

    private var active: ContactPress.Identity? = null
    private var target: T? = null
    private var held = false

    fun cancel() {
        active = null
        target = null
        held = false
    }

    /** Keep ownership through UP, but never activate after the focus leaves this target. */
    fun disarm() { target = null }

    fun handle(key: ContactPress.Identity, action: Int, repeat: Int, cancelled: Boolean, current: T?): Result {
        if (isFreshContactPress(action, repeat, cancelled)) {
            active = if (current != null) key else null
            target = current
            held = false
            return if (current != null) Result.CONSUME else Result.PASS
        }
        if (active != key) return if (current != null) Result.CONSUME else Result.PASS

        // Once a repeat sees another focused view, do not act when focus comes back either.
        if (current !== target || cancelled) target = null
        val sameTarget = target != null && current === target
        if (action == KeyEvent.ACTION_UP) {
            val click = sameTarget && !held
            active = null
            target = null
            return if (click) Result.CLICK else Result.CONSUME
        }
        if (action == KeyEvent.ACTION_DOWN && repeat > 0 && sameTarget && !held) {
            held = true
            return Result.HOLD
        }
        return Result.CONSUME
    }
}

/** Single physical press; repeat, focus loss and orphaned releases never activate. */
internal class ReleaseKeyPress {
    private val press = ContactPress()
    fun handle(event: KeyEvent, enabled: Boolean = true): Boolean {
        val identity = ContactPress.Identity(event.keyCode, event.downTime, event.deviceId)
        if (event.action == KeyEvent.ACTION_UP) {
            return press.release(identity, event.isCanceled, enabled) == ContactPress.End.CONFIRM
        }
        if (isFreshContactPress(event.action, event.repeatCount, event.isCanceled)) {
            if (enabled) press.begin(identity) else press.cancel()
        }
        return false
    }
    fun cancel() = press.cancel()
}
