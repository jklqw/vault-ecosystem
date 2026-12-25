package ir.jklqw.vaultsync.core.launcher

import java.util.PriorityQueue

enum class AppDrawerViewMode(val label: String) {
    ECOSYSTEMS("Brands"),
    HUFFMAN("Huffman"),
    ALPHABET_26("26 A–Z"),
    GRID("Grid");

    companion object {
        fun fromStored(raw: String?): AppDrawerViewMode =
            runCatching { valueOf(raw ?: "ECOSYSTEMS") }.getOrDefault(ECOSYSTEMS)
    }
}

data class SmartAppFolder(
    val id: String,
    val title: String,
    val subtitle: String,
    val accentHex: Long,
    val apps: List<LauncherAppEntry>
)

data class HuffmanCodedApp(
    val app: LauncherAppEntry,
    val bitCode: String,
    val weight: Int
)

data class HuffmanDrawerLayout(
    val topTier: List<HuffmanCodedApp>,
    val midTier: List<HuffmanCodedApp>,
    val buckets: List<SmartAppFolder>,
    val avgCodeLength: Float
)

/**
 * 100% On-Device Next-Gen App Organization Engine (0 network, 0 telemetry, JUnit testable):
 * - Brand & Ecosystem Clusters (Google, Samsung, Meta, Microsoft, Telegram, Open Source, etc.)
 * - Real Huffman Prefix-Code Tree ranking apps by local usage frequency
 * - 26 A–Z Compact Folder Grid
 */

enum class AdaptiveFolderMode {
    /** 0 promoted apps yet: clean 3×3 square grid of 9 compact icons inside the folder. */
    UNIFORM_3X3,
    /** 1 heavily used app: 2×2 enlarged direct-launch hero + 5 compact slots around it (4+5 = 9 cells). */
    ONE_HERO_2X2,
    /** 2+ heavily used apps: up to 3 enlarged direct-launch hero icons + 2×2 mini cluster of remaining apps. */
    MULTI_HERO_SPLIT
}

data class AdaptiveFolderLayout(
    val mode: AdaptiveFolderMode,
    val promotedHeroes: List<LauncherAppEntry>,
    val secondaryApps: List<LauncherAppEntry>,
    val overflowCount: Int
)

object SmartAppOrganizer {

    private data class BrandSpec(
        val id: String,
        val title: String,
        val accentHex: Long,
        val prefixes: List<String>
    )

    private val majorBrands = listOf(
        BrandSpec("google", "Google", 0xFF4285F4L, listOf("com.google.", "com.android.chrome", "com.android.vending")),
        BrandSpec("samsung", "Samsung", 0xFF1428A0L, listOf("com.samsung.", "com.sec.")),
        BrandSpec("meta", "Meta", 0xFF0668E1L, listOf("com.whatsapp", "com.instagram.", "com.facebook.", "com.oculus.")),
        BrandSpec("microsoft", "Microsoft", 0xFF00A4EFL, listOf("com.microsoft.", "com.linkedin.", "com.skype.", "com.github.")),
        BrandSpec("messaging", "Messaging", 0xFF26A5E4L, listOf("org.telegram.", "org.thoughtcrime.", "com.discord", "com.viber.", "com.slack", "com.bale.", "ir.eitaa.")),
        BrandSpec("oss_dev", "Open Source & Dev", 0xFF10B981L, listOf("org.fossify.", "org.mozilla.", "com.termux", "org.fdroid.", "io.github.", "com.brave.", "org.videolan.", "net.osmand")),
        BrandSpec("media_stream", "Media & Music", 0xFFEC407AL, listOf("com.spotify.", "com.netflix.", "com.soundcloud.", "com.amazon.avod", "com.apple.android.music")),
        BrandSpec("system_core", "Android System", 0xFF64748BL, listOf("com.android.", "android."))
    )

    fun detectBrandLabel(packageName: String): String {
        val pkg = packageName.lowercase()
        majorBrands.firstOrNull { spec ->
            spec.prefixes.any { pkg.startsWith(it) }
        }?.let { return it.title }
        return ""
    }

