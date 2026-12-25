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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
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
import ir.jklqw.vaultsync.core.launcher.HuffmanSubtreeEngine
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
 * Stabilized k-ary (k=9) Huffman Subtree-as-Folder App Drawer:
 * - Root Level (Depth 0, 1 tap): High-probability apps elevated outside all folders as enlarged Hero tiles
 * - Level-1 Square 3×3 Folders: Each Huffman subtree is a square folder; high-probability apps inside
 *   auto-enlarge onto the folder's face for 1-tap direct launch; long-tail apps (> 9) nest into
 *   Level-2 Subtree Folders with breadcrumb drill-down.
 * - Spatial Stability: Uses Schmitt-trigger hysteresis (28% deadband) + sticky slot ordering (1.28x swap margin)
 *   so icons never jump around erratically.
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
    val huffmanPlan = remember(visibleBase, promotionAlgorithm, currentHour) {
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
                                    text = "E[taps] ${"%.2f".format(huffmanPlan.expectedTapCost)} • ${promotionAlgorithm.titleEn}",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 10.sp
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

                    // Level-1 Square 3×3 Huffman Subtree Folders (with 1-tap face Heroes + Level-2 nested Subtrees)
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

                    item(key = "huff_footer") {
                        Text(
                            text = "9-ary Huffman Subtree • E[taps]=${"%.2f".format(huffmanPlan.expectedTapCost)} • H=${"%.1f".format(huffmanPlan.shannonEntropyBits)}b • Hysteresis Active",
                            color = OneUiColors.TextSecondary.copy(alpha = 0.65f),
                            fontSize = 10.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 18.dp)
                        )
                    }
                }
            }
        }
    }

    // Recursive Subtree Drill-Down Dialog (supports Level-1 -> Level-2 nested Huffman subtrees!)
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
                        // Uniform 3×3 (9-slot) square grid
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
                        // 1 Enlarged 2×2 Direct-Launch Hero + 5 compact slots (4 + 5 = 9)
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
                        // 2–3 Enlarged Direct-Launch Heroes + Bottom-Right 2×2 Mini Cluster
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
            // Distinct visual mini-folder badge for nested Level-2 Huffman subtrees!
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
                    .then(if (directLaunch) Modifier.border(1.dp, accent.copy(alpha = 0.55f), shape) else Modifier)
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
    val allNodes = activeFolder.directLaunchHeroes + activeFolder.children

    Dialog(
        onDismissRequest = {
            if (navStack.size > 1) onNavigateToDepth(navStack.lastIndex - 1) else onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = Color(0xF513151C),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 32.dp)
                .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(30.dp))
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
                        // Breadcrumb path for nested Huffman subtrees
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
                        Text(activeFolder.subtitle, color = accent, fontSize = 11.sp)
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
                    modifier = Modifier.height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    allNodes.chunked(4).forEachIndexed { idx, rowNodes ->
                        item(key = "sub_row_${activeFolder.id}_$idx") {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                                iconSize = 40.dp,
                                                loadIcon = loadIcon,
                                                onClick = { onLaunchApp(node.app) },
                                                onLongClick = { onLongPressApp(node.app) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        is HuffmanTreeNode.SubtreeFolder -> {
                                            // Nested Level-2 Subtree Folder tile inside the dialog!
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .clickable { onDrillIntoSubtree(node) }
                                                    .padding(horizontal = 3.dp, vertical = 5.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(40.dp)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(accent.copy(alpha = 0.2f))
                                                        .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text("+${node.totalLeafCount}", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                }
                                                Text(
                                                    text = node.title,
                                                    color = OneUiColors.TextPrimary,
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center
                                                )
                                            }
                                        }
                                    }
                                }
                                repeat(4 - rowNodes.size) { Spacer(Modifier.weight(1f)) }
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
                    Text(initial, color = fallbackBg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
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
            fontSize = 10.sp,
            lineHeight = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}
