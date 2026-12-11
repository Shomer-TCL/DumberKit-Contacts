package com.shomer.contacts.helpers

internal object ContactJumpLetters {
    const val OTHER = "#"
    private fun normalized(c: Char) = when (c) {
        'ך' -> 'כ'
        'ם' -> 'מ'
        'ן' -> 'נ'
        'ף' -> 'פ'
        'ץ' -> 'צ'
        'װ', 'ױ' -> 'ו'
        'ײ' -> 'י'
        else -> c.uppercaseChar()
    }

    fun group(initial: String): String {
        val c = initial.firstOrNull()?.let(::normalized) ?: return OTHER
        return if (c in 'A'..'Z' || c in 'א'..'ת') c.toString() else OTHER
    }

    fun grid(available: Set<String>): List<String> =
        ('A'..'Z').map { it.toString() } +
            ('א'..'ת').map { it.toString() }.filter { it in available } +
            listOfNotNull(OTHER.takeIf { it in available })
}
