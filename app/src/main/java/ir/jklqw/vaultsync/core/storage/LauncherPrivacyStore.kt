package ir.jklqw.vaultsync.core.storage

import android.content.Context
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig

class LauncherPrivacyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "zk_launcher_privacy",
        Context.MODE_PRIVATE
    )

    fun load(): LauncherPrivacyConfig =
        LauncherPrivacyConfig.fromJsonString(prefs.getString(KEY_PRIVACY, null))

    fun save(config: LauncherPrivacyConfig) {
        prefs.edit().putString(KEY_PRIVACY, config.toJsonString()).apply()
    }

    companion object {
        private const val KEY_PRIVACY = "launcher_privacy_v1"
    }
}
