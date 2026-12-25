package ir.jklqw.vaultsync.core.launcher

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

enum class LauncherIconShape(val label: String) {
    SQUIRCLE("Squircle"),
    CIRCLE("Circle"),
    ROUNDED("Rounded"),
    LEAF("Leaf");

    fun toComposeShape(): Shape = when (this) {
        SQUIRCLE -> RoundedCornerShape(16.dp)
        CIRCLE -> CircleShape
        ROUNDED -> RoundedCornerShape(10.dp)
        LEAF -> RoundedCornerShape(topStart = 20.dp, bottomEnd = 20.dp, topEnd = 6.dp, bottomStart = 6.dp)
    }

    companion object {
        fun fromStored(raw: String?): LauncherIconShape =
            runCatching { valueOf(raw ?: "SQUIRCLE") }.getOrDefault(SQUIRCLE)
    }
}

enum class VaultDockMode(val label: String) {
    VAULT_ISLAND("Vault Island"),
    HYBRID_DOCK("Hybrid Dock");

    companion object {
        fun fromStored(raw: String?): VaultDockMode =
            runCatching { valueOf(raw ?: "VAULT_ISLAND") }.getOrDefault(VAULT_ISLAND)
    }
}

/**
 * Pure Kotlin helpers for Launcher visual styling & Hybrid Dock resolution (JUnit testable).
 */
object LauncherStyleLogic {

    const val MIN_SCRIM_ALPHA = 0.15f
    const val MAX_SCRIM_ALPHA = 0.88f

    fun clampScrimAlpha(alpha: Float): Float =
        alpha.coerceIn(MIN_SCRIM_ALPHA, MAX_SCRIM_ALPHA)

    /**
     * Resolves up to 4 favorite apps to show on the bottom Hybrid Dock:
     * 1. Explicitly pinned dock packages (if installed & not hidden)
     * 2. Top frequently launched apps
     * 3. Fallback to first pinned apps from Home Workspace or top alphabetical apps
     */
    fun resolveHybridDockApps(
        allApps: List<LauncherAppEntry>,
        dockPackages: List<String>,
        workspace: LauncherWorkspaceConfig,
        hiddenPackages: Set<String>,
        maxApps: Int = 4
    ): List<LauncherAppEntry> {
        val visibleByPkg = allApps
            .filter { it.packageName !in hiddenPackages }
            .associateBy { it.packageName }

        val picked = LinkedHashMap<String, LauncherAppEntry>()

        // 1. Explicit dock packages
        dockPackages.forEach { pkg ->
            visibleByPkg[pkg]?.let { picked[pkg] = it }
        }

        // 2. Frequently used apps
        if (picked.size < maxApps) {
            LauncherAppsLogic.frequentApps(allApps, hiddenPackages = hiddenPackages, limit = maxApps * 2)
                .forEach { app ->
                    if (picked.size < maxApps) picked.putIfAbsent(app.packageName, app)
                }
        }

        // 3. Pinned apps from workspace pages
        if (picked.size < maxApps) {
            workspace.pages.forEach { page ->
                page.items.filterIsInstance<HomeItem.AppPin>().forEach { pin ->
                    if (picked.size < maxApps) {
                        visibleByPkg[pin.packageName]?.let { picked.putIfAbsent(it.packageName, it) }
                    }
                }
            }
        }

        // 4. First visible apps as clean fallback
        if (picked.size < maxApps) {
            allApps.filter { it.packageName !in hiddenPackages }.forEach { app ->
                if (picked.size < maxApps) picked.putIfAbsent(app.packageName, app)
            }
        }

        return picked.values.take(maxApps)
    }
}
