package ir.jklqw.vaultsync.core.storage

import android.content.Context
import ir.jklqw.vaultsync.core.launcher.LauncherWorkspaceConfig

class LauncherWorkspaceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "zk_launcher_workspace",
        Context.MODE_PRIVATE
    )

    fun load(): LauncherWorkspaceConfig =
        LauncherWorkspaceConfig.fromJsonString(prefs.getString(KEY_WORKSPACE, null))

    fun save(config: LauncherWorkspaceConfig) {
        prefs.edit().putString(KEY_WORKSPACE, config.toJsonString()).apply()
    }

    companion object {
        private const val KEY_WORKSPACE = "launcher_pages_v1"
    }
}
