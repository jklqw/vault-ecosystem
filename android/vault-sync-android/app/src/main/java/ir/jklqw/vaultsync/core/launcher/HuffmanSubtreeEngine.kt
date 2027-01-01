package ir.jklqw.vaultsync.core.launcher

import java.util.PriorityQueue
import kotlin.math.ln
import kotlin.math.max

/**
 * Dynamic visual size tier for apps inside folders & subtrees:
 * - LARGE: high-probability / promoted direct-launch hero (enlarged Bento card inside folder & 2×2 on folder face)
 * - MEDIUM: active app with moderate probability / recent usage
 * - COMPACT: rare or untouched long-tail app (smaller compact icon to keep focus on frequent apps)
 */
enum class AppVisualScale {
    LARGE,
    MEDIUM,
    COMPACT
}

/**
 * Persisted stability state (Schmitt-trigger hysteresis + sticky slot order)
 * so the Huffman Subtree Launcher preserves spatial muscle memory and never jumps erratically.
 */
data class StableTreeMemory(
    val promotedRootKeys: Set<String> = emptySet(),
    val promotedFolderHeroKeys: Set<String> = emptySet(),
    val stickyFolderOrder: List<String> = emptyList(),
    val stickyAppOrder: List<String> = emptyList()
)

sealed class HuffmanTreeNode {
    abstract val id: String
    abstract val aggregateProbability: Float
    abstract val totalLeafCount: Int

    data class LeafApp(
        val app: LauncherAppEntry,
        val probability: Float,
        val shannonBits: Float,
        val tapCost: Int,
        val badgeText: String,
        val isPromotedDirect: Boolean,
        val visualScale: AppVisualScale = AppVisualScale.COMPACT
    ) : HuffmanTreeNode() {
        override val id: String get() = app.componentKey
        override val aggregateProbability: Float get() = probability
        override val totalLeafCount: Int get() = 1
    }

    data class SubtreeFolder(
        override val id: String,
        val title: String,
        val subtitle: String,
        val accentHex: Long,
        val depth: Int,
        override val aggregateProbability: Float,
        val directLaunchHeroes: List<LeafApp>,
        val children: List<HuffmanTreeNode>,
        override val totalLeafCount: Int
    ) : HuffmanTreeNode()
}

data class HuffmanSubtreePlan(
    val algorithm: AppPromotionAlgorithm,
    val rootDirectApps: List<HuffmanTreeNode.LeafApp>,
    val rootSubtrees: List<HuffmanTreeNode.SubtreeFolder>,
    val topScoredApps: List<ScoredLauncherApp>,
    val expectedTapCost: Float,
    val shannonEntropyBits: Float,
    val nextMemory: StableTreeMemory
)

/**
 * Advanced Stabilized k-ary (k = 9) Huffman Subtree-as-Folder Engine (0 network, 0 telemetry, JUnit testable):
 *
 * 1. **Information-Theoretic Objective:** Minimizes expected tap cost
 *    $E[\text{taps}] = \sum_i P(a_i) \cdot \min(\text{tapCost}(a_i))$ where:
 *      - Depth 0 (Root Hero outside folders) = 1 tap
 *      - Level-1 Direct-Launch Hero on a square folder's face = 1 tap
 *      - Level-1 regular app inside a folder = 2 taps
 *      - Level-2 nested Huffman subtree app (long tail) = 3 taps
 *
 * 2. **Dynamic Variable-Scale Folder Interior (`AppVisualScale`):**
 *    - Inside every folder, frequent/high-probability apps render LARGE (`52.dp` Bento cards),
 *      active apps render MEDIUM (`42.dp`), and rare/unused apps render COMPACT (`32.dp`).
 *    - On the closed 3×3 square folder face, promoted heroes expand into 2×2 or 2×2-macro direct-launch tiles.
 *
 * 3. **Schmitt-Trigger Hysteresis (Anti-Jitter) + Sticky Spatial Slot Ordering:**
 *    - 28% hysteresis deadband (`HYSTERESIS_DEMOTE_RATIO = 0.72f`) prevents flickering across tiers.
 *    - Incumbent folders/apps keep their slot unless a challenger exceeds `SWAP_MARGIN = 1.28x`.
 */
object HuffmanSubtreeEngine {

