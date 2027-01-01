package ir.jklqw.vaultsync.core.launcher

import ir.jklqw.vaultsync.core.model.OverviewDashboardConfig
import org.json.JSONObject

data class LauncherBackupBundle(
    val dashboard: OverviewDashboardConfig,
    val workspace: LauncherWorkspaceConfig,
    val privacy: LauncherPrivacyConfig,
    val speedDials: Map<String, String>,
    val iconShape: String = "SQUIRCLE",
    val dockMode: String = "VAULT_ISLAND",
    val wallpaperScrimAlpha: Float = 0.42f,
    val accentPreset: String = "INDIGO_NEBULA",
    val nowBarEnabled: Boolean = true,
    val edgePanelEnabled: Boolean = true,
    val appPromotionAlgorithm: String = "BAYESIAN_DECAY"
)

/**
 * Serializer/deserializer for encrypted launcher layout backups stored inside
 * `EncryptedVaultDb` (`syncboard` namespace, `kind = "launcher_layout"`) so layouts sync
 * end-to-end encrypted with Drive and export automatically inside `.zkcal.json`.
 */
object LauncherBackupCodec {

    const val VAULT_RECORD_ID = "launcher_layout_v1"

    fun encode(bundle: LauncherBackupBundle): JSONObject {
        val sdObj = JSONObject()
        sanitizeSpeedDials(bundle.speedDials).forEach { (k, v) -> sdObj.put(k, v) }
        return JSONObject()
            .put("id", VAULT_RECORD_ID)
            .put("kind", "launcher_layout")
            .put("schemaVersion", 1)
            .put("dashboardJson", bundle.dashboard.toJsonString())
            .put("workspaceJson", bundle.workspace.toJsonString())
            .put("privacyJson", bundle.privacy.toJsonString())
            .put("speedDials", sdObj)
            .put("iconShape", bundle.iconShape)
            .put("dockMode", bundle.dockMode)
            .put("wallpaperScrimAlpha", LauncherStyleLogic.clampScrimAlpha(bundle.wallpaperScrimAlpha).toDouble())
            .put("accentPreset", bundle.accentPreset)
            .put("nowBarEnabled", bundle.nowBarEnabled)
            .put("edgePanelEnabled", bundle.edgePanelEnabled)
            .put("appPromotionAlgorithm", bundle.appPromotionAlgorithm)
    }

    fun decode(obj: JSONObject): LauncherBackupBundle? {
        if (obj.optString("kind") != "launcher_layout") return null
        val dashboard = OverviewDashboardConfig.fromJsonString(obj.optString("dashboardJson"))
        val workspace = LauncherWorkspaceConfig.fromJsonString(obj.optString("workspaceJson"))
        val privacy = LauncherPrivacyConfig.fromJsonString(obj.optString("privacyJson"))
        val sdObj = obj.optJSONObject("speedDials") ?: JSONObject()
        val rawSpeedDials = LinkedHashMap<String, String>()
        val keys = sdObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            rawSpeedDials[k] = sdObj.optString(k)
        }
        return LauncherBackupBundle(
            dashboard = dashboard,
            workspace = workspace,
            privacy = privacy,
            speedDials = sanitizeSpeedDials(rawSpeedDials),
            iconShape = obj.optString("iconShape", "SQUIRCLE"),
            dockMode = obj.optString("dockMode", "VAULT_ISLAND"),
            wallpaperScrimAlpha = LauncherStyleLogic.clampScrimAlpha(obj.optDouble("wallpaperScrimAlpha", 0.42).toFloat()),
            accentPreset = obj.optString("accentPreset", "INDIGO_NEBULA"),
            nowBarEnabled = obj.optBoolean("nowBarEnabled", true),
            edgePanelEnabled = obj.optBoolean("edgePanelEnabled", true),
            appPromotionAlgorithm = obj.optString("appPromotionAlgorithm", "BAYESIAN_DECAY")
        )
    }

    /**
     * Pure Kotlin portable map codec (0 Android `org.json` dependency) for JVM unit tests
     * and deterministic cross-platform schema validation.
     */
    fun encodePortableMap(bundle: LauncherBackupBundle): Map<String, String> {
        val sd = sanitizeSpeedDials(bundle.speedDials)
            .entries.joinToString(";") { "${it.key}=${it.value}" }
        return linkedMapOf(
            "id" to VAULT_RECORD_ID,
            "kind" to "launcher_layout",
            "schemaVersion" to "1",
            "hiddenPackages" to bundle.privacy.hiddenPackages.sorted().joinToString(","),
            "lockedPackages" to bundle.privacy.lockedPackages.sorted().joinToString(","),
            "showFirewallDots" to bundle.privacy.showFirewallDots.toString(),
            "showNotificationDots" to bundle.privacy.showNotificationDots.toString(),
            "speedDials" to sd,
            "iconShape" to bundle.iconShape,
            "dockMode" to bundle.dockMode,
            "wallpaperScrimAlpha" to LauncherStyleLogic.clampScrimAlpha(bundle.wallpaperScrimAlpha).toString(),
            "accentPreset" to bundle.accentPreset,
            "nowBarEnabled" to bundle.nowBarEnabled.toString(),
            "edgePanelEnabled" to bundle.edgePanelEnabled.toString(),
            "appPromotionAlgorithm" to bundle.appPromotionAlgorithm
        )
    }

    fun decodePortableMap(map: Map<String, String>): LauncherBackupBundle? {
        if (map["kind"] != "launcher_layout") return null
        val hidden = map["hiddenPackages"].orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val locked = map["lockedPackages"].orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val privacy = LauncherPrivacyConfig(
            hiddenPackages = hidden,
            lockedPackages = locked,
            showFirewallDots = map["showFirewallDots"]?.toBooleanStrictOrNull() ?: true,
            showNotificationDots = map["showNotificationDots"]?.toBooleanStrictOrNull() ?: true
        )
        val rawSpeedDials = LinkedHashMap<String, String>()
        map["speedDials"].orEmpty().split(";").forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                rawSpeedDials[pair.substring(0, idx).trim()] = pair.substring(idx + 1).trim()
            }
        }
        return LauncherBackupBundle(
            dashboard = OverviewDashboardConfig.defaultConfig(),
            workspace = LauncherWorkspaceConfig.defaultConfig(),
            privacy = privacy,
            speedDials = sanitizeSpeedDials(rawSpeedDials),
            iconShape = map["iconShape"].orEmpty().ifBlank { "SQUIRCLE" },
            dockMode = map["dockMode"].orEmpty().ifBlank { "VAULT_ISLAND" },
            wallpaperScrimAlpha = LauncherStyleLogic.clampScrimAlpha(map["wallpaperScrimAlpha"]?.toFloatOrNull() ?: 0.42f),
            accentPreset = map["accentPreset"].orEmpty().ifBlank { "INDIGO_NEBULA" },
            nowBarEnabled = map["nowBarEnabled"]?.toBooleanStrictOrNull() ?: true,
            edgePanelEnabled = map["edgePanelEnabled"]?.toBooleanStrictOrNull() ?: true,
            appPromotionAlgorithm = map["appPromotionAlgorithm"].orEmpty().ifBlank { "BAYESIAN_DECAY" }
        )
    }

    fun sanitizeSpeedDials(raw: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        raw.forEach { (k, v) ->
            val ck = k.trim()
            val cv = v.trim()
            if (ck.isNotEmpty() && cv.isNotEmpty()) out[ck] = cv
        }
        return out
    }
}