    fun buildEcosystemFolders(apps: List<LauncherAppEntry>): List<SmartAppFolder> {
        val buckets = LinkedHashMap<String, MutableList<LauncherAppEntry>>()
        val metaInfo = LinkedHashMap<String, Pair<String, Long>>()

        for (app in apps) {
            val pkg = app.packageName.lowercase()
            val matchedBrand = majorBrands.firstOrNull { spec ->
                spec.prefixes.any { pkg.startsWith(it) }
            }
            if (matchedBrand != null) {
                buckets.getOrPut(matchedBrand.id) { mutableListOf() }.add(app)
                metaInfo[matchedBrand.id] = matchedBrand.title to matchedBrand.accentHex
            } else {
                val catKey = "cat_${app.category.name.lowercase()}"
                val catColor = when (app.category) {
                    AppCategory.SOCIAL -> 0xFF3B82F6L
                    AppCategory.MEDIA -> 0xFFA855F7L
                    AppCategory.WORK -> 0xFF0EA5E9L
                    AppCategory.GAMES -> 0xFFF59E0BL
                    AppCategory.SYSTEM -> 0xFF64748BL
                    else -> 0xFF6366F1L
                }
                buckets.getOrPut(catKey) { mutableListOf() }.add(app)
                metaInfo[catKey] = app.category.label to catColor
            }
        }

        return buckets.entries
            .map { (id, list) ->
                val sorted = list.sortedWith(
                    compareByDescending<LauncherAppEntry> { it.launchCount }
                        .thenBy { it.label.lowercase() }
                )
                val (title, color) = metaInfo[id] ?: (id to 0xFF6366F1L)
                SmartAppFolder(
                    id = id,
                    title = title,
                    subtitle = "${sorted.size} apps",
                    accentHex = color,
                    apps = sorted
                )
            }
            .sortedWith(compareByDescending<SmartAppFolder> { it.apps.size }.thenBy { it.title })
    }

    /**
     * Builds a real binary Huffman prefix-code tree over installed apps using local launch weights.
     * Frequent apps receive minimal bit depth (top thumb-reach hero tier), while rarely used apps
     * are folded into prefix-coded long-tail buckets.
     */
    fun buildHuffmanLayout(apps: List<LauncherAppEntry>): HuffmanDrawerLayout {
        if (apps.isEmpty()) {
            return HuffmanDrawerLayout(emptyList(), emptyList(), emptyList(), 0f)
        }
        if (apps.size == 1) {
            val single = HuffmanCodedApp(apps[0], "0", apps[0].launchCount + 1)
            return HuffmanDrawerLayout(listOf(single), emptyList(), emptyList(), 1f)
        }

        class Node(
            val weight: Int,
            val app: LauncherAppEntry? = null,
            val left: Node? = null,
            val right: Node? = null,
            val orderId: Int
        )

        val pq = PriorityQueue<Node>(compareBy<Node> { it.weight }.thenBy { it.orderId })
        var nextId = 0
        val sortedByFreq = apps.sortedWith(
            compareByDescending<LauncherAppEntry> { it.launchCount }
                .thenByDescending { it.lastLaunchedMs }
                .thenBy { it.label.lowercase() }
        )

        // Exponentially boost active apps so Huffman codes clearly separate frequent vs long-tail
        sortedByFreq.forEach { app ->
            val w = 1 + (app.launchCount * 4)
            pq.add(Node(weight = w, app = app, orderId = nextId++))
        }

        while (pq.size > 1) {
            val a = pq.poll()!!
            val b = pq.poll()!!
            pq.add(Node(weight = a.weight + b.weight, left = a, right = b, orderId = nextId++))
        }

        val root = pq.poll()!!
        val coded = ArrayList<HuffmanCodedApp>(apps.size)
        fun traverse(node: Node, prefix: String) {
            if (node.app != null) {
                coded.add(HuffmanCodedApp(node.app, prefix.ifEmpty { "0" }, node.weight))
            } else {
                node.left?.let { traverse(it, prefix + "0") }
                node.right?.let { traverse(it, prefix + "1") }
            }
        }
        traverse(root, "")

        val ordered = coded.sortedWith(
            compareBy<HuffmanCodedApp> { it.bitCode.length }
                .thenByDescending { it.weight }
                .thenBy { it.app.label.lowercase() }
        )

        val totalWeight = ordered.sumOf { it.weight }.coerceAtLeast(1)
        val avgLen = ordered.sumOf { it.bitCode.length * it.weight }.toFloat() / totalWeight.toFloat()

        val topTier = ordered.take(4)
        val midTier = ordered.drop(4).take(8)
        val tail = ordered.drop(12)

        val buckets = if (tail.isEmpty()) {
            emptyList()
        } else {
            val palette = listOf(0xFF6366F1L, 0xFF06B6D4L, 0xFFA855F7L, 0xFF10B981L, 0xFFF59E0BL, 0xFFEC407AL)
            tail.groupBy { item ->
                val pfx = item.bitCode.take(3).padEnd(3, '0')
                pfx
            }.entries
                .sortedBy { it.key }
                .mapIndexed { idx, (prefix, group) ->
                    val minD = group.minOf { it.bitCode.length }
                    val maxD = group.maxOf { it.bitCode.length }
                    SmartAppFolder(
                        id = "huff_$prefix",
                        title = "Node $prefix*",
                        subtitle = "${group.size} apps • ${minD}–${maxD}b",
                        accentHex = palette[idx % palette.size],
                        apps = group.map { it.app }
                    )
                }
        }

        return HuffmanDrawerLayout(
            topTier = topTier,
            midTier = midTier,
            buckets = buckets,
            avgCodeLength = avgLen
        )
    }

