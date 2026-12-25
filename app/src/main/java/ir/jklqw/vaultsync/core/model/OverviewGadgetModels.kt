package ir.jklqw.vaultsync.core.model

import org.json.JSONArray
import org.json.JSONObject

enum class GadgetSize(val label: String, val span: Int) {
    COMPACT("1×1", 1),
    WIDE("2×1", 2),
    LARGE("2×2", 2);

    fun next(): GadgetSize = when (this) {
        COMPACT -> WIDE
        WIDE -> LARGE
        LARGE -> COMPACT
    }
}

enum class GadgetType(
    val title: String,
    val subtitle: String,
    val defaultSize: GadgetSize
) {
    CLOCK_CALENDAR(
        title = "Clock & Next Event",
        subtitle = "Live time, date, and upcoming encrypted calendar event",
        defaultSize = GadgetSize.WIDE
    ),
    VAULT_STORAGE(
        title = "Vault Storage & Data",
        subtitle = "Total encrypted records and breakdown across all modules",
        defaultSize = GadgetSize.COMPACT
    ),
    RESOURCE_FIREWALL(
        title = "Resource & Firewall",
        subtitle = "Device RAM/storage usage and live VPN DNS firewall stats",
        defaultSize = GadgetSize.COMPACT
    ),
    GALLERY_SPOTLIGHT(
        title = "Gallery Spotlight",
        subtitle = "Latest encrypted photos with optional privacy blur mask",
        defaultSize = GadgetSize.LARGE
    ),
    SYNC_STATUS(
        title = "Sync & Queue",
        subtitle = "Last SHA-256 verified Drive sync status and quick sync button",
        defaultSize = GadgetSize.WIDE
    ),
    UNREAD_PULSE(
        title = "Calls & Messages Pulse",
        subtitle = "Missed calls, SMS & AI conversation counts, latest preview",
        defaultSize = GadgetSize.COMPACT
    ),
    QUICK_NOTE(
        title = "Quick Note",
        subtitle = "Capture an encrypted MEMOIR note directly from Overview",
        defaultSize = GadgetSize.WIDE
    ),
    AI_QUICK_PROMPT(
        title = "AI Quick Prompt",
        subtitle = "Start an encrypted AI conversation directly from Overview",
        defaultSize = GadgetSize.WIDE
    ),
    SECURITY_SHIELD(
        title = "Security Shield",
        subtitle = "Zero-Knowledge encryption status, auto-lock timer & instant lock",
        defaultSize = GadgetSize.COMPACT
    ),
    PINNED_BOOKMARKS(
        title = "Pinned Bookmarks",
        subtitle = "Quick jump to your encrypted saved links",
        defaultSize = GadgetSize.WIDE
    )
}

data class DashboardGadgetConfig(
    val type: GadgetType,
    val size: GadgetSize = type.defaultSize
) {
    fun toJson(): JSONObject = JSONObject()
        .put("type", type.name)
        .put("size", size.name)

    companion object {
        fun fromJson(o: JSONObject): DashboardGadgetConfig? {
            val t = runCatching { GadgetType.valueOf(o.getString("type")) }.getOrNull() ?: return null
            val s = runCatching { GadgetSize.valueOf(o.optString("size", t.defaultSize.name)) }
                .getOrDefault(t.defaultSize)
            return DashboardGadgetConfig(type = t, size = s)
        }
    }
}

