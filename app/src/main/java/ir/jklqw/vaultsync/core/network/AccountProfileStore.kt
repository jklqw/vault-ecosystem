package ir.jklqw.vaultsync.core.network

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class VaultAccountProfile(
    val id: String,
    val displayName: String,
    val driveBaseUrl: String,
    val aiBaseUrl: String,
    val useLocalMockDrive: Boolean = true,
    val useLocalMockAi: Boolean = true,
    val avatarColorHex: Long = 0xFF6366F1L,
    val isActive: Boolean = false
) {
    val initials: String
        get() = AccountProfileLogic.extractInitials(displayName)

    val endpointLabel: String
        get() = AccountProfileLogic.formatEndpointLabel(driveBaseUrl, useLocalMockDrive)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("displayName", displayName)
        .put("driveBaseUrl", driveBaseUrl)
        .put("aiBaseUrl", aiBaseUrl)
        .put("useLocalMockDrive", useLocalMockDrive)
        .put("useLocalMockAi", useLocalMockAi)
        .put("avatarColorHex", avatarColorHex)
        .put("isActive", isActive)

    companion object {
        fun fromJson(o: JSONObject): VaultAccountProfile = VaultAccountProfile(
            id = o.optString("id").ifBlank { "acc_${UUID.randomUUID().toString().take(8)}" },
            displayName = o.optString("displayName", "VaultSync Personal"),
            driveBaseUrl = o.optString("driveBaseUrl", "https://drive.jklqw.local:8443"),
            aiBaseUrl = o.optString("aiBaseUrl", "https://ai.jklqw.local:8443"),
            useLocalMockDrive = o.optBoolean("useLocalMockDrive", true),
            useLocalMockAi = o.optBoolean("useLocalMockAi", true),
            avatarColorHex = o.optLong("avatarColorHex", 0xFF6366F1L),
            isActive = o.optBoolean("isActive", false)
        )
    }
}

/**
 * Pure Kotlin helper logic for multi-vault account switching & serialization (JUnit testable).
 */
object AccountProfileLogic {

    private val palette = listOf(
        0xFF6366F1L,
        0xFF34C759L,
        0xFF3B82F6L,
        0xFFA855F7L,
        0xFFE37400L,
        0xFF00ACC1L
    )

    fun extractInitials(displayName: String): String {
        val parts = displayName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> "VS"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> "${parts[0].first()}${parts[1].first()}".uppercase()
        }
    }

    fun formatEndpointLabel(driveBaseUrl: String, useLocalMockDrive: Boolean): String {
        if (useLocalMockDrive) return "Local Offline Vault"
        val cleaned = driveBaseUrl
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .trim()
        return cleaned.ifBlank { "Self-Hosted Drive" }
    }

    fun defaultProfile(cfg: AllowedServerConfig): VaultAccountProfile = VaultAccountProfile(
        id = "acc_default",
        displayName = "Personal Vault",
        driveBaseUrl = cfg.driveBaseUrl,
        aiBaseUrl = cfg.aiBaseUrl,
        useLocalMockDrive = cfg.useLocalMockDrive,
        useLocalMockAi = cfg.useLocalMockAi,
        avatarColorHex = palette[0],
        isActive = true
    )

    fun switchActive(profiles: List<VaultAccountProfile>, targetId: String): List<VaultAccountProfile> {
        if (profiles.none { it.id == targetId }) return profiles
        return profiles.map { it.copy(isActive = it.id == targetId) }
    }

    fun addProfile(
        existing: List<VaultAccountProfile>,
        displayName: String,
        driveBaseUrl: String,
        aiBaseUrl: String,
        useLocalMockDrive: Boolean,
        useLocalMockAi: Boolean
    ): List<VaultAccountProfile> {
        val color = palette[existing.size % palette.size]
        val created = VaultAccountProfile(
            id = "acc_${UUID.randomUUID().toString().take(8)}",
            displayName = displayName.trim().ifBlank { "Vault ${existing.size + 1}" },
            driveBaseUrl = driveBaseUrl.trim().ifBlank { "https://drive.jklqw.local:8443" },
            aiBaseUrl = aiBaseUrl.trim().ifBlank { "https://ai.jklqw.local:8443" },
            useLocalMockDrive = useLocalMockDrive,
            useLocalMockAi = useLocalMockAi,
            avatarColorHex = color,
            isActive = true
        )
        return existing.map { it.copy(isActive = false) } + created
    }

    fun removeProfile(existing: List<VaultAccountProfile>, targetId: String): List<VaultAccountProfile> {
        if (existing.size <= 1) return existing
        val remaining = existing.filterNot { it.id == targetId }
        if (remaining.isEmpty()) return existing
        return if (remaining.any { it.isActive }) {
            remaining
        } else {
            listOf(remaining.first().copy(isActive = true)) + remaining.drop(1)
        }
    }

    fun syncActiveWithServerConfig(
        profiles: List<VaultAccountProfile>,
        cfg: AllowedServerConfig
    ): List<VaultAccountProfile> {
        if (profiles.isEmpty()) return listOf(defaultProfile(cfg))
        return profiles.map { p ->
            if (p.isActive) {
                p.copy(
                    driveBaseUrl = cfg.driveBaseUrl,
                    aiBaseUrl = cfg.aiBaseUrl,
                    useLocalMockDrive = cfg.useLocalMockDrive,
                    useLocalMockAi = cfg.useLocalMockAi
                )
            } else p
        }
    }

    fun toJsonString(profiles: List<VaultAccountProfile>): String {
        val arr = JSONArray()
        profiles.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    fun fromJsonString(raw: String?): List<VaultAccountProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<VaultAccountProfile>(arr.length())
            for (i in 0 until arr.length()) {
                list.add(VaultAccountProfile.fromJson(arr.getJSONObject(i)))
            }
            if (list.isNotEmpty() && list.none { it.isActive }) {
                list[0] = list[0].copy(isActive = true)
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }
}

class AccountProfileStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "zk_vault_accounts",
        Context.MODE_PRIVATE
    )

    fun load(currentConfig: AllowedServerConfig): List<VaultAccountProfile> {
        val parsed = AccountProfileLogic.fromJsonString(prefs.getString(KEY_PROFILES, null))
        if (parsed.isNotEmpty()) return parsed
        val seeded = listOf(AccountProfileLogic.defaultProfile(currentConfig))
        save(seeded)
        return seeded
    }

    fun save(profiles: List<VaultAccountProfile>) {
        prefs.edit().putString(KEY_PROFILES, AccountProfileLogic.toJsonString(profiles)).apply()
    }

    companion object {
        private const val KEY_PROFILES = "vault_profiles_json"
    }
}
