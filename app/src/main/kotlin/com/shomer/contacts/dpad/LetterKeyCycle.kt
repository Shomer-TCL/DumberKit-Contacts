package com.shomer.contacts.dpad

/** Only consecutive presses on a digit, while its last target still owns focus, continue its cycle. */
internal class LetterKeyCycle {
    private var lastKey: Int? = null
    private var lastTarget: String? = null

    fun next(key: Int, available: List<String>, focused: String?): String? {
        if (available.isEmpty()) {
            reset()
            return null
        }
        val previous = if (key == lastKey && focused == lastTarget) available.indexOf(focused) else -1
        return available[(previous + 1) % available.size].also {
            lastKey = key
            lastTarget = it
        }
    }

    fun reset() {
        lastKey = null
        lastTarget = null
    }
}