    /**
     * Groups all apps into compact A–Z (+ #) folder tiles (up to 27 folders).
     */
    fun buildAlphabetFolders(apps: List<LauncherAppEntry>): List<SmartAppFolder> {
        val grouped = LauncherAppsLogic.groupAlphabetically(apps)
        val palette = listOf(
            0xFF4F8CFFL, 0xFF34C759L, 0xFFA855F7L, 0xFFF59E0BL,
            0xFF06B6D4L, 0xFFEC407AL, 0xFF6366F1L, 0xFF10B981L
        )
        return grouped.entries.mapIndexed { idx, (letter, list) ->
            SmartAppFolder(
                id = "az_$letter",
                title = letter,
                subtitle = "${list.size}",
                accentHex = palette[idx % palette.size],
                apps = list
            )
        }
    }

    /**
     * Usage-driven adaptive folder layout inside a strict square (`aspectRatio(1f)`):
     * - Unused folder (`launchCount < minLaunchesToPromote`): 3×3 grid showing up to 9 compact icons.
     * - 1 frequently used app (`launchCount >= minLaunchesToPromote`): promotes it to a large 2×2
     *   direct-launch tile in the top-left of the 3×3 square, surrounded by 5 compact slots.
     * - 2+ frequently used apps: promotes up to 3 apps to large direct-launch tiles in a 2×2 macro
     *   square, with the 4th quadrant holding a 2×2 mini-grid of remaining apps to expand the folder.
     */
    fun computeAdaptiveFolderLayout(
        apps: List<LauncherAppEntry>,
        minLaunchesToPromote: Int = 2
    ): AdaptiveFolderLayout {
        if (apps.isEmpty()) {
            return AdaptiveFolderLayout(AdaptiveFolderMode.UNIFORM_3X3, emptyList(), emptyList(), 0)
        }
        val ranked = apps.sortedWith(
            compareByDescending<LauncherAppEntry> { it.launchCount }
                .thenByDescending { it.lastLaunchedMs }
                .thenBy { it.label.lowercase() }
        )
        val promoted = ranked.filter { it.launchCount >= minLaunchesToPromote }

        return when {
            promoted.isEmpty() -> {
                val visibleCap = if (ranked.size > 9) 8 else 9
                val visible = ranked.take(visibleCap)
                val overflow = (ranked.size - visible.size).coerceAtLeast(0)
                AdaptiveFolderLayout(
                    mode = AdaptiveFolderMode.UNIFORM_3X3,
                    promotedHeroes = emptyList(),
                    secondaryApps = visible,
                    overflowCount = overflow
                )
            }

            promoted.size == 1 -> {
                val hero = promoted.first()
                val rest = ranked.filterNot { it.componentKey == hero.componentKey }
                val miniCap = if (rest.size > 5) 4 else 5
                val mini = rest.take(miniCap)
                val overflow = (rest.size - mini.size).coerceAtLeast(0)
                AdaptiveFolderLayout(
                    mode = AdaptiveFolderMode.ONE_HERO_2X2,
                    promotedHeroes = listOf(hero),
                    secondaryApps = mini,
                    overflowCount = overflow
                )
            }

            else -> {
                val heroes = promoted.take(3)
                val heroKeys = heroes.map { it.componentKey }.toSet()
                val rest = ranked.filterNot { it.componentKey in heroKeys }
                val miniCap = if (rest.size > 4) 3 else 4
                val mini = rest.take(miniCap)
                val overflow = (rest.size - mini.size).coerceAtLeast(0)
                AdaptiveFolderLayout(
                    mode = AdaptiveFolderMode.MULTI_HERO_SPLIT,
                    promotedHeroes = heroes,
                    secondaryApps = mini,
                    overflowCount = overflow
                )
            }
        }
    }
}