    const val FOLDER_BRANCHING_K = 9
    const val HYSTERESIS_DEMOTE_RATIO = 0.72f
    const val SWAP_MARGIN = 1.28f
    const val MAX_ROOT_HEROES = 4
    const val MAX_FOLDER_DIRECT_HEROES = 3

    fun buildPlan(
        apps: List<LauncherAppEntry>,
        algorithm: AppPromotionAlgorithm = AppPromotionAlgorithm.BAYESIAN_DECAY,
        previousMemory: StableTreeMemory = StableTreeMemory(),
        nowMs: Long = System.currentTimeMillis(),
        currentHourOfDay: Int = 12
    ): HuffmanSubtreePlan {
        if (apps.isEmpty()) {
            return HuffmanSubtreePlan(
                algorithm = algorithm,
                rootDirectApps = emptyList(),
                rootSubtrees = emptyList(),
                topScoredApps = emptyList(),
                expectedTapCost = 0f,
                shannonEntropyBits = 0f,
                nextMemory = previousMemory
            )
        }

        val scoredList = SmartAppOrganizer.scoreApps(apps, algorithm, nowMs, currentHourOfDay)
        val scoreMap = scoredList.associateBy { it.app.componentKey }
        val entropyBits = computeShannonEntropy(scoredList)

        // 1. Root Quick-Access Mirror with Schmitt-Trigger Hysteresis (Depth 0 = 1 tap)
        val uniformP = 1f / apps.size.coerceAtLeast(1).toFloat()
        val rootPromoteUp = max(0.08f, uniformP * 2.1f)
        val rootDemoteDown = rootPromoteUp * HYSTERESIS_DEMOTE_RATIO

        val rootCandidates = scoredList.filter { s ->
            val wasRoot = s.app.componentKey in previousMemory.promotedRootKeys
            if (wasRoot) {
                s.app.launchCount >= 1 && s.probability >= rootDemoteDown
            } else {
                s.app.launchCount >= 2 && s.probability >= rootPromoteUp
            }
        }

        val stableRootScored = stabilizeOrder(
            items = rootCandidates,
            previousOrder = previousMemory.stickyAppOrder,
            keyOf = { it.app.componentKey },
            probOf = { it.probability }
        ).take(MAX_ROOT_HEROES)

        val rootDirectApps = stableRootScored.map { s ->
            toLeaf(s, tapCost = 1, isPromotedDirect = true, scale = AppVisualScale.LARGE)
        }
        val rootKeys = rootDirectApps.map { it.app.componentKey }.toSet()

        // 2. Keep ALL apps inside their intuitive semantic folders (even if mirrored in Root bar)
        //    so every folder always visibly grows its best apps instead of looking empty/flat!
        val rawClusters = SmartAppOrganizer.buildEcosystemFolders(apps, scoreMap)
        val mergedClusters = mergeTinyOrphanClusters(rawClusters, scoreMap)

        // 3. Build each Level-1 Subtree Folder with:
        //    - Dynamic Variable-Scale sizing (LARGE / MEDIUM / COMPACT)
        //    - Hysteresis Direct-Launch Heroes (1-tap from outside the folder!)
        //    - Bottom-up 9-ary Huffman Sub-Folder nesting when a folder has > 9 apps
        val nextFolderHeroKeys = LinkedHashSet<String>()
        val level1Subtrees = mergedClusters.map { cluster ->
            buildLevel1SubtreeFolder(
                cluster = cluster,
                scoreMap = scoreMap,
                previousMemory = previousMemory,
                outHeroKeys = nextFolderHeroKeys
            )
        }

        // 4. Stabilize Level-1 Folder Ordering (sticky spatial positions with 1.28x swap margin)
        val stableFolders = stabilizeOrder(
            items = level1Subtrees,
            previousOrder = previousMemory.stickyFolderOrder,
            keyOf = { it.id },
            probOf = { it.aggregateProbability }
        )

        // 5. Compute exact Expected Tap Cost E[taps] = sum_i P_i * minTapCost(a_i)
        val minTapByKey = HashMap<String, Int>(apps.size)
        rootDirectApps.forEach { leaf -> minTapByKey[leaf.app.componentKey] = 1 }
        fun recordFolderTaps(folder: HuffmanTreeNode.SubtreeFolder) {
            folder.directLaunchHeroes.forEach { h ->
                val cur = minTapByKey[h.app.componentKey] ?: Int.MAX_VALUE
                if (h.tapCost < cur) minTapByKey[h.app.componentKey] = h.tapCost
            }
            folder.children.forEach { child ->
                when (child) {
                    is HuffmanTreeNode.LeafApp -> {
                        val cur = minTapByKey[child.app.componentKey] ?: Int.MAX_VALUE
                        if (child.tapCost < cur) minTapByKey[child.app.componentKey] = child.tapCost
                    }
                    is HuffmanTreeNode.SubtreeFolder -> recordFolderTaps(child)
                }
            }
        }
        stableFolders.forEach { recordFolderTaps(it) }

        var expectedTaps = 0.0
        scoredList.forEach { s ->
            val cost = minTapByKey[s.app.componentKey] ?: 2
            expectedTaps += s.probability * cost
        }

        val nextAppOrder = buildList {
            rootDirectApps.forEach { add(it.app.componentKey) }
            stableFolders.forEach { fld ->
                fld.directLaunchHeroes.forEach { add(it.app.componentKey) }
                collectLeafKeys(fld, this)
            }
        }.distinct()

        val nextMemory = StableTreeMemory(
            promotedRootKeys = rootKeys,
            promotedFolderHeroKeys = nextFolderHeroKeys,
            stickyFolderOrder = stableFolders.map { it.id },
            stickyAppOrder = nextAppOrder
        )

        return HuffmanSubtreePlan(
            algorithm = algorithm,
            rootDirectApps = rootDirectApps,
            rootSubtrees = stableFolders,
            topScoredApps = scoredList.take(8),
            expectedTapCost = expectedTaps.toFloat().coerceAtLeast(1f),
            shannonEntropyBits = entropyBits,
            nextMemory = nextMemory
        )
    }

