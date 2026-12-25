package ir.jklqw.vaultsync.core.launcher

import ir.jklqw.vaultsync.core.model.BookmarkItem
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.MemoirEntry
import ir.jklqw.vaultsync.core.model.SyncBoardDocument
import kotlin.math.abs

enum class LauncherSwipeDownAction(val label: String) {
    SEARCH("Spotlight Search"),
    NOTIFICATIONS("Notification Shade");

    companion object {
        fun fromStored(raw: String?): LauncherSwipeDownAction =
            runCatching { valueOf(raw ?: "SEARCH") }.getOrDefault(SEARCH)
    }
}

enum class LauncherDoubleTapAction(val label: String) {
    LOCK_VAULT("Lock Vault"),
    SEARCH("Spotlight Search"),
    NONE("Disabled");

    companion object {
        fun fromStored(raw: String?): LauncherDoubleTapAction =
            runCatching { valueOf(raw ?: "LOCK_VAULT") }.getOrDefault(LOCK_VAULT)
    }
}

sealed class SpotlightResult {
    abstract val key: String

    data class MathResult(
        val expression: String,
        val formattedResult: String
    ) : SpotlightResult() {
        override val key: String = "math:$expression"
    }

    data class UrlResult(
        val url: String
    ) : SpotlightResult() {
        override val key: String = "url:$url"
    }

    data class QuickCommandResult(
        val commandId: String,
        val title: String,
        val subtitle: String
    ) : SpotlightResult() {
        override val key: String = "cmd:$commandId"
    }

    data class AppResult(
        val app: LauncherAppEntry
    ) : SpotlightResult() {
        override val key: String = "app:${app.componentKey}"
    }

    data class ContactResult(
        val contact: ContactVaultEntry
    ) : SpotlightResult() {
        override val key: String = "cnt:${contact.id}"
    }

    data class FileResult(
        val document: SyncBoardDocument
    ) : SpotlightResult() {
        override val key: String = "file:${document.id}"
    }

    data class MemoirResult(
        val entry: MemoirEntry
    ) : SpotlightResult() {
        override val key: String = "mem:${entry.entryId}"
    }

    data class BookmarkResult(
        val bookmark: BookmarkItem
    ) : SpotlightResult() {
        override val key: String = "bmk:${bookmark.id}"
    }

    data class AiPromptResult(
        val prompt: String
    ) : SpotlightResult() {
        override val key: String = "ai:$prompt"
    }
}

/**
 * Pure Kotlin Zero-Knowledge Universal Search Engine (0 network, 0 telemetry, JUnit testable):
 * Searches across installed apps, instant calculator, URLs, quick system commands,
 * and (only when unlocked) encrypted contacts, Drive files, MEMOIR notes, and bookmarks.
 */
object UniversalSearchEngine {

    private data class CommandDef(
        val id: String,
        val title: String,
        val subtitle: String,
        val keywords: List<String>,
        val requiresUnlock: Boolean = false
    )

    private val commands = listOf(
        CommandDef("lock", "Lock Vault Now", "Wipe AES-256 keys from RAM immediately", listOf("lock", "قفل", "wipe"), requiresUnlock = true),
        CommandDef("firewall", "Toggle VPN Firewall", "Start or stop local DNS & IP restrictor", listOf("firewall", "vpn", "dns", "فایروال")),
        CommandDef("sync", "Sync Encrypted Drive", "Push & verify SHA-256 encrypted blobs", listOf("sync", "drive", "سینک"), requiresUnlock = true),
        CommandDef("drawer", "Open App Drawer", "Browse all installed applications", listOf("apps", "drawer", "اپ")),
        CommandDef("settings", "Vault & Launcher Settings", "Themes, roles, firewall & server policy", listOf("settings", "config", "تنظیمات"), requiresUnlock = true)
    )

