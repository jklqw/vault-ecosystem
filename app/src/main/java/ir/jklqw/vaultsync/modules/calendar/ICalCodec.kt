package ir.jklqw.vaultsync.modules.calendar

import ir.jklqw.vaultsync.core.model.CalendarVaultEntry

/**
 * Pure Kotlin RFC 5545 iCalendar (.ics) encoder & parser (compatible with Fossify Calendar, Etar & DAVx5).
 */
object ICalCodec {

    fun exportToIcs(events: List<CalendarVaultEntry>): String {
        val sb = StringBuilder()
        sb.append("BEGIN:VCALENDAR\r\n")
        sb.append("VERSION:2.0\r\n")
        sb.append("PRODID:-//jklqw//VaultSync Android//EN\r\n")
        for (ev in events) {
            val ymd = ev.dayKey.replace("-", "")
            sb.append("BEGIN:VEVENT\r\n")
            sb.append("UID:").append(ev.id).append("@vaultsync.local\r\n")
            sb.append("SUMMARY:").append(escapeIcs(ev.title)).append("\r\n")
            if (ev.description.isNotBlank()) {
                sb.append("DESCRIPTION:").append(escapeIcs(ev.description)).append("\r\n")
            }
            if (ev.allDay || ev.startTime.isBlank()) {
                sb.append("DTSTART;VALUE=DATE:").append(ymd).append("\r\n")
            } else {
                val st = ev.startTime.replace(":", "").padEnd(6, '0')
                val en = ev.endTime.ifBlank { ev.startTime }.replace(":", "").padEnd(6, '0')
                sb.append("DTSTART:").append(ymd).append("T").append(st).append("\r\n")
                sb.append("DTEND:").append(ymd).append("T").append(en).append("\r\n")
            }
            sb.append("END:VEVENT\r\n")
        }
        sb.append("END:VCALENDAR\r\n")
        return sb.toString()
    }

    fun parseIcs(icsText: String): List<CalendarVaultEntry> {
        val out = ArrayList<CalendarVaultEntry>()
        val unfolded = icsText.replace("\r\n ", "").replace("\n ", "")
        var inEvent = false
        var uid = ""
        var summary = ""
        var desc = ""
        var dayKey = ""
        var allDay = true
        var startTime = ""
        var endTime = ""

        for (rawLine in unfolded.lines()) {
            val line = rawLine.trim()
            when {
                line.equals("BEGIN:VEVENT", ignoreCase = true) -> {
                    inEvent = true; uid = ""; summary = ""; desc = ""; dayKey = ""; allDay = true; startTime = ""; endTime = ""
                }
                line.equals("END:VEVENT", ignoreCase = true) -> {
                    if (inEvent && summary.isNotBlank() && dayKey.length == 10) {
                        out.add(
                            CalendarVaultEntry(
                                id = uid.ifBlank { "ics_${summary.hashCode()}_$dayKey" },
                                title = summary,
                                description = desc,
                                dayKey = dayKey,
                                allDay = allDay,
                                startTime = startTime,
                                endTime = endTime,
                                updatedAt = java.time.Instant.now().toString()
                            )
                        )
                    }
                    inEvent = false
                }
                inEvent && line.startsWith("UID:") -> uid = line.substringAfter("UID:").substringBefore("@").trim()
                inEvent && line.startsWith("SUMMARY:") -> summary = unescapeIcs(line.substringAfter("SUMMARY:").trim())
                inEvent && line.startsWith("DESCRIPTION:") -> desc = unescapeIcs(line.substringAfter("DESCRIPTION:").trim())
                inEvent && line.startsWith("DTSTART") -> {
                    val v = line.substringAfter(":").trim()
                    if (v.length >= 8) {
                        dayKey = "${v.substring(0, 4)}-${v.substring(4, 6)}-${v.substring(6, 8)}"
                        if (v.contains("T") && v.length >= 13) {
                            allDay = false
                            startTime = "${v.substring(9, 11)}:${v.substring(11, 13)}"
                        }
                    }
                }
                inEvent && line.startsWith("DTEND") -> {
                    val v = line.substringAfter(":").trim()
                    if (v.contains("T") && v.length >= 13) {
                        endTime = "${v.substring(9, 11)}:${v.substring(11, 13)}"
                    }
                }
            }
        }
        return out
    }

    private fun escapeIcs(s: String): String =
        s.replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;").replace("\n", "\\n")

    private fun unescapeIcs(s: String): String =
        s.replace("\\n", "\n").replace("\\;", ";").replace("\\,", ",").replace("\\\\", "\\")
}