    private fun buildLevel1SubtreeFolder(
        cluster: SmartAppFolder,
        scoreMap: Map<String, ScoredLauncherApp>,
        previousMemory: StableTreeMemory,
        outHeroKeys: MutableSet<String>
    ): HuffmanTreeNode.SubtreeFolder {
        val scoredCluster = cluster.apps.map { app ->
            scoreMap[app.componentKey] ?: ScoredLauncherApp(app, 0.001f, 0.001, "")
        }
        val clusterProbSum = scoredCluster.sumOf { it.probability.toDouble() }.toFloat().coerceAtLeast(1e-6f)
        val maxClusterProb = scoredCluster.maxOfOrNull { it.probability } ?: 0.001f

        // Hysteresis gate for promoting apps inside this folder to 1-tap Direct-Launch Heroes (LARGE)
        // Smoothly activates even when an app stands out after >= 1 launch in a multi-app folder!
        val condPromoteUp = max(0.18f, 1.30f / scoredCluster.size.coerceAtLeast(1).toFloat())
        val condDemoteDown = condPromoteUp * HYSTERESIS_DEMOTE_RATIO

        val heroCandidates = scoredCluster.filter { s ->
            val condP = s.probability / clusterProbSum
            val wasHero = s.app.componentKey in previousMemory.promotedFolderHeroKeys
            if (wasHero) {
                s.app.launchCount >= 1 && condP >= condDemoteDown
            } else {
                s.app.launchCount >= 1 && (condP >= condPromoteUp || (s.app.launchCount >= 2 && s.probability >= maxClusterProb * 0.65f))
            }
        }

        val stableHeroesScored = stabilizeOrder(
            items = heroCandidates,
            previousOrder = previousMemory.stickyAppOrder,
            keyOf = { it.app.componentKey },
            probOf = { it.probability }
        ).take(MAX_FOLDER_DIRECT_HEROES)

        val directHeroes = stableHeroesScored.map { s ->
            outHeroKeys.add(s.app.componentKey)
            toLeaf(s, tapCost = 1, isPromotedDirect = true, scale = AppVisualScale.LARGE)
        }
        val heroKeySet = directHeroes.map { it.app.componentKey }.toSet()

        val nonHeroScored = stabilizeOrder(
            items = scoredCluster.filterNot { it.app.componentKey in heroKeySet },
            previousOrder = previousMemory.stickyAppOrder,
            keyOf = { it.app.componentKey },
            probOf = { it.probability }
        )

        fun scaleForNonHero(s: ScoredLauncherApp): AppVisualScale = when {
            s.app.launchCount >= 1 -> AppVisualScale.MEDIUM
            else -> AppVisualScale.COMPACT
        }

        // Maximum direct slots available in this Level-1 folder before nesting Level-2 Huffman subtrees
        val maxDirectSlots = (FOLDER_BRANCHING_K - directHeroes.size).coerceAtLeast(4)
        val childrenNodes: List<HuffmanTreeNode> = if (nonHeroScored.size <= maxDirectSlots) {
            nonHeroScored.map { s ->
                toLeaf(s, tapCost = 2, isPromotedDirect = false, scale = scaleForNonHero(s))
            }
        } else {
            buildNestedHuffmanChildren(
                parentId = cluster.id,
                parentAccentHex = cluster.accentHex,
                scoredLeaves = nonHeroScored,
                targetBranchCount = maxDirectSlots,
                scaleResolver = ::scaleForNonHero
            )
        }

        val nestedSubfolderCount = childrenNodes.count { it is HuffmanTreeNode.SubtreeFolder }
        val subtitle = buildString {
            append("${cluster.apps.size} apps")
            if (directHeroes.isNotEmpty()) append(" • ${directHeroes.size} fast")
            if (nestedSubfolderCount > 0) append(" • ${nestedSubfolderCount} sub")
        }

        return HuffmanTreeNode.SubtreeFolder(
            id = cluster.id,
            title = cluster.title,
            subtitle = subtitle,
            accentHex = cluster.accentHex,
            depth = 1,
            aggregateProbability = clusterProbSum,
            directLaunchHeroes = directHeroes,
            children = childrenNodes,
            totalLeafCount = cluster.apps.size
        )
    }

