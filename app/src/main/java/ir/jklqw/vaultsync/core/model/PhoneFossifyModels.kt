package ir.jklqw.vaultsync.core.model

enum class CallFilterType(val label: String) {
    ALL("All"),
    MISSED("Missed"),
    INCOMING("In"),
    OUTGOING("Out")
}

data class GroupedCallEntry(
    val representative: CallVaultEntry,
    val count: Int,
    val allCalls: List<CallVaultEntry>
)

/**
 * Pure Kotlin FossifyOrg/Phone-inspired helpers (JUnit testable):
 * - Smart consecutive call collapsing (same contact/number + direction -> "Ali (3)")
 * - Call filtering (All / Missed / Incoming / Outgoing + search query)
 * - Alphabetical contact grouping
 * - Human-friendly call duration formatting
 */
object PhoneFossifyLogic {

    fun normalizePhoneKey(number: String): String {
        val digits = number.filter { it.isDigit() }
        return if (digits.length >= 10) digits.takeLast(10) else digits.ifEmpty { number.trim() }
    }

    fun filterCalls(
        calls: List<CallVaultEntry>,
        filter: CallFilterType,
        query: String
    ): List<CallVaultEntry> {
        val q = query.trim()
        return calls.filter { c ->
            val typeOk = when (filter) {
                CallFilterType.ALL -> true
                CallFilterType.MISSED -> c.callType == "MISSED" || c.callType == "REJECTED"
                CallFilterType.INCOMING -> c.callType == "INCOMING"
                CallFilterType.OUTGOING -> c.callType == "OUTGOING"
            }
            val queryOk = q.isEmpty() ||
                c.number.contains(q, ignoreCase = true) ||
                c.displayName.contains(q, ignoreCase = true)
            typeOk && queryOk
        }
    }

    /**
     * Collapses consecutive call records with the same normalized phone number and call type
     * into a single grouped entry with a count badge (Fossify Phone recents style).
     */
    fun groupConsecutiveCalls(calls: List<CallVaultEntry>): List<GroupedCallEntry> {
        if (calls.isEmpty()) return emptyList()
        val result = ArrayList<GroupedCallEntry>()
        var currentList = mutableListOf(calls.first())

        for (i in 1 until calls.size) {
            val prev = currentList.first()
            val cur = calls[i]
            val sameNumber = normalizePhoneKey(prev.number) == normalizePhoneKey(cur.number)
            val sameType = prev.callType == cur.callType
            if (sameNumber && sameType) {
                currentList.add(cur)
            } else {
                result.add(GroupedCallEntry(currentList.first(), currentList.size, currentList.toList()))
                currentList = mutableListOf(cur)
            }
        }
        result.add(GroupedCallEntry(currentList.first(), currentList.size, currentList.toList()))
        return result
    }

    fun groupContactsAlphabetically(
        contacts: List<ContactVaultEntry>
    ): Map<String, List<ContactVaultEntry>> {
        val sorted = contacts.sortedBy { it.displayName.lowercase() }
        val map = LinkedHashMap<String, MutableList<ContactVaultEntry>>()
        for (c in sorted) {
            val firstChar = c.displayName.trim().firstOrNull()
            val header = when {
                firstChar == null -> "#"
                firstChar.isLetter() -> firstChar.uppercase()
                else -> "#"
            }
            map.getOrPut(header) { mutableListOf() }.add(c)
        }
        return map
    }

    fun formatCallDuration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        if (s == 0L) return ""
        val h = s / 3600L
        val m = (s % 3600L) / 60L
        val rem = s % 60L
        return when {
            h > 0L -> "${h}h ${m}m"
            m > 0L -> "${m}m ${rem}s"
            else -> "${rem}s"
        }
    }

    fun formatDialNumberDisplay(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length <= 4 || trimmed.any { !it.isDigit() && it != '+' }) return trimmed
        val digits = trimmed.removePrefix("+")
        val prefix = if (trimmed.startsWith("+")) "+" else ""
        return when {
            digits.length <= 4 -> prefix + digits
            digits.length <= 7 -> "$prefix${digits.substring(0, 3)}-${digits.substring(3)}"
            digits.length == 10 -> "$prefix${digits.substring(0, 3)}-${digits.substring(3, 6)}-${digits.substring(6)}"
            digits.length == 11 -> "$prefix${digits.substring(0, 4)} ${digits.substring(4, 7)} ${digits.substring(7)}"
            else -> prefix + digits.chunked(3).joinToString(" ")
        }
    }

    fun resolveSpeedDial(digit: String, speedDials: Map<String, String>): String? =
        speedDials[digit]?.trim()?.takeIf { it.isNotEmpty() }
}
