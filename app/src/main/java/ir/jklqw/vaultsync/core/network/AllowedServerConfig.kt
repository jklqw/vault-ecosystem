package ir.jklqw.vaultsync.core.network

import android.content.Context
import ir.jklqw.vaultsync.core.crypto.BiometricPasskeyStore
import ir.jklqw.vaultsync.core.model.GalleryQualityPreset

data class AllowedServerConfig(
    val useLocalMockDrive: Boolean = true,
    val driveBaseUrl: String = "https://drive.jklqw.local:8443",
    val useLocalMockAi: Boolean = true,
    val aiBaseUrl: String = "https://ai.jklqw.local:8443",
    val aiEndpointPath: String = "/api/v1/ai/chat",
    val aiModelName: String = "ecosystem-default",
    val allowedHosts: Set<String> = setOf("drive.jklqw.local", "ai.jklqw.local"),
    val allowedIps: Set<String> = setOf("127.0.0.1"),
    val spkiSha256Pins: Set<String> = emptySet(),
    val serverPublicKeyBase64: String = "",
    val serverSignPublicKeyJson: String = "",
    val serverKeyKid: String = "",
    val strictSignatureCheck: Boolean = false,
    val authToken: String = "",
    val authBoundBiometric: Boolean = false,
    val firewallModeAllApps: Boolean = false,
    val firewallBypassPackages: Set<String> = emptySet(),
    val galleryQuality: GalleryQualityPreset = GalleryQualityPreset.HIGH,
    val stripGalleryExif: Boolean = true,
    val syncGalleryWifiOnly: Boolean = true,
    val autoLockMinutes: Int = 5,
    val onboardingCompleted: Boolean = false,
    val themeMode: String = "AMOLED",
    val launcherDualModeLock: Boolean = true,
    val drawerColumns: Int = 4,
    val swipeDownAction: String = "SEARCH",
    val doubleTapHomeAction: String = "LOCK_VAULT",
    val iconShape: String = "SQUIRCLE",
    val wallpaperScrimAlpha: Float = 0.42f,
    val dockMode: String = "VAULT_ISLAND",
    val dockAppPackages: List<String> = emptyList(),
    val accentPreset: String = "INDIGO_NEBULA",
    val nowBarEnabled: Boolean = true,
    val edgePanelEnabled: Boolean = true,
    val biometricPasskeyEnabled: Boolean = true,
    val lockOnlyOnScreenOff: Boolean = true,
    val appPromotionAlgorithm: String = "BAYESIAN_DECAY",
    val blackBackgroundTipDismissed: Boolean = false
)

class ServerConfigStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "zk_server_policy",
        Context.MODE_PRIVATE
    )
    private val secretStore = BiometricPasskeyStore(context.applicationContext)

    fun load(): AllowedServerConfig {
        val hosts = prefs.getString("allowed_hosts", "drive.jklqw.local,ai.jklqw.local")
            .orEmpty().split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val ips = prefs.getString("allowed_ips", "127.0.0.1")
            .orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val pins = prefs.getString("spki_pins", "")
            .orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val bypassPkgs = prefs.getString("fw_bypass_pkgs", "")
            .orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val quality = runCatching {
            GalleryQualityPreset.valueOf(prefs.getString("gallery_quality", "HIGH") ?: "HIGH")
        }.getOrDefault(GalleryQualityPreset.HIGH)

        val legacyPlainToken = prefs.getString("auth_token", "").orEmpty()
        val encryptedToken = secretStore.readEncryptedSecret("drive_auth_token")
        val resolvedToken = if (encryptedToken.isNotBlank()) {
            encryptedToken
        } else if (legacyPlainToken.isNotBlank()) {
            if (secretStore.saveEncryptedSecret("drive_auth_token", legacyPlainToken)) {
                prefs.edit().remove("auth_token").apply()
            }
            legacyPlainToken
        } else ""

        return AllowedServerConfig(
            useLocalMockDrive = prefs.getBoolean("use_local_mock", true),
            driveBaseUrl = prefs.getString("drive_base_url", "https://drive.jklqw.local:8443").orEmpty(),
            useLocalMockAi = prefs.getBoolean("use_local_mock_ai", true),
            aiBaseUrl = prefs.getString("ai_base_url", "https://ai.jklqw.local:8443").orEmpty(),
            aiEndpointPath = prefs.getString("ai_endpoint_path", "/api/v1/ai/chat").orEmpty(),
            aiModelName = prefs.getString("ai_model_name", "ecosystem-default").orEmpty(),
            allowedHosts = hosts,
            allowedIps = ips,
            spkiSha256Pins = pins,
            serverPublicKeyBase64 = prefs.getString("server_pubkey_b64", "").orEmpty(),
            serverSignPublicKeyJson = prefs.getString("server_sign_pubkey_json", "").orEmpty(),
            serverKeyKid = prefs.getString("server_key_kid", "").orEmpty(),
            strictSignatureCheck = prefs.getBoolean("strict_sig", false),
            authToken = resolvedToken,
            authBoundBiometric = prefs.getBoolean("auth_bound_biometric", false),
            firewallModeAllApps = prefs.getBoolean("fw_all_apps", false),
            firewallBypassPackages = bypassPkgs,
            galleryQuality = quality,
            stripGalleryExif = prefs.getBoolean("strip_gallery_exif", true),
            syncGalleryWifiOnly = prefs.getBoolean("sync_gallery_wifi_only", true),
            autoLockMinutes = prefs.getInt("auto_lock_minutes", 5),
            onboardingCompleted = prefs.getBoolean("onboarding_completed", false),
            themeMode = prefs.getString("theme_mode", "AMOLED") ?: "AMOLED",
            launcherDualModeLock = prefs.getBoolean("launcher_dual_mode_lock", true),
            drawerColumns = prefs.getInt("launcher_drawer_cols", 4).coerceIn(4, 5),
            swipeDownAction = prefs.getString("launcher_swipe_down", "SEARCH") ?: "SEARCH",
            doubleTapHomeAction = prefs.getString("launcher_double_tap", "LOCK_VAULT") ?: "LOCK_VAULT",
            iconShape = prefs.getString("launcher_icon_shape", "SQUIRCLE") ?: "SQUIRCLE",
            wallpaperScrimAlpha = prefs.getFloat("launcher_wallpaper_scrim", 0.42f).coerceIn(0.15f, 0.88f),
            dockMode = prefs.getString("launcher_dock_mode", "VAULT_ISLAND") ?: "VAULT_ISLAND",
            dockAppPackages = prefs.getString("launcher_dock_pkgs", "")
                .orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() },
            accentPreset = prefs.getString("launcher_accent_preset", "INDIGO_NEBULA") ?: "INDIGO_NEBULA",
            nowBarEnabled = prefs.getBoolean("launcher_now_bar", true),
            edgePanelEnabled = prefs.getBoolean("launcher_edge_panel", true),
            biometricPasskeyEnabled = prefs.getBoolean("vault_biometric_passkey", true),
            lockOnlyOnScreenOff = prefs.getBoolean("vault_lock_only_screen_off", true),
            appPromotionAlgorithm = prefs.getString("launcher_promo_algo", "BAYESIAN_DECAY") ?: "BAYESIAN_DECAY",
            blackBackgroundTipDismissed = prefs.getBoolean("black_bg_tip_dismissed", false)
        )
    }

    fun save(config: AllowedServerConfig) {
        // Store authToken encrypted in AndroidKeyStore; remove legacy plaintext pref.
        secretStore.saveEncryptedSecret("drive_auth_token", config.authToken.trim())
        prefs.edit()
            .remove("auth_token")
            .putBoolean("use_local_mock", config.useLocalMockDrive)
            .putString("drive_base_url", config.driveBaseUrl.trim().trimEnd('/'))
            .putBoolean("use_local_mock_ai", config.useLocalMockAi)
            .putString("ai_base_url", config.aiBaseUrl.trim().trimEnd('/'))
            .putString("ai_endpoint_path", config.aiEndpointPath.trim())
            .putString("ai_model_name", config.aiModelName.trim())
            .putString("allowed_hosts", config.allowedHosts.joinToString(","))
            .putString("allowed_ips", config.allowedIps.joinToString(","))
            .putString("spki_pins", config.spkiSha256Pins.joinToString(","))
            .putString("server_pubkey_b64", config.serverPublicKeyBase64.trim())
            .putString("server_sign_pubkey_json", config.serverSignPublicKeyJson.trim())
            .putString("server_key_kid", config.serverKeyKid.trim())
            .putBoolean("strict_sig", config.strictSignatureCheck)
            .putBoolean("auth_bound_biometric", config.authBoundBiometric)
            .putBoolean("fw_all_apps", config.firewallModeAllApps)
            .putString("fw_bypass_pkgs", config.firewallBypassPackages.joinToString(","))
            .putString("gallery_quality", config.galleryQuality.name)
            .putBoolean("strip_gallery_exif", config.stripGalleryExif)
            .putBoolean("sync_gallery_wifi_only", config.syncGalleryWifiOnly)
            .putInt("auto_lock_minutes", config.autoLockMinutes)
            .putBoolean("onboarding_completed", config.onboardingCompleted)
            .putString("theme_mode", config.themeMode)
            .putBoolean("launcher_dual_mode_lock", config.launcherDualModeLock)
            .putInt("launcher_drawer_cols", config.drawerColumns.coerceIn(4, 5))
            .putString("launcher_swipe_down", config.swipeDownAction)
            .putString("launcher_double_tap", config.doubleTapHomeAction)
            .putString("launcher_icon_shape", config.iconShape)
            .putFloat("launcher_wallpaper_scrim", config.wallpaperScrimAlpha.coerceIn(0.15f, 0.88f))
            .putString("launcher_dock_mode", config.dockMode)
            .putString("launcher_dock_pkgs", config.dockAppPackages.joinToString(","))
            .putString("launcher_accent_preset", config.accentPreset)
            .putBoolean("launcher_now_bar", config.nowBarEnabled)
            .putBoolean("launcher_edge_panel", config.edgePanelEnabled)
            .putBoolean("vault_biometric_passkey", config.biometricPasskeyEnabled)
            .putBoolean("vault_lock_only_screen_off", config.lockOnlyOnScreenOff)
            .putString("launcher_promo_algo", config.appPromotionAlgorithm)
            .putBoolean("black_bg_tip_dismissed", config.blackBackgroundTipDismissed)
            .apply()
    }
}
