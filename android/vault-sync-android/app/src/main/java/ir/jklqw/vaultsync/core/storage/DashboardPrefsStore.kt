package ir.jklqw.vaultsync.core.storage

import android.content.Context
import ir.jklqw.vaultsync.core.model.OverviewDashboardConfig

/**
 * Persists the user's editable Overview gadget dashboard layout & privacy blur toggle.
 */
class DashboardPrefsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "zk_overview_dashboard",
        Context.MODE_PRIVATE
    )

    fun load(): OverviewDashboardConfig =
        OverviewDashboardConfig.fromJsonString(prefs.getString(KEY_LAYOUT, null))

    fun save(config: OverviewDashboardConfig) {
        prefs.edit().putString(KEY_LAYOUT, config.toJsonString()).apply()
    }

    companion object {
        private const val KEY_LAYOUT = "dashboard_layout_v2_merged"
    }
}
