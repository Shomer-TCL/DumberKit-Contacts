package com.shomer.contacts.helpers

import java.text.Normalizer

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
        // The keypad only has A–Z: É and E + an accent must jump to the same cell.
        else -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD).first().uppercaseChar()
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
