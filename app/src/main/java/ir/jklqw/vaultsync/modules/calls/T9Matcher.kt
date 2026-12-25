package ir.jklqw.vaultsync.modules.calls

import ir.jklqw.vaultsync.core.model.ContactVaultEntry

/**
 * Smart T9 Keypad Matcher (inspired by Fossify Phone / Koler):
 * Typing digits on the dialer keypad simultaneously matches phone digits AND T9 letter mappings
 * (supports both English Latin and Persian keypad mappings).
 */
object T9Matcher {

    private fun charToT9Digit(ch: Char): Char? = when (ch.lowercaseChar()) {
        in '0'..'9' -> ch
        'a', 'b', 'c', 'آ', 'ا', 'ب', 'پ', 'ت', 'ث' -> '2'
        'd', 'e', 'f', 'ج', 'چ', 'ح', 'خ' -> '3'
        'g', 'h', 'i', 'د', 'ذ', 'ر', 'ز', 'ژ' -> '4'
        'j', 'k', 'l', 'س', 'ش', 'ص', 'ض' -> '5'
        'm', 'n', 'o', 'ط', 'ظ', 'ع', 'غ' -> '6'
        'p', 'q', 'r', 's', 'ف', 'ق', 'ک', 'گ' -> '7'
        't', 'u', 'v', 'ل', 'م', 'ن' -> '8'
        'w', 'x', 'y', 'z', 'و', 'ه', 'ی', 'ي' -> '9'
        else -> null
    }

    fun toT9Digits(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            charToT9Digit(ch)?.let { sb.append(it) }
        }
        return sb.toString()
    }

    fun filterContacts(contacts: List<ContactVaultEntry>, dialInput: String): List<ContactVaultEntry> {
        val digits = dialInput.filter { it.isDigit() }
        if (digits.isEmpty()) return emptyList()
        return contacts.filter { c ->
            c.phones.any { p -> p.filter { it.isDigit() }.contains(digits) } ||
                toT9Digits(c.displayName).contains(digits)
        }.take(6)
    }
}