    private fun buildNestedHuffmanChildren(
        parentId: String,
        parentAccentHex: Long,
        scoredLeaves: List<ScoredLauncherApp>,
        targetBranchCount: Int,
        scaleResolver: (ScoredLauncherApp) -> AppVisualScale
    ): List<HuffmanTreeNode> {
        data class QueueEntry(val node: HuffmanTreeNode, val orderId: Int)

        val pq = PriorityQueue<QueueEntry>(
            compareBy<QueueEntry> { it.node.aggregateProbability }.thenBy { it.orderId }
        )
        var seq = 0
        scoredLeaves.forEach { s ->
            pq.add(QueueEntry(toLeaf(s, tapCost = 2, isPromotedDirect = false, scale = scaleResolver(s)), seq++))
        }

        var subIdx = 1
        while (pq.size > targetBranchCount) {
            val excess = pq.size - targetBranchCount
            val takeCount = (excess + 1).coerceIn(2, FOLDER_BRANCHING_K).coerceAtMost(pq.size)
            val merged = ArrayList<HuffmanTreeNode>(takeCount)
            repeat(takeCount) { merged.add(pq.poll()!!.node) }

            val adjustedChildren = merged.map { child ->
                when (child) {
                    is HuffmanTreeNode.LeafApp -> child.copy(tapCost = 3, visualScale = AppVisualScale.COMPACT)
                    is HuffmanTreeNode.SubtreeFolder -> child
                }
            }.sortedByDescending { it.aggregateProbability }

            val sumProb = adjustedChildren.sumOf { it.aggregateProbability.toDouble() }.toFloat()
            val leafTotal = adjustedChildren.sumOf { it.totalLeafCount }
            val subFolder = HuffmanTreeNode.SubtreeFolder(
                id = "${parentId}_sub_$subIdx",
                title = "Subtree #$subIdx",
                subtitle = "$leafTotal apps • L2",
                accentHex = parentAccentHex,
                depth = 2,
                aggregateProbability = sumProb,
                directLaunchHeroes = emptyList(),
                children = adjustedChildren,
                totalLeafCount = leafTotal
            )
            subIdx += 1
            pq.add(QueueEntry(subFolder, seq++))
        }

        return pq.map { it.node }.sortedWith(
            compareBy<HuffmanTreeNode> { it is HuffmanTreeNode.SubtreeFolder }
                .thenByDescending { it.aggregateProbability }
        )
    }

