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
    val edgePanelEnabled: Boolean = true
)

/**
 * Pure Kotlin serializer/deserializer for encrypted launcher layout backups stored inside
 * `EncryptedVaultDb` (`syncboard` namespace, `kind = "launcher_layout"`) so layouts sync
 * end-to-end encrypted with Drive and export automatically inside `.zkcal.json`.
 */
object LauncherBackupCodec {

    const val VAULT_RECORD_ID = "launcher_layout_v1"

    fun encode(bundle: LauncherBackupBundle): JSONObject {
        val sdObj = JSONObject()
        bundle.speedDials.forEach { (k, v) -> sdObj.put(k, v) }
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
            .put("wallpaperScrimAlpha", bundle.wallpaperScrimAlpha.toDouble())
            .put("accentPreset", bundle.accentPreset)
            .put("nowBarEnabled", bundle.nowBarEnabled)
            .put("edgePanelEnabled", bundle.edgePanelEnabled)
    }

    fun decode(obj: JSONObject): LauncherBackupBundle? {
        if (obj.optString("kind") != "launcher_layout") return null
        val dashboard = OverviewDashboardConfig.fromJsonString(obj.optString("dashboardJson"))
        val workspace = LauncherWorkspaceConfig.fromJsonString(obj.optString("workspaceJson"))
        val privacy = LauncherPrivacyConfig.fromJsonString(obj.optString("privacyJson"))
        val sdObj = obj.optJSONObject("speedDials") ?: JSONObject()
        val speedDials = LinkedHashMap<String, String>()
        val keys = sdObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = sdObj.optString(k).trim()
            if (v.isNotEmpty()) speedDials[k] = v
        }
        return LauncherBackupBundle(
            dashboard = dashboard,
            workspace = workspace,
            privacy = privacy,
            speedDials = speedDials,
            iconShape = obj.optString("iconShape", "SQUIRCLE"),
            dockMode = obj.optString("dockMode", "VAULT_ISLAND"),
            wallpaperScrimAlpha = obj.optDouble("wallpaperScrimAlpha", 0.42).toFloat().coerceIn(0.15f, 0.88f),
            accentPreset = obj.optString("accentPreset", "INDIGO_NEBULA"),
            nowBarEnabled = obj.optBoolean("nowBarEnabled", true),
            edgePanelEnabled = obj.optBoolean("edgePanelEnabled", true)
        )
    }
}