data class OverviewDashboardConfig(
    val gadgets: List<DashboardGadgetConfig>,
    val privacyBlurEnabled: Boolean = false
) {
    fun availableToAdd(): List<GadgetType> {
        val active = gadgets.map { it.type }.toSet()
        return GadgetType.entries.filter { it !in active }
    }

    fun addGadget(type: GadgetType): OverviewDashboardConfig {
        if (gadgets.any { it.type == type }) return this
        return copy(gadgets = gadgets + DashboardGadgetConfig(type, type.defaultSize))
    }

    fun removeGadget(type: GadgetType): OverviewDashboardConfig =
        copy(gadgets = gadgets.filterNot { it.type == type })

    fun cycleSize(type: GadgetType): OverviewDashboardConfig =
        copy(gadgets = gadgets.map { if (it.type == type) it.copy(size = it.size.next()) else it })

    fun moveUp(type: GadgetType): OverviewDashboardConfig {
        val idx = gadgets.indexOfFirst { it.type == type }
        if (idx <= 0) return this
        val mutable = gadgets.toMutableList()
        val item = mutable.removeAt(idx)
        mutable.add(idx - 1, item)
        return copy(gadgets = mutable)
    }

    fun moveDown(type: GadgetType): OverviewDashboardConfig {
        val idx = gadgets.indexOfFirst { it.type == type }
        if (idx < 0 || idx >= gadgets.lastIndex) return this
        val mutable = gadgets.toMutableList()
        val item = mutable.removeAt(idx)
        mutable.add(idx + 1, item)
        return copy(gadgets = mutable)
    }

    fun togglePrivacyBlur(): OverviewDashboardConfig =
        copy(privacyBlurEnabled = !privacyBlurEnabled)

    fun toJsonString(): String {
        val arr = JSONArray()
        gadgets.forEach { arr.put(it.toJson()) }
        return JSONObject()
            .put("version", 1)
            .put("privacyBlurEnabled", privacyBlurEnabled)
            .put("gadgets", arr)
            .toString()
    }

    companion object {
        fun defaultConfig(): OverviewDashboardConfig = OverviewDashboardConfig(
            gadgets = listOf(
                DashboardGadgetConfig(GadgetType.CLOCK_CALENDAR, GadgetSize.WIDE),
                DashboardGadgetConfig(GadgetType.VAULT_STORAGE, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.RESOURCE_FIREWALL, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.GALLERY_SPOTLIGHT, GadgetSize.WIDE),
                DashboardGadgetConfig(GadgetType.UNREAD_PULSE, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.SECURITY_SHIELD, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.AI_QUICK_PROMPT, GadgetSize.WIDE),
                DashboardGadgetConfig(GadgetType.SYNC_STATUS, GadgetSize.WIDE)
            ),
            privacyBlurEnabled = false
        )

        fun fromJsonString(raw: String?): OverviewDashboardConfig {
            if (raw.isNullOrBlank()) return defaultConfig()
            return try {
                val root = JSONObject(raw)
                val blur = root.optBoolean("privacyBlurEnabled", false)
                val arr = root.optJSONArray("gadgets") ?: return defaultConfig()
                val items = ArrayList<DashboardGadgetConfig>(arr.length())
                val seen = HashSet<GadgetType>()
                for (i in 0 until arr.length()) {
                    val cfg = DashboardGadgetConfig.fromJson(arr.getJSONObject(i))
                    if (cfg != null && seen.add(cfg.type)) {
                        items.add(cfg)
                    }
                }
                if (items.isEmpty()) defaultConfig().copy(privacyBlurEnabled = blur)
                else OverviewDashboardConfig(gadgets = items, privacyBlurEnabled = blur)
            } catch (_: Exception) {
                defaultConfig()
            }
        }

        /**
         * Packs gadgets into a 2-column Bento layout:
         * consecutive 1×1 (span 1) gadgets share a row; 2×1 and 2×2 (span 2) occupy a full row.
         */
        fun packIntoRows(gadgets: List<DashboardGadgetConfig>): List<List<DashboardGadgetConfig>> {
            val rows = ArrayList<List<DashboardGadgetConfig>>()
            var pendingCompact: DashboardGadgetConfig? = null
            for (g in gadgets) {
                if (g.size.span == 1) {
                    val prev = pendingCompact
                    if (prev == null) {
                        pendingCompact = g
                    } else {
                        rows.add(listOf(prev, g))
                        pendingCompact = null
                    }
                } else {
                    if (pendingCompact != null) {
                        rows.add(listOf(pendingCompact))
                        pendingCompact = null
                    }
                    rows.add(listOf(g))
                }
            }
            if (pendingCompact != null) {
                rows.add(listOf(pendingCompact))
            }
            return rows
        }
    }
}
