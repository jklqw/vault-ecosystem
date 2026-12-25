package ir.jklqw.vaultsync.modules.contacts

import ir.jklqw.vaultsync.core.model.ContactVaultEntry

/**
 * Pure Kotlin RFC 6350 / vCard 3.0 encoder & parser (compatible with Fossify Contacts & DAVx5).
 * Enables zero-dependency contact import/export across open-source Android & desktop clients.
 */
object VCardCodec {

    fun exportToVCard(contacts: List<ContactVaultEntry>): String {
        val sb = StringBuilder()
        for (c in contacts) {
            sb.append("BEGIN:VCARD\r\n")
            sb.append("VERSION:3.0\r\n")
            sb.append("FN:").append(escapeVCard(c.displayName)).append("\r\n")
            sb.append("N:;").append(escapeVCard(c.displayName)).append(";;;\r\n")
            for (phone in c.phones) {
                sb.append("TEL;TYPE=CELL:").append(phone.trim()).append("\r\n")
            }
            for (email in c.emails) {
                sb.append("EMAIL;TYPE=INTERNET:").append(email.trim()).append("\r\n")
            }
            sb.append("UID:").append(c.id).append("\r\n")
            sb.append("END:VCARD\r\n")
        }
        return sb.toString()
    }

    fun parseVCard(vcfText: String): List<Triple<String, List<String>, List<String>>> {
        val result = ArrayList<Triple<String, List<String>, List<String>>>()
        val unfolded = vcfText.replace("\r\n ", "").replace("\n ", "")
        var inCard = false
        var name = ""
        val phones = ArrayList<String>()
        val emails = ArrayList<String>()

        for (rawLine in unfolded.lines()) {
            val line = rawLine.trim()
            when {
                line.equals("BEGIN:VCARD", ignoreCase = true) -> {
                    inCard = true
                    name = ""
                    phones.clear()
                    emails.clear()
                }
                line.equals("END:VCARD", ignoreCase = true) -> {
                    if (inCard && (name.isNotBlank() || phones.isNotEmpty())) {
                        result.add(Triple(name.ifBlank { phones.firstOrNull() ?: "Unknown" }, phones.toList(), emails.toList()))
                    }
                    inCard = false
                }
                inCard && line.uppercase().startsWith("FN") -> {
                    name = unescapeVCard(line.substringAfter(":", "").trim())
                }
                inCard && line.uppercase().startsWith("TEL") -> {
                    val num = line.substringAfter(":", "").trim()
                    if (num.isNotEmpty()) phones.add(num)
                }
                inCard && line.uppercase().startsWith("EMAIL") -> {
                    val em = line.substringAfter(":", "").trim()
                    if (em.isNotEmpty()) emails.add(em)
                }
            }
        }
        return result
    }

    private fun escapeVCard(s: String): String =
        s.replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;").replace("\n", "\\n")

    private fun unescapeVCard(s: String): String =
        s.replace("\\n", "\n").replace("\\;", ";").replace("\\,", ",").replace("\\\\", "\\")
}
