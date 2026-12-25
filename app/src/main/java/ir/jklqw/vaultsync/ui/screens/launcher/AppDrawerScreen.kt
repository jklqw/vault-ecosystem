package ir.jklqw.vaultsync.ui.screens.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.launcher.AppPromotionAlgorithm
import ir.jklqw.vaultsync.core.launcher.AppVisualScale
import ir.jklqw.vaultsync.core.launcher.HuffmanSubtreeEngine
import ir.jklqw.vaultsync.core.launcher.HuffmanSubtreePlan
import ir.jklqw.vaultsync.core.launcher.HuffmanTreeNode
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherAppsLogic
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyLogic
import ir.jklqw.vaultsync.core.launcher.LauncherShortcutEntry
import ir.jklqw.vaultsync.core.launcher.PackageNotificationBadge
import ir.jklqw.vaultsync.core.launcher.StableTreeMemory
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt

private val AppFallbackPalette = listOf(
    Color(0xFF4F8CFF),
    Color(0xFF34C759),
    Color(0xFFE37400),
    Color(0xFFA855F7),
    Color(0xFF00ACC1),
    Color(0xFFEC407A),
    Color(0xFF6366F1)
)

internal fun appFallbackColor(label: String): Color =
    AppFallbackPalette[abs(label.hashCode()) % AppFallbackPalette.size]

/**
 * Stabilized k-ary (k=9) Huffman Subtree-as-Folder App Drawer with Variable-Scale Folder Interiors:
 * - Root Level (Depth 0, 1 tap): High-probability apps mirrored outside folders as enlarged Hero tiles
 * - Closed Square 3×3 Folders: High-probability apps grow into 2×2 or 2×2-macro 1-tap direct-launch tiles on the folder face
 * - Opened Folder Interior (`HuffmanSubtreeDialog`): Apps dynamically scale across 3 visual tiers
 *   (LARGE 52.dp Bento Hero Cards → MEDIUM 42.dp Active Grid → COMPACT 32.dp Rare Grid + Nested L2 Subtrees)
 * - Live Huffman Tree Inspector Sheet: tap the footer pill to inspect live probabilities, switch algorithms, or reset stability memory
 */
