package ir.jklqw.vaultsync.core.model

import org.json.JSONArray
import org.json.JSONObject

enum class GadgetCategory(val label: String) {
    SYSTEM("System & Hardware"),
    SENSORS("Sensors"),
    VAULT("Vault & Data"),
    QUICK_ACTIONS("Quick Actions")
}

enum class GadgetSize(
    val label: String,
    val colSpan: Int,
    val rowSpan: Int
) {
    COMPACT("1×1", colSpan = 1, rowSpan = 1),
    WIDE("2×1", colSpan = 2, rowSpan = 1),
    TALL("1×2", colSpan = 1, rowSpan = 2),
    LARGE("2×2", colSpan = 2, rowSpan = 2);

    /** Backward-compatible horizontal column span alias. */
    val span: Int get() = colSpan

    fun next(): GadgetSize = when (this) {
        COMPACT -> WIDE
        WIDE -> TALL
        TALL -> LARGE
        LARGE -> COMPACT
    }

    companion object {
        fun fromSpans(cols: Int, rows: Int): GadgetSize = when {
            cols >= 2 && rows >= 2 -> LARGE
            cols >= 2 -> WIDE
            rows >= 2 -> TALL
            else -> COMPACT
        }
    }
}

enum class GadgetType(
    val title: String,
    val subtitle: String,
    val defaultSize: GadgetSize,
    val category: GadgetCategory
) {
    // --- System & Hardware Telemetry ---
    CPU_MONITOR(
        title = "CPU Usage & Cores",
        subtitle = "Live CPU load sparkline, clock MHz, and per-core frequency bars",
        defaultSize = GadgetSize.WIDE,
        category = GadgetCategory.SYSTEM
    ),
    GPU_RENDER_MONITOR(
        title = "GPU & Frame Render",
        subtitle = "GPU chip, render load %, live FPS, and frame time sparkline",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.SYSTEM
    ),
    RESOURCE_FIREWALL(
        title = "RAM, Disk & Firewall",
        subtitle = "Memory & storage usage alongside VPN DNS firewall counters",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.SYSTEM
    ),
    BATTERY_THERMAL(
        title = "Battery & Thermal",
        subtitle = "Charge %, temperature °C, voltage mV, and current draw mA",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.SYSTEM
    ),
    NETWORK_SPEED(
        title = "Network Speed",
        subtitle = "Live download/upload throughput and VPN firewall status",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.SYSTEM
    ),

    // --- Hardware Sensors ---
    COMPASS(
        title = "Compass",
        subtitle = "Live magnetic heading dial, cardinal direction, and µT field",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.SENSORS
    ),
    GYROSCOPE_LEVEL(
        title = "Gyroscope & Spirit Level",
        subtitle = "Interactive bubble level (pitch/roll) + 3-axis gyro rad/s",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.SENSORS
    ),
    SENSOR_SUITE(
        title = "Sensor Suite",
        subtitle = "Ambient light (Lux), G-Force accelerometer, barometer & proximity",
        defaultSize = GadgetSize.WIDE,
        category = GadgetCategory.SENSORS
    ),

    // --- Vault & Data ---
    CLOCK_CALENDAR(
        title = "Clock & Next Event",
        subtitle = "Live time, date, and upcoming encrypted calendar event",
        defaultSize = GadgetSize.WIDE,
        category = GadgetCategory.VAULT
    ),
    VAULT_STORAGE(
        title = "Vault Storage & Data",
        subtitle = "Total encrypted records and breakdown across all modules",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.VAULT
    ),
    GALLERY_SPOTLIGHT(
        title = "Gallery Spotlight",
        subtitle = "Latest encrypted photos with optional privacy blur mask",
        defaultSize = GadgetSize.LARGE,
        category = GadgetCategory.VAULT
    ),
    SYNC_STATUS(
        title = "Sync & Queue",
        subtitle = "Last SHA-256 verified Drive sync status and quick sync button",
        defaultSize = GadgetSize.WIDE,
        category = GadgetCategory.VAULT
    ),
    UNREAD_PULSE(
        title = "Calls & Messages Pulse",
        subtitle = "Missed calls, conversation counts, and latest message preview",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.VAULT
    ),
    SECURITY_SHIELD(
        title = "Security Shield",
        subtitle = "Zero-Knowledge encryption status, auto-lock timer & instant lock",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.VAULT
    ),

    // --- Quick Actions ---
    QUICK_NOTE(
        title = "Quick Note",
        subtitle = "Capture an encrypted MEMOIR note directly from Overview",
        defaultSize = GadgetSize.WIDE,
        category = GadgetCategory.QUICK_ACTIONS
    ),
    AI_QUICK_PROMPT(
        title = "AI Quick Prompt",
        subtitle = "Start an encrypted conversation directly from Overview",
        defaultSize = GadgetSize.WIDE,
        category = GadgetCategory.QUICK_ACTIONS
    ),
    PINNED_BOOKMARKS(
        title = "Pinned Bookmarks",
        subtitle = "Quick jump to your encrypted saved links",
        defaultSize = GadgetSize.WIDE,
        category = GadgetCategory.QUICK_ACTIONS
    ),
    FOCUS_TIMER(
        title = "Focus & Pomodoro",
        subtitle = "25m Focus / 5m Break timer synced live with Now Bar",
        defaultSize = GadgetSize.COMPACT,
        category = GadgetCategory.QUICK_ACTIONS
    ),
    MEDIA_PLAYER(
        title = "Live Media Player",
        subtitle = "Now playing track, artist, equalizer & playback controls",
        defaultSize = GadgetSize.WIDE,
        category = GadgetCategory.SYSTEM
    ),
    QUICK_CONTROLS(
        title = "Quick Hardware Controls",
        subtitle = "One-tap Torch, Ringer mode, VPN Firewall & Vault Lock",
        defaultSize = GadgetSize.WIDE,
        category = GadgetCategory.QUICK_ACTIONS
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

data class BentoGridPlacement(
    val gadget: DashboardGadgetConfig,
    val col: Int,       // 0 or 1
    val row: Int,       // 0..N
    val colSpan: Int,   // 1 or 2
    val rowSpan: Int    // 1 or 2
)

/**
 * Pure Kotlin 2-column Bento grid layout packer & touch drag-resize snapper (JUnit testable).
 * Supports 1×1, 2×1, 1×2, and 2×2 widgets with zero overlap and instant finger-drag resizing.
 */
object BentoPlacementEngine {

    fun computePlacements(gadgets: List<DashboardGadgetConfig>): List<BentoGridPlacement> {
        val occupied = HashSet<Long>()
        fun key(c: Int, r: Int): Long = (r.toLong() shl 4) or c.toLong()
        fun fits(c: Int, r: Int, cs: Int, rs: Int): Boolean {
            if (c + cs > 2) return false
            for (dr in 0 until rs) {
                for (dc in 0 until cs) {
                    if (key(c + dc, r + dr) in occupied) return false
                }
            }
            return true
        }

        val out = ArrayList<BentoGridPlacement>(gadgets.size)
        for (g in gadgets) {
            val cs = g.size.colSpan.coerceIn(1, 2)
            val rs = g.size.rowSpan.coerceIn(1, 2)
            var placed = false
            var r = 0
            while (!placed) {
                for (c in 0..(2 - cs)) {
                    if (fits(c, r, cs, rs)) {
                        for (dr in 0 until rs) {
                            for (dc in 0 until cs) {
                                occupied.add(key(c + dc, r + dr))
                            }
                        }
                        out.add(BentoGridPlacement(g, col = c, row = r, colSpan = cs, rowSpan = rs))
                        placed = true
                        break
                    }
                }
                if (!placed) r += 1
            }
        }
        return out
    }

    fun totalRows(placements: List<BentoGridPlacement>): Int =
        placements.maxOfOrNull { it.row + it.rowSpan } ?: 0

    /**
     * Converts a continuous finger drag delta (in pixels) on the bottom-right resize handle
     * into the snapped target `GadgetSize` (`1×1`, `2×1`, `1×2`, or `2×2`).
     */
    fun snapResizeDrag(
        startSize: GadgetSize,
        dragDxPx: Float,
        dragDyPx: Float,
        cellWidthPx: Float,
        cellHeightPx: Float
    ): GadgetSize {
        val w = cellWidthPx.coerceAtLeast(1f)
        val h = cellHeightPx.coerceAtLeast(1f)
        val projectedCols = if ((startSize.colSpan * w + dragDxPx) >= w * 1.42f) 2 else 1
        val projectedRows = if ((startSize.rowSpan * h + dragDyPx) >= h * 1.42f) 2 else 1
        return GadgetSize.fromSpans(projectedCols, projectedRows)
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

    fun setSize(type: GadgetType, newSize: GadgetSize): OverviewDashboardConfig =
        copy(gadgets = gadgets.map { if (it.type == type) it.copy(size = newSize) else it })

    fun reorderByType(fromType: GadgetType, toType: GadgetType): OverviewDashboardConfig {
        if (fromType == toType) return this
        val fromIdx = gadgets.indexOfFirst { it.type == fromType }
        val toIdx = gadgets.indexOfFirst { it.type == toType }
        if (fromIdx < 0 || toIdx < 0) return this
        val mutable = gadgets.toMutableList()
        val item = mutable.removeAt(fromIdx)
        mutable.add(toIdx, item)
        return copy(gadgets = mutable)
    }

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
            .put("version", 2)
            .put("privacyBlurEnabled", privacyBlurEnabled)
            .put("gadgets", arr)
            .toString()
    }

    companion object {
        fun defaultConfig(): OverviewDashboardConfig = OverviewDashboardConfig(
            gadgets = listOf(
                DashboardGadgetConfig(GadgetType.CLOCK_CALENDAR, GadgetSize.WIDE),
                DashboardGadgetConfig(GadgetType.CPU_MONITOR, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.GPU_RENDER_MONITOR, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.COMPASS, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.GYROSCOPE_LEVEL, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.VAULT_STORAGE, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.RESOURCE_FIREWALL, GadgetSize.COMPACT),
                DashboardGadgetConfig(GadgetType.GALLERY_SPOTLIGHT, GadgetSize.WIDE),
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

        fun packIntoRows(gadgets: List<DashboardGadgetConfig>): List<List<DashboardGadgetConfig>> {
            val rows = ArrayList<List<DashboardGadgetConfig>>()
            var pendingCompact: DashboardGadgetConfig? = null
            for (g in gadgets) {
                if (g.size.colSpan == 1) {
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