    private fun mergeTinyOrphanClusters(
        clusters: List<SmartAppFolder>,
        scoreMap: Map<String, ScoredLauncherApp>
    ): List<SmartAppFolder> {
        if (clusters.size <= 6) return clusters
        val kept = mutableListOf<SmartAppFolder>()
        val orphanApps = mutableListOf<LauncherAppEntry>()
        for (c in clusters) {
            if (c.apps.size == 1 && c.folderProbability < 0.03f) {
                orphanApps.addAll(c.apps)
            } else {
                kept.add(c)
            }
        }
        if (orphanApps.size >= 2) {
            val prob = orphanApps.sumOf { (scoreMap[it.componentKey]?.probability ?: 0f).toDouble() }.toFloat()
            kept.add(
                SmartAppFolder(
                    id = "huff_misc",
                    title = "Utilities & More",
                    subtitle = "${orphanApps.size} apps",
                    accentHex = 0xFF6366F1L,
                    apps = orphanApps.sortedBy { it.label.lowercase() },
                    folderProbability = prob
                )
            )
        } else if (orphanApps.size == 1) {
            val single = clusters.first { it.apps.firstOrNull()?.componentKey == orphanApps.first().componentKey }
            kept.add(single)
        }
        return kept
    }

    /**
     * Spatial Stability Filter (Sticky Slot Ordering):
     * Preserves [previousOrder] for incumbents unless a challenger's probability beats the
     * incumbent by at least [SWAP_MARGIN] (1.28×). Prevents visual jumping on every single tap!
     */
    fun <T> stabilizeOrder(
        items: List<T>,
        previousOrder: List<String>,
        keyOf: (T) -> String,
        probOf: (T) -> Float
    ): List<T> {
        if (items.size <= 1) return items
        if (previousOrder.isEmpty()) {
            return items.sortedByDescending(probOf)
        }
        val prevRank = HashMap<String, Int>(previousOrder.size)
        previousOrder.forEachIndexed { idx, k -> prevRank[k] = idx }

        val result = items.sortedWith(
            compareBy<T> { prevRank[keyOf(it)] ?: Int.MAX_VALUE }
                .thenByDescending(probOf)
        ).toMutableList()

        var changed = true
        var guard = 0
        while (changed && guard < result.size * 2) {
            changed = false
            guard += 1
            for (i in 1 until result.size) {
                val incumbent = result[i - 1]
                val challenger = result[i]
                val pInc = probOf(incumbent)
                val pChal = probOf(challenger)
                if (pChal > max(0.015f, pInc * SWAP_MARGIN)) {
                    result[i - 1] = challenger
                    result[i] = incumbent
                    changed = true
                }
            }
        }
        return result
    }

    /**
     * Pure Kotlin visual scale resolver for user-created Home App Folders (JUnit testable).
     */
    fun resolveScaleForUsage(launchCount: Int, maxFolderLaunches: Int): AppVisualScale = when {
        launchCount >= 1 && maxFolderLaunches > 0 && launchCount >= max(1, (maxFolderLaunches * 0.55f).toInt()) -> AppVisualScale.LARGE
        launchCount >= 1 -> AppVisualScale.MEDIUM
        else -> AppVisualScale.COMPACT
    }

    private fun toLeaf(
        scored: ScoredLauncherApp,
        tapCost: Int,
        isPromotedDirect: Boolean,
        scale: AppVisualScale
    ): HuffmanTreeNode.LeafApp {
        val p = scored.probability.coerceAtLeast(1e-5f)
        val bits = (-ln(p.toDouble()) / ln(2.0)).toFloat().coerceIn(0.5f, 12f)
        return HuffmanTreeNode.LeafApp(
            app = scored.app,
            probability = scored.probability,
            shannonBits = bits,
            tapCost = tapCost,
            badgeText = scored.badgeText,
            isPromotedDirect = isPromotedDirect,
            visualScale = scale
        )
    }

    private fun computeShannonEntropy(scored: List<ScoredLauncherApp>): Float {
        var h = 0.0
        val ln2 = ln(2.0)
        for (s in scored) {
            val p = s.probability.toDouble()
            if (p > 1e-6) {
                h -= p * (ln(p) / ln2)
            }
        }
        return h.toFloat().coerceAtLeast(0f)
    }

    private fun collectLeafKeys(folder: HuffmanTreeNode.SubtreeFolder, out: MutableList<String>) {
        folder.children.forEach { c ->
            when (c) {
                is HuffmanTreeNode.LeafApp -> out.add(c.app.componentKey)
                is HuffmanTreeNode.SubtreeFolder -> collectLeafKeys(c, out)
            }
        }
    }
}