@Composable
fun AppDrawerScreen(
    apps: List<LauncherAppEntry>,
    columns: Int,
    pinnedKeys: Set<String>,
    isVaultLocked: Boolean,
    privacyConfig: LauncherPrivacyConfig,
    notificationBadges: Map<String, PackageNotificationBadge>,
    iconShape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
    promotionAlgorithm: AppPromotionAlgorithm = AppPromotionAlgorithm.BAYESIAN_DECAY,
    treeStabilityMemory: StableTreeMemory = StableTreeMemory(),
    onUpdateStabilityMemory: (StableTreeMemory) -> Unit = {},
    onChangePromotionAlgorithm: (AppPromotionAlgorithm) -> Unit = {},
    onResetTreeMemory: () -> Unit = {},
    firewallRunning: Boolean,
    firewallBypassPackages: Set<String>,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    loadShortcuts: (LauncherAppEntry) -> List<LauncherShortcutEntry>,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onLaunchShortcut: (LauncherShortcutEntry) -> Unit,
    onPinToHome: (LauncherAppEntry) -> Unit,
    onToggleDockApp: (packageName: String) -> Unit = {},
    dockAppPackages: List<String> = emptyList(),
    onToggleHideApp: (packageName: String) -> Unit,
    onToggleLockApp: (packageName: String) -> Unit,
    onToggleFirewallBypass: (packageName: String) -> Unit,
    onOpenAppInfo: (LauncherAppEntry) -> Unit,
    onUninstallApp: (LauncherAppEntry) -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)

    val haptic = LocalHapticFeedback.current
    var query by remember { mutableStateOf("") }
    var showHiddenVaultTab by remember { mutableStateOf(false) }
    var contextTarget by remember { mutableStateOf<LauncherAppEntry?>(null) }
    var folderNavStack by remember { mutableStateOf<List<HuffmanTreeNode.SubtreeFolder>>(emptyList()) }
    var showInspectorSheet by remember { mutableStateOf(false) }

    LaunchedEffect(isVaultLocked) {
        if (isVaultLocked) showHiddenVaultTab = false
    }

    val safeCols = columns.coerceIn(4, 5)
    val hiddenList = remember(apps, privacyConfig) {
        LauncherPrivacyLogic.hiddenApps(apps, privacyConfig)
    }
    val visibleBase = remember(apps, query, privacyConfig.hiddenPackages, showHiddenVaultTab, isVaultLocked) {
        if (!isVaultLocked && showHiddenVaultTab) {
            val q = query.trim()
            if (q.isEmpty()) hiddenList
            else hiddenList.filter { it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
        } else {
            LauncherAppsLogic.filterApps(apps, query, hiddenPackages = privacyConfig.hiddenPackages)
        }
    }

    val currentHour = remember { LocalTime.now().hour }
    val huffmanPlan = remember(visibleBase, promotionAlgorithm, currentHour, treeStabilityMemory) {
        HuffmanSubtreeEngine.buildPlan(
            apps = visibleBase,
            algorithm = promotionAlgorithm,
            previousMemory = treeStabilityMemory,
            nowMs = System.currentTimeMillis(),
            currentHourOfDay = currentHour
        )
    }

    LaunchedEffect(huffmanPlan.nextMemory) {
        if (query.isBlank() && !showHiddenVaultTab) {
            onUpdateStabilityMemory(huffmanPlan.nextMemory)
        }
    }

    val showFlatResults = query.isNotBlank() || showHiddenVaultTab

    Surface(
        color = OneUiColors.OledBlack.copy(alpha = 0.97f),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Minimal Search Pill + Hidden Vault Chip + Close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(OneUiColors.CardSurface)
                        .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(22.dp))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = if (showHiddenVaultTab) "Search hidden apps..." else "Search ${visibleBase.size} apps...",
                                color = OneUiColors.TextSecondary,
                                fontSize = 13.5.sp
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 14.sp),
                            cursorBrush = SolidColor(OneUiColors.AccentPrimary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    visibleBase.firstOrNull()?.let { top ->
                                        onLaunchApp(top)
                                        onClose()
                                    }
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (query.isNotEmpty()) {
                        Text(
                            text = "✕",
                            color = OneUiColors.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.clickable { query = "" }.padding(4.dp)
                        )
                    }
                }

                if (!isVaultLocked && hiddenList.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .height(42.dp)
                            .clip(RoundedCornerShape(21.dp))
                            .background(if (showHiddenVaultTab) OneUiColors.AiAccent else OneUiColors.CardSurface)
                            .border(1.dp, if (showHiddenVaultTab) OneUiColors.AiAccent else OneUiColors.IslandBorder, RoundedCornerShape(21.dp))
                            .clickable { showHiddenVaultTab = !showHiddenVaultTab }
                            .padding(horizontal = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (showHiddenVaultTab) "All" else "Vault (${hiddenList.size})",
                            color = if (showHiddenVaultTab) Color.White else OneUiColors.AiAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(OneUiColors.CardSurface)
                        .border(1.dp, OneUiColors.IslandBorder, CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Text("↓", color = OneUiColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (showFlatResults) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (visibleBase.isEmpty()) {
                        item {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 56.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("No matching apps", color = OneUiColors.TextPrimary, fontSize = 15.5.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(4.dp))
                                Text("Try another app name or package.", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                            }
                        }
                    } else {
                        item {
                            Text(
                                text = if (showHiddenVaultTab) "Hidden in Vault (${visibleBase.size})" else "Matches (${visibleBase.size})",
                                color = if (showHiddenVaultTab) OneUiColors.AiAccent else OneUiColors.TextSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                        visibleBase.chunked(safeCols).forEachIndexed { rIdx, rowApps ->
                            item(key = "flat_$rIdx") {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    rowApps.forEach { app ->
                                        AppIconTile(
                                            app = app,
                                            firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                            isBypassed = app.packageName in firewallBypassPackages,
                                            isAppLocked = app.packageName in privacyConfig.lockedPackages,
                                            notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[app.packageName]?.count ?: 0 else 0,
                                            iconShape = iconShape,
                                            iconSize = 42.dp,
                                            loadIcon = loadIcon,
                                            onClick = { onLaunchApp(app) },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                contextTarget = app
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(safeCols - rowApps.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            } else {
                // ====================================================================
                // STABILIZED k-ary (k=9) HUFFMAN SUBTREE-AS-FOLDER VIEW
                // ====================================================================
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Depth 0: Root Direct-Launch Heroes (1-tap outside all folders)
                    if (huffmanPlan.rootDirectApps.isNotEmpty()) {
                        item(key = "huff_root_hdr") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Root • 1-Tap Access", color = OneUiColors.AccentPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "E[taps] ${"%.2f".format(huffmanPlan.expectedTapCost)} • ${promotionAlgorithm.titleEn} ›",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 10.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showInspectorSheet = true }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                        }
                        item(key = "huff_root_row") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                huffmanPlan.rootDirectApps.forEach { leaf ->
                                    PromotedRootHeroCard(
                                        leaf = leaf,
                                        iconShape = iconShape,
                                        firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                        isBypassed = leaf.app.packageName in firewallBypassPackages,
                                        isAppLocked = leaf.app.packageName in privacyConfig.lockedPackages,
                                        notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[leaf.app.packageName]?.count ?: 0 else 0,
                                        loadIcon = loadIcon,
                                        onClick = { onLaunchApp(leaf.app) },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            contextTarget = leaf.app
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat((4 - huffmanPlan.rootDirectApps.size).coerceAtLeast(0)) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    // Level-1 Square 3×3 Huffman Subtree Folders (with 1-tap face Heroes + Variable-Scale Interiors)
                    huffmanPlan.rootSubtrees.chunked(2).forEachIndexed { idx, rowFolders ->
                        item(key = "huff_fld_row_$idx") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                rowFolders.forEach { subtree ->
                                    HuffmanSubtreeFolderCard(
                                        folder = subtree,
                                        iconShape = iconShape,
                                        loadIcon = loadIcon,
                                        onLaunchApp = onLaunchApp,
                                        onLongPressApp = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            contextTarget = it
                                        },
                                        onExpandFolder = { folderNavStack = listOf(subtree) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (rowFolders.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }

                    // Interactive Huffman Tree Telemetry & Live Algorithm Switcher Pill
                    item(key = "huff_footer") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = OneUiColors.CardSurface,
                                modifier = Modifier
                                    .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(16.dp))
                                    .clickable { showInspectorSheet = true }
                            ) {
                                Text(
                                    text = "9-ary Huffman • E[taps]=${"%.2f".format(huffmanPlan.expectedTapCost)} • H=${"%.1f".format(huffmanPlan.shannonEntropyBits)}b • Inspect ›",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Live Huffman Tree Inspector & 4-Algorithm Switcher Sheet
    if (showInspectorSheet) {
        HuffmanInspectorSheet(
            plan = huffmanPlan,
            onSelectAlgorithm = { algo ->
                onChangePromotionAlgorithm(algo)
            },
            onResetMemory = {
                onResetTreeMemory()
                showInspectorSheet = false
            },
            onDismiss = { showInspectorSheet = false }
        )
    }

    // Variable-Scale Recursive Subtree Drill-Down Dialog
    if (folderNavStack.isNotEmpty()) {
        HuffmanSubtreeDialog(
            navStack = folderNavStack,
            iconShape = iconShape,
            firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
            firewallBypassPackages = firewallBypassPackages,
            lockedPackages = privacyConfig.lockedPackages,
            notificationBadges = notificationBadges,
            showNotificationDots = privacyConfig.showNotificationDots,
            loadIcon = loadIcon,
            onNavigateToDepth = { depthIdx -> folderNavStack = folderNavStack.take(depthIdx + 1) },
            onDrillIntoSubtree = { childSub -> folderNavStack = folderNavStack + childSub },
            onDismiss = { folderNavStack = emptyList() },
            onLaunchApp = { app ->
                folderNavStack = emptyList()
                onLaunchApp(app)
            },
            onLongPressApp = { app ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                contextTarget = app
            }
        )
    }

    contextTarget?.let { target ->
        ModernAppActionSheet(
            app = target,
            iconShape = iconShape,
            isPinnedToHome = target.componentKey in pinnedKeys,
            isInHybridDock = target.packageName in dockAppPackages,
            isHidden = target.packageName in privacyConfig.hiddenPackages,
            isAppLocked = target.packageName in privacyConfig.lockedPackages,
            isVaultLocked = isVaultLocked,
            isBypassedFirewall = target.packageName in firewallBypassPackages,
            notificationBadge = notificationBadges[target.packageName],
            loadIcon = loadIcon,
            loadShortcuts = loadShortcuts,
            onDismiss = { contextTarget = null },
            onLaunch = {
                contextTarget = null
                onLaunchApp(target)
            },
            onLaunchShortcut = { sc ->
                contextTarget = null
                onLaunchShortcut(sc)
            },
            onPinToHome = {
                contextTarget = null
                onPinToHome(target)
            },
            onToggleDock = { onToggleDockApp(target.packageName) },
            onToggleHide = {
                contextTarget = null
                onToggleHideApp(target.packageName)
            },
            onToggleLock = { onToggleLockApp(target.packageName) },
            onToggleFirewall = { onToggleFirewallBypass(target.packageName) },
            onAppInfo = {
                contextTarget = null
                onOpenAppInfo(target)
            },
            onPrimaryRemove = {
                contextTarget = null
                onUninstallApp(target)
            }
        )
    }
}

@Composable
private fun HuffmanInspectorSheet(
    plan: HuffmanSubtreePlan,
    onSelectAlgorithm: (AppPromotionAlgorithm) -> Unit,
    onResetMemory: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = Color(0xF711131A),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 28.dp)
                .border(1.dp, OneUiColors.AccentPrimary.copy(alpha = 0.45f), RoundedCornerShape(30.dp))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Huffman Adaptive Engine", color = OneUiColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "E[taps]=${"%.2f".format(plan.expectedTapCost)} • Entropy=${"%.2f".format(plan.shannonEntropyBits)}b • Hysteresis 28%",
                            color = OneUiColors.AccentPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(OneUiColors.CardElevated)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                    }
                }

                // Live Top-6 Probability Distribution Bars
                val topActive = plan.topScoredApps.filter { it.app.launchCount > 0 }.take(5)
                if (topActive.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(OneUiColors.CardSurface)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Live Next-Launch Probabilities P(a)", color = OneUiColors.TextSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                        val maxP = topActive.maxOfOrNull { it.probability }?.coerceAtLeast(0.05f) ?: 1f
                        topActive.forEach { s ->
                            val pct = (s.probability * 100f).roundToInt()
                            val barFrac = (s.probability / maxP).coerceIn(0.08f, 1f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = s.app.label,
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(86.dp)
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(7.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(OneUiColors.CardElevated)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(barFrac)
                                            .height(7.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(OneUiColors.AccentPrimary)
                                    )
                                }
                                Text(
                                    text = if (s.badgeText.isNotEmpty()) s.badgeText else "${pct}%",
                                    color = OneUiColors.CallOutgoingGreen,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.width(34.dp),
                                    textAlign = TextAlign.End
                                )
                            }
                        }
                    }
                }

                // Instant 4-Algorithm Switcher
                Text("انتخاب الگوریتم احتمال (زنده):", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppPromotionAlgorithm.entries.forEach { algo ->
                        val active = plan.algorithm == algo
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) OneUiColors.AccentPrimary.copy(alpha = 0.2f) else OneUiColors.CardSurface)
                                .border(
                                    width = if (active) 1.2.dp else 0.8.dp,
                                    color = if (active) OneUiColors.AccentPrimary else OneUiColors.Hairline,
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable { onSelectAlgorithm(algo) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(algo.titleFa, color = OneUiColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(algo.formulaTag, color = if (active) OneUiColors.AccentPrimary else OneUiColors.TextSecondary, fontSize = 9.5.sp)
                            }
                            if (active) {
                                Text("Active", color = OneUiColors.CallOutgoingGreen, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = onResetMemory, shape = RoundedCornerShape(14.dp)) {
                        Text("Reset Sticky Order", fontSize = 11.5.sp)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PromotedRootHeroCard(
    leaf: HuffmanTreeNode.LeafApp,
    iconShape: LauncherIconShape,
    firewallRunning: Boolean,
    isBypassed: Boolean,
    isAppLocked: Boolean,
    notificationCount: Int,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = remember(leaf.app.label) { appFallbackColor(leaf.app.label) }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = OneUiColors.CardSurface,
        modifier = modifier
            .border(1.dp, OneUiColors.AccentPrimary.copy(alpha = 0.44f), RoundedCornerShape(22.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.14f), Color.Transparent)))
                .padding(top = 6.dp, bottom = 5.dp, start = 4.dp, end = 4.dp)
        ) {
            if (leaf.badgeText.isNotEmpty()) {
                Text(
                    text = leaf.badgeText,
                    color = OneUiColors.AccentPrimary,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 4.dp)
                )
            }
            AppIconTile(
                app = leaf.app,
                firewallRunning = firewallRunning,
                isBypassed = isBypassed,
                isAppLocked = isAppLocked,
                notificationCount = notificationCount,
                iconShape = iconShape,
                iconSize = 48.dp,
                loadIcon = loadIcon,
                onClick = onClick,
                onLongClick = onLongClick,
                modifier = Modifier.align(Alignment.Center).padding(top = 6.dp)
            )
        }
    }
}

/**
 * Square (`aspectRatio(1f)`) 3×3 Huffman Subtree Folder Card:
 * - 0 direct heroes -> 3×3 uniform grid of up to 9 children (leaves + nested L2 subtree badges)
 * - 1 direct hero -> Top-Left 2×2 enlarged 1-tap direct-launch tile + 5 compact slots around it
 * - 2–3 direct heroes -> 2×2 macro square with enlarged 1-tap tiles + bottom-right 2×2 mini cluster
 */
@Composable
private fun HuffmanSubtreeFolderCard(
    folder: HuffmanTreeNode.SubtreeFolder,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onLongPressApp: (LauncherAppEntry) -> Unit,
    onExpandFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(folder.accentHex)
    val heroes = folder.directLaunchHeroes
    val children = folder.children

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = OneUiColors.CardSurface,
        modifier = modifier
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(24.dp))
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpandFolder)
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = folder.title,
                        color = OneUiColors.TextPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = folder.subtitle,
                        color = accent,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("›", color = accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Strict 1:1 Square Container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.035f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(18.dp))
                    .padding(7.dp)
            ) {
                when {
                    heroes.isEmpty() -> {
                        Column(
                            modifier = Modifier.fillMaxSize().clickable(onClick = onExpandFolder),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            for (r in 0..2) {
                                Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    for (c in 0..2) {
                                        val node = children.getOrNull(r * 3 + c)
                                        SubtreeSlotTile(
                                            node = node,
                                            iconShape = iconShape,
                                            loadIcon = loadIcon,
                                            directLaunch = false,
                                            accent = accent,
                                            onLaunchApp = onLaunchApp,
                                            onLongPressApp = onLongPressApp,
                                            onExpandFolder = onExpandFolder,
                                            modifier = Modifier.weight(1f).fillMaxHeight()
                                        )
                                    }
                                }
                            }
                        }
                    }

                    heroes.size == 1 -> {
                        val hero = heroes.first()
                        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(modifier = Modifier.fillMaxWidth().weight(2f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                SubtreeSlotTile(
                                    node = hero,
                                    iconShape = iconShape,
                                    loadIcon = loadIcon,
                                    directLaunch = true,
                                    accent = accent,
                                    onLaunchApp = onLaunchApp,
                                    onLongPressApp = onLongPressApp,
                                    onExpandFolder = onExpandFolder,
                                    modifier = Modifier.weight(2f).fillMaxHeight()
                                )
                                Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    for (i in 0..1) {
                                        SubtreeSlotTile(
                                            node = children.getOrNull(i),
                                            iconShape = iconShape,
                                            loadIcon = loadIcon,
                                            directLaunch = false,
                                            accent = accent,
                                            onLaunchApp = onLaunchApp,
                                            onLongPressApp = onLongPressApp,
                                            onExpandFolder = onExpandFolder,
                                            modifier = Modifier.fillMaxWidth().weight(1f)
                                        )
                                    }
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                for (i in 2..4) {
                                    SubtreeSlotTile(
                                        node = children.getOrNull(i),
                                        iconShape = iconShape,
                                        loadIcon = loadIcon,
                                        directLaunch = false,
                                        accent = accent,
                                        onLaunchApp = onLaunchApp,
                                        onLongPressApp = onLongPressApp,
                                        onExpandFolder = onExpandFolder,
                                        modifier = Modifier.weight(1f).fillMaxHeight()
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        val h0 = heroes.getOrNull(0)
                        val h1 = heroes.getOrNull(1)
                        val h2 = heroes.getOrNull(2)
                        val clusterNodes = if (h2 != null) children else children.drop(1)

                        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SubtreeSlotTile(h0, iconShape, loadIcon, true, accent, onLaunchApp, onLongPressApp, onExpandFolder, Modifier.weight(1f).fillMaxHeight())
                                SubtreeSlotTile(h1, iconShape, loadIcon, true, accent, onLaunchApp, onLongPressApp, onExpandFolder, Modifier.weight(1f).fillMaxHeight())
                            }
                            Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SubtreeSlotTile(
                                    node = h2 ?: children.firstOrNull(),
                                    iconShape = iconShape,
                                    loadIcon = loadIcon,
                                    directLaunch = h2 != null,
                                    accent = accent,
                                    onLaunchApp = onLaunchApp,
                                    onLongPressApp = onLongPressApp,
                                    onExpandFolder = onExpandFolder,
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White.copy(alpha = 0.05f))
                                        .border(0.8.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                                        .clickable(onClick = onExpandFolder)
                                        .padding(4.dp)
                                ) {
                                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        for (r in 0..1) {
                                            Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                                for (c in 0..1) {
                                                    SubtreeSlotTile(
                                                        node = clusterNodes.getOrNull(r * 2 + c),
                                                        iconShape = iconShape,
                                                        loadIcon = loadIcon,
                                                        directLaunch = false,
                                                        accent = accent,
                                                        onLaunchApp = onLaunchApp,
                                                        onLongPressApp = onLongPressApp,
                                                        onExpandFolder = onExpandFolder,
                                                        modifier = Modifier.weight(1f).fillMaxHeight()
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SubtreeSlotTile(
    node: HuffmanTreeNode?,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    directLaunch: Boolean,
    accent: Color,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onLongPressApp: (LauncherAppEntry) -> Unit,
    onExpandFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (node) {
        null -> Spacer(modifier = modifier)

        is HuffmanTreeNode.SubtreeFolder -> {
            Box(
                modifier = modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.18f))
                    .border(0.9.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
                    .clickable(onClick = onExpandFolder),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "+${node.totalLeafCount}",
                    color = accent,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }

        is HuffmanTreeNode.LeafApp -> {
            val app = node.app
            val shape = remember(iconShape, directLaunch) {
                if (directLaunch) iconShape.toComposeShape() else RoundedCornerShape(9.dp)
            }
            val bmp by produceState<ImageBitmap?>(null, app.componentKey) {
                value = withContext(Dispatchers.IO) { loadIcon(app) }
            }
            Box(
                modifier = modifier
                    .clip(shape)
                    .background(appFallbackColor(app.label).copy(alpha = if (directLaunch) 0.22f else 0.16f))
                    .then(if (directLaunch) Modifier.border(1.dp, accent.copy(alpha = 0.62f), shape) else Modifier)
                    .combinedClickable(
                        onClick = { if (directLaunch) onLaunchApp(app) else onExpandFolder() },
                        onLongClick = { onLongPressApp(app) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp!!,
                        contentDescription = app.label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(shape)
                    )
                } else {
                    Text(
                        text = app.label.take(1).uppercase(),
                        color = OneUiColors.TextPrimary,
                        fontSize = if (directLaunch) 16.sp else 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

/**
 * Dynamic Variable-Scale Bento Opened Folder Dialog:
 * - LARGE tier (Frequent / Promoted Heroes): 2-column enlarged glassmorphic Bento cards (`52.dp` icon + label + prob/usage pill)
 * - MEDIUM tier (Active apps): 3-column medium tiles (`42.dp` icon)
 * - COMPACT tier (Rare apps + Nested L2 Subtrees): Dense 5-column small tiles (`32.dp` icon) so big apps truly pop!
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HuffmanSubtreeDialog(
    navStack: List<HuffmanTreeNode.SubtreeFolder>,
    iconShape: LauncherIconShape,
    firewallRunning: Boolean,
    firewallBypassPackages: Set<String>,
    lockedPackages: Set<String>,
    notificationBadges: Map<String, PackageNotificationBadge>,
    showNotificationDots: Boolean,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onNavigateToDepth: (Int) -> Unit,
    onDrillIntoSubtree: (HuffmanTreeNode.SubtreeFolder) -> Unit,
    onDismiss: () -> Unit,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onLongPressApp: (LauncherAppEntry) -> Unit
) {
    val activeFolder = navStack.last()
    val accent = Color(activeFolder.accentHex)

    val allLeafNodes = (activeFolder.directLaunchHeroes + activeFolder.children.filterIsInstance<HuffmanTreeNode.LeafApp>())
    val nestedSubtrees = activeFolder.children.filterIsInstance<HuffmanTreeNode.SubtreeFolder>()

    val largeLeaves = allLeafNodes.filter { it.visualScale == AppVisualScale.LARGE }
    val mediumLeaves = allLeafNodes.filter { it.visualScale == AppVisualScale.MEDIUM }
    val compactLeaves = allLeafNodes.filter { it.visualScale == AppVisualScale.COMPACT }

    Dialog(
        onDismissRequest = {
            if (navStack.size > 1) onNavigateToDepth(navStack.lastIndex - 1) else onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = Color(0xF511131A),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 28.dp)
                .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(30.dp))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            navStack.forEachIndexed { idx, crumb ->
                                val isLast = idx == navStack.lastIndex
                                Text(
                                    text = crumb.title,
                                    color = if (isLast) OneUiColors.TextPrimary else accent,
                                    fontSize = if (isLast) 18.sp else 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable(enabled = !isLast) { onNavigateToDepth(idx) }
                                )
                                if (!isLast) Text("›", color = OneUiColors.TextSecondary, fontSize = 14.sp)
                            }
                        }
                        Text(
                            text = if (largeLeaves.isNotEmpty()) "${activeFolder.subtitle} • Adaptive scale active" else activeFolder.subtitle,
                            color = accent,
                            fontSize = 10.5.sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(OneUiColors.CardElevated)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                    }
                }
                HorizontalDivider(color = OneUiColors.Hairline)

                LazyColumn(
                    modifier = Modifier.height(370.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // TIER 1: LARGE ENLARGED HERO BENTO CARDS (2 columns, 52.dp icons!)
                    if (largeLeaves.isNotEmpty()) {
                        item(key = "tier_large_hdr") {
                            Text("Frequent • Enlarged", color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 2.dp))
                        }
                        largeLeaves.chunked(2).forEachIndexed { idx, pair ->
                            item(key = "lg_row_${activeFolder.id}_$idx") {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    pair.forEach { leaf ->
                                        val shape = remember(iconShape) { iconShape.toComposeShape() }
                                        val bmp by produceState<ImageBitmap?>(null, leaf.app.componentKey) {
                                            value = withContext(Dispatchers.IO) { loadIcon(leaf.app) }
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(20.dp),
                                            color = accent.copy(alpha = 0.13f),
                                            modifier = Modifier
                                                .weight(1f)
                                                .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                                                .combinedClickable(
                                                    onClick = { onLaunchApp(leaf.app) },
                                                    onLongClick = { onLongPressApp(leaf.app) }
                                                )
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(52.dp)
                                                        .clip(shape)
                                                        .background(appFallbackColor(leaf.app.label).copy(alpha = 0.25f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (bmp != null) {
                                                        Image(bmp!!, leaf.app.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(shape))
                                                    } else {
                                                        Text(leaf.app.label.take(1).uppercase(), color = OneUiColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        text = leaf.app.label,
                                                        color = OneUiColors.TextPrimary,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = if (leaf.badgeText.isNotEmpty()) "${leaf.badgeText} • ${leaf.app.launchCount}×" else "${leaf.app.launchCount}×",
                                                        color = accent,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    // TIER 2: MEDIUM ACTIVE APPS (3 columns, 42.dp icons)
                    if (mediumLeaves.isNotEmpty()) {
                        if (largeLeaves.isNotEmpty()) {
                            item(key = "tier_med_hdr") {
                                Text("Active", color = OneUiColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 2.dp))
                            }
                        }
                        mediumLeaves.chunked(3).forEachIndexed { idx, row ->
                            item(key = "md_row_${activeFolder.id}_$idx") {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    row.forEach { leaf ->
                                        AppIconTile(
                                            app = leaf.app,
                                            firewallRunning = firewallRunning,
                                            isBypassed = leaf.app.packageName in firewallBypassPackages,
                                            isAppLocked = leaf.app.packageName in lockedPackages,
                                            notificationCount = if (showNotificationDots) notificationBadges[leaf.app.packageName]?.count ?: 0 else 0,
                                            iconShape = iconShape,
                                            iconSize = 42.dp,
                                            loadIcon = loadIcon,
                                            onClick = { onLaunchApp(leaf.app) },
                                            onLongClick = { onLongPressApp(leaf.app) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }

                    // TIER 3: COMPACT RARE APPS + NESTED L2 HUFFMAN SUBTREES (5 columns, 32.dp icons!)
                    val compactTailNodes: List<HuffmanTreeNode> = compactLeaves + nestedSubtrees
                    if (compactTailNodes.isNotEmpty()) {
                        if (largeLeaves.isNotEmpty() || mediumLeaves.isNotEmpty()) {
                            item(key = "tier_cmp_hdr") {
                                Text("More & Subtrees", color = OneUiColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 2.dp))
                            }
                        }
                        val tailCols = if (largeLeaves.isNotEmpty() || mediumLeaves.isNotEmpty()) 5 else 4
                        val tailIconDp = if (largeLeaves.isNotEmpty() || mediumLeaves.isNotEmpty()) 32.dp else 38.dp
                        compactTailNodes.chunked(tailCols).forEachIndexed { idx, rowNodes ->
                            item(key = "sm_row_${activeFolder.id}_$idx") {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    rowNodes.forEach { node ->
                                        when (node) {
                                            is HuffmanTreeNode.LeafApp -> {
                                                AppIconTile(
                                                    app = node.app,
                                                    firewallRunning = firewallRunning,
                                                    isBypassed = node.app.packageName in firewallBypassPackages,
                                                    isAppLocked = node.app.packageName in lockedPackages,
                                                    notificationCount = if (showNotificationDots) notificationBadges[node.app.packageName]?.count ?: 0 else 0,
                                                    iconShape = iconShape,
                                                    iconSize = tailIconDp,
                                                    loadIcon = loadIcon,
                                                    onClick = { onLaunchApp(node.app) },
                                                    onLongClick = { onLongPressApp(node.app) },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            is HuffmanTreeNode.SubtreeFolder -> {
                                                Column(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .clickable { onDrillIntoSubtree(node) }
                                                        .padding(horizontal = 2.dp, vertical = 5.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(tailIconDp)
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .background(accent.copy(alpha = 0.2f))
                                                            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(10.dp)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text("+${node.totalLeafCount}", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                    Text(
                                                        text = node.title,
                                                        color = OneUiColors.TextPrimary,
                                                        fontSize = 9.5.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        textAlign = TextAlign.Center
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    repeat(tailCols - rowNodes.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (navStack.size > 1) {
                        TextButton(onClick = { onNavigateToDepth(navStack.lastIndex - 1) }) { Text("← Back") }
                    } else {
                        Spacer(Modifier.size(1.dp))
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppIconTile(
    app: LauncherAppEntry,
    firewallRunning: Boolean,
    isBypassed: Boolean,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    isAppLocked: Boolean = false,
    notificationCount: Int = 0,
    iconShape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
    iconSize: Dp = 42.dp,
    modifier: Modifier = Modifier
) {
    val iconBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = app.componentKey) {
        value = withContext(Dispatchers.IO) { loadIcon(app) }
    }
    val fallbackBg = remember(app.label) { appFallbackColor(app.label) }
    val shape = remember(iconShape) { iconShape.toComposeShape() }
    val initial = remember(app.label) { app.label.trim().firstOrNull()?.uppercase() ?: "?" }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 3.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(modifier = Modifier.size(iconSize)) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap!!,
                    contentDescription = app.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(shape)
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().clip(shape).background(fallbackBg.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(initial, color = fallbackBg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (notificationCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .clip(CircleShape)
                        .background(Color(0xFFEF4444))
                        .border(1.dp, Color.Black, CircleShape)
                        .padding(horizontal = 4.dp, vertical = 0.5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (notificationCount > 9) "9+" else notificationCount.toString(),
                        color = Color.White,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (isAppLocked) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1E1B4B))
                        .border(1.dp, Color(0xFF818CF8), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("L", color = Color(0xFFC7D2FE), fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (app.isWorkProfile) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF0F172A))
                        .border(1.dp, OneUiColors.SimBlue, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("W", color = OneUiColors.SimBlue, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (firewallRunning) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (isBypassed) OneUiColors.CallOutgoingGreen else OneUiColors.CallMissedRed)
                        .border(1.dp, Color.Black, CircleShape)
                )
            }
        }

        Text(
            text = app.label,
            color = OneUiColors.TextPrimary,
            fontSize = if (iconSize <= 34.dp) 9.sp else 10.sp,
            lineHeight = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}
