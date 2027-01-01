package ir.jklqw.vaultsync.core.launcher

/**
 * Represents a launchable Android activity enumerated via `LauncherApps`
 * (supports personal + work profiles without any third-party dependency).
 */
data class LauncherAppEntry(
    val packageName: String,
    val activityName: String,
    val label: String,
    val userSerial: Long = 0L,
    val isWorkProfile: Boolean = false,
    val launchCount: Int = 0,
    val lastLaunchedMs: Long = 0L,
    val category: AppCategory = AppCategory.TOOLS,
    val slotCounts: List<Int> = listOf(0, 0, 0, 0)
) {
    val componentKey: String
        get() = "$packageName/$activityName#$userSerial"
}

data class LauncherShortcutEntry(
    val id: String,
    val packageName: String,
    val shortLabel: String,
    val userSerial: Long = 0L
)

/**
 * Pure Kotlin App Drawer filtering, alphabetical grouping, and frequency ranking (JUnit testable).
 */
object LauncherAppsLogic {

    fun filterApps(
        apps: List<LauncherAppEntry>,
        query: String,
        hiddenPackages: Set<String> = emptySet()
    ): List<LauncherAppEntry> {
        val visible = apps.filter { it.packageName !in hiddenPackages }
        val q = query.trim()
        if (q.isEmpty()) return visible.sortedBy { it.label.lowercase() }

        val prefix = visible.filter { it.label.startsWith(q, ignoreCase = true) }
        val contains = visible.filter {
            !it.label.startsWith(q, ignoreCase = true) &&
                (it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true))
        }
        return prefix.sortedBy { it.label.lowercase() } + contains.sortedBy { it.label.lowercase() }
    }

    fun frequentApps(
        apps: List<LauncherAppEntry>,
        hiddenPackages: Set<String> = emptySet(),
        limit: Int = 4
    ): List<LauncherAppEntry> {
        return apps
            .filter { it.packageName !in hiddenPackages && it.launchCount > 0 }
            .sortedWith(
                compareByDescending<LauncherAppEntry> { it.launchCount }
                    .thenByDescending { it.lastLaunchedMs }
            )
            .take(limit)
    }

    fun groupAlphabetically(apps: List<LauncherAppEntry>): Map<String, List<LauncherAppEntry>> {
        val sorted = apps.sortedBy { it.label.lowercase() }
        val map = LinkedHashMap<String, MutableList<LauncherAppEntry>>()
        for (app in sorted) {
            val ch = app.label.trim().firstOrNull()
            val key = when {
                ch == null -> "#"
                ch.isLetter() -> ch.uppercase()
                else -> "#"
            }
            map.getOrPut(key) { mutableListOf() }.add(app)
        }
        return map
    }
}
