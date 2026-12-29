package com.shomer.contacts.helpers

/** An explicit Back/letter jump outranks passive list restoration only for its own
 * input generation, visible list/adapter, and a short bounded interval. */
internal class ExplicitRowJumpState<A : Any>(
    private val adapter: A,
    private val navigation: Long,
    private val first: Boolean,
    private val itemId: Long?,
    private val startedAt: Long,
) {
    private var attempts = 0
    private var windowAcquired = false
    private var windowLost = false

    fun canContinue(adapterNow: A?, navigationNow: Long, sameVisibleList: Boolean, now: Long) =
        !windowLost && adapter === adapterNow && navigation == navigationNow && sameVisibleList &&
            now >= startedAt && now - startedAt < 3_000L

    /** Modal letter selection may precede regained focus. Never resume after a
     * window that actually owned this jump has lost focus. */
    fun acceptWindow(focused: Boolean): Boolean {
        if (windowLost) return false
        if (focused) windowAcquired = true else if(windowAcquired) windowLost=true
        return !windowLost
    }

    fun target(count: Int, idAt: (Int) -> Long): Int {
        if (count <= 0) return -1
        if (first) return 0
        val id = itemId ?: return -1
        return (0 until count).firstOrNull { idAt(it) == id } ?: -1
    }

    fun claimAttempt(): Boolean {
        if (attempts >= 3) return false
        attempts++
        return true
    }
}

/** Focus ownership is independent of provider generation. A modal can return
 * focus once before acquisition; after acquisition, leaving the exact list
 * is a real interruption. Compare view identity, not equality or row text. */
internal class ExplicitJumpFocusOwner<F:Any>(
    initialFocus:F?, beganWithWindow:Boolean, initiallyInside:Boolean
) {
    private var anchor=initialFocus
    private var modalReturnAllowed=!beganWithWindow
    private var listOwned=beganWithWindow && initiallyInside
    private var lost=false

    fun observe(focused:F?, insideList:Boolean):Boolean {
        if(lost) return false
        if(focused==null) return true // transient layout/window transition
        if(insideList) {
            listOwned=true
            modalReturnAllowed=false
            return true
        }
        if(!listOwned && focused===anchor) return true
        if(!listOwned && modalReturnAllowed) {
            anchor=focused
            modalReturnAllowed=false
            return true
        }
        lost=true
        return false
    }
}

/** A stale diff completion must not clear a newer diff's pending ownership.
 * Every non-diff mutation invalidates the previous attempt and pending bit. */
internal class PreparedRowsGeneration {
    private var generation=0L
    var pending=false
        private set
    fun begin():Long { pending=true; return ++generation }
    fun isCurrent(request:Long)=request==generation
    fun finish(request:Long) { if(isCurrent(request)) pending=false }
    fun invalidate() { generation++; pending=false }
}
