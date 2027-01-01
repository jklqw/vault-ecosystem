package ir.jklqw.vaultsync.core.launcher

import ir.jklqw.vaultsync.core.model.toStringList
import org.json.JSONArray
import org.json.JSONObject

data class PackageNotificationBadge(
    val packageName: String,
    val count: Int,
    val latestTitle: String = ""
)

data class LauncherPrivacyConfig(
    val hiddenPackages: Set<String> = emptySet(),
    val lockedPackages: Set<String> = emptySet(),
    val showFirewallDots: Boolean = true,
    val showNotificationDots: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject()
        .put("version", 1)
        .put("hiddenPackages", JSONArray(hiddenPackages.sorted()))
        .put("lockedPackages", JSONArray(lockedPackages.sorted()))
        .put("showFirewallDots", showFirewallDots)
        .put("showNotificationDots", showNotificationDots)

    fun toJsonString(): String = toJson().toString()

    companion object {
        fun fromJson(obj: JSONObject): LauncherPrivacyConfig = LauncherPrivacyConfig(
            hiddenPackages = obj.optJSONArray("hiddenPackages")?.toStringList()?.toSet() ?: emptySet(),
            lockedPackages = obj.optJSONArray("lockedPackages")?.toStringList()?.toSet() ?: emptySet(),
            showFirewallDots = obj.optBoolean("showFirewallDots", true),
            showNotificationDots = obj.optBoolean("showNotificationDots", true)
        )

        fun fromJsonString(raw: String?): LauncherPrivacyConfig {
            if (raw.isNullOrBlank()) return LauncherPrivacyConfig()
            return try {
                fromJson(JSONObject(raw))
            } catch (_: Exception) {
                LauncherPrivacyConfig()
            }
        }
    }
}

/**
 * Pure Kotlin privacy gate logic for VaultSync Launcher (JUnit testable):
 * - Hidden apps vanish completely from App Drawer & Search when Vault is locked
 * - Locked apps require Vault unlock before launch when Vault is locked
 */
object LauncherPrivacyLogic {

    fun toggleHidden(config: LauncherPrivacyConfig, packageName: String): LauncherPrivacyConfig {
        val next = if (packageName in config.hiddenPackages) {
            config.hiddenPackages - packageName
        } else {
            config.hiddenPackages + packageName
        }
        return config.copy(hiddenPackages = next)
    }

    fun toggleLocked(config: LauncherPrivacyConfig, packageName: String): LauncherPrivacyConfig {
        val next = if (packageName in config.lockedPackages) {
            config.lockedPackages - packageName
        } else {
            config.lockedPackages + packageName
        }
        return config.copy(lockedPackages = next)
    }

    fun requiresVaultUnlockToLaunch(
        packageName: String,
        isVaultLocked: Boolean,
        config: LauncherPrivacyConfig
    ): Boolean {
        if (!isVaultLocked) return false
        return packageName in config.lockedPackages || packageName in config.hiddenPackages
    }

    fun hiddenApps(
        allApps: List<LauncherAppEntry>,
        config: LauncherPrivacyConfig
    ): List<LauncherAppEntry> =
        allApps.filter { it.packageName in config.hiddenPackages }.sortedBy { it.label.lowercase() }
}