    fun search(
        rawQuery: String,
        isVaultLocked: Boolean,
        apps: List<LauncherAppEntry>,
        hiddenPackages: Set<String>,
        contacts: List<ContactVaultEntry>,
        files: List<SyncBoardDocument>,
        memoirs: List<MemoirEntry>,
        bookmarks: List<BookmarkItem>
    ): List<SpotlightResult> {
        val q = rawQuery.trim()
        if (q.isEmpty()) {
            val out = ArrayList<SpotlightResult>()
            LauncherAppsLogic.frequentApps(apps, hiddenPackages = if (isVaultLocked) hiddenPackages else emptySet(), limit = 4)
                .forEach { out.add(SpotlightResult.AppResult(it)) }
            commands.filter { !isVaultLocked || !it.requiresUnlock }
                .take(3)
                .forEach { out.add(SpotlightResult.QuickCommandResult(it.id, it.title, it.subtitle)) }
            return out
        }

        val out = ArrayList<SpotlightResult>()

        // 1. Instant Calculator
        evaluateMathExpression(q)?.let { ans ->
            out.add(SpotlightResult.MathResult(expression = q, formattedResult = ans))
        }

        // 2. Direct URL detection
        detectUrl(q)?.let { url ->
            out.add(SpotlightResult.UrlResult(url))
        }

        // 3. Installed Apps (hide hiddenPackages completely when vault is locked)
        val effectiveHidden = if (isVaultLocked) hiddenPackages else emptySet()
        LauncherAppsLogic.filterApps(apps, q, hiddenPackages = effectiveHidden)
            .take(6)
            .forEach { out.add(SpotlightResult.AppResult(it)) }

        // 4. Quick System Commands
        commands.filter { cmd ->
            (!isVaultLocked || !cmd.requiresUnlock) &&
                (cmd.title.contains(q, ignoreCase = true) || cmd.keywords.any { it.contains(q, ignoreCase = true) || q.contains(it, ignoreCase = true) })
        }.forEach { cmd ->
            out.add(SpotlightResult.QuickCommandResult(cmd.id, cmd.title, cmd.subtitle))
        }

        // 5. Encrypted Vault Data (strictly gated behind unlock!)
        if (!isVaultLocked) {
            contacts.filter {
                it.displayName.contains(q, ignoreCase = true) || it.phones.any { p -> p.contains(q, ignoreCase = true) }
            }.take(4).forEach { out.add(SpotlightResult.ContactResult(it)) }

            files.filter {
                it.title.contains(q, ignoreCase = true) || it.folderPath.contains(q, ignoreCase = true)
            }.take(4).forEach { out.add(SpotlightResult.FileResult(it)) }

            memoirs.filter {
                it.titlePreview.contains(q, ignoreCase = true) || it.body.contains(q, ignoreCase = true)
            }.take(3).forEach { out.add(SpotlightResult.MemoirResult(it)) }

            bookmarks.filter {
                it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true) ||
                    it.tags.any { t -> t.contains(q, ignoreCase = true) }
            }.take(3).forEach { out.add(SpotlightResult.BookmarkResult(it)) }

            if (q.length >= 3 && out.none { it is SpotlightResult.MathResult }) {
                out.add(SpotlightResult.AiPromptResult(q))
            }
        }

        return out
    }

    fun detectUrl(raw: String): String? {
        val t = raw.trim()
        if (t.contains(" ")) return null
        if (t.startsWith("https://", ignoreCase = true) || t.startsWith("http://", ignoreCase = true)) {
            return if (t.length > 10) t else null
        }
        val domainRegex = Regex("^[a-zA-Z0-9-]+\\.[a-zA-Z]{2,}(/.*)?$")
        return if (domainRegex.matches(t)) "https://$t" else null
    }

    /**
     * Safe zero-dependency arithmetic evaluator supporting +, -, *, /, %, (), decimals.
     * Returns null unless the input contains at least one operator and parses completely.
     */
    fun evaluateMathExpression(raw: String): String? {
        val s = raw.replace("×", "*").replace("÷", "/").replace(" ", "")
        if (s.length < 3 || s.none { it in "+-*/%" } || s.none { it.isDigit() }) return null
        if (s.any { !it.isDigit() && it !in "+-*/%.()" }) return null

        return try {
            val parser = MathParser(s)
            val value = parser.parseExpression()
            if (!parser.isAtEnd() || value.isNaN() || value.isInfinite()) return null
            if (abs(value - value.toLong().toDouble()) < 1e-9) {
                value.toLong().toString()
            } else {
                "%.4f".format(value).trimEnd('0').trimEnd('.')
            }
        } catch (_: Exception) {
            null
        }
    }

    private class MathParser(private val src: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun parseExpression(): Double {
            var x = parseTerm()
            while (pos < src.length) {
                when (src[pos]) {
                    '+' -> { pos++; x += parseTerm() }
                    '-' -> { pos++; x -= parseTerm() }
                    else -> return x
                }
            }
            return x
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (pos < src.length) {
                when (src[pos]) {
                    '*' -> { pos++; x *= parseFactor() }
                    '/' -> {
                        pos++
                        val d = parseFactor()
                        if (abs(d) < 1e-12) throw ArithmeticException("Division by zero")
                        x /= d
                    }
                    '%' -> {
                        pos++
                        val d = parseFactor()
                        if (abs(d) < 1e-12) throw ArithmeticException("Modulo by zero")
                        x %= d
                    }
                    else -> return x
                }
            }
            return x
        }

        private fun parseFactor(): Double {
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end")
            if (src[pos] == '+') { pos++; return parseFactor() }
            if (src[pos] == '-') { pos++; return -parseFactor() }
            if (src[pos] == '(') {
                pos++
                val v = parseExpression()
                if (pos >= src.length || src[pos] != ')') throw IllegalArgumentException("Unclosed paren")
                pos++
                return v
            }
            val start = pos
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
            if (start == pos) throw IllegalArgumentException("Expected number")
            return src.substring(start, pos).toDouble()
        }
    }
}
