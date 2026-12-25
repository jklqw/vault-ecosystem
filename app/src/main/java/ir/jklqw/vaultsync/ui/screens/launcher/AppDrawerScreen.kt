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
import ir.jklqw.vaultsync.core.launcher.AdaptiveFolderMode
import ir.jklqw.vaultsync.core.launcher.AppPromotionAlgorithm
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherAppsLogic
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyLogic
import ir.jklqw.vaultsync.core.launcher.LauncherShortcutEntry
import ir.jklqw.vaultsync.core.launcher.PackageNotificationBadge
import ir.jklqw.vaultsync.core.launcher.ScoredLauncherApp
import ir.jklqw.vaultsync.core.launcher.SmartAppFolder
import ir.jklqw.vaultsync.core.launcher.SmartAppOrganizer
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
 * Single Unified Probabilistic Smart App Drawer (No mode-switcher clutter):
 * - Automatically groups all apps into sleek Square 9-Slot (3×3) Smart Folders
 * - Uses the user-selected probabilistic ranking algorithm (`Bayesian Decay`, `Circadian Bayes`,
 *   `Huffman Entropy`, or `Frecency + UCB1`) to:
 *     1) Elevate heavily used apps ABOVE the folders as enlarged 1-tap hero tiles
 *     2) Enlarge standout apps INSIDE each square folder for direct 1-tap launch
 *     3) Bubble the most probable folders to the top automatically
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
    var expandedSmartFolder by remember { mutableStateOf<SmartAppFolder?>(null) }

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
    val drawerPlan = remember(visibleBase, promotionAlgorithm, currentHour) {
        SmartAppOrganizer.buildUnifiedDrawerPlan(
            apps = visibleBase,
            algorithm = promotionAlgorithm,
            nowMs = System.currentTimeMillis(),
            currentHourOfDay = currentHour
        )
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
                // Clean Search or Hidden Vault Grid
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
                // UNIFIED PROBABILISTIC SMART FOLDERS VIEW
                // ====================================================================
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. Enlarged Hero Promoted Apps (Statistically high probability -> elevated & enlarged!)
                    if (drawerPlan.heroPromoted.isNotEmpty()) {
                        item(key = "hero_promo_hdr") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Top Predicted", color = OneUiColors.AccentPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                Text(promotionAlgorithm.titleEn, color = OneUiColors.TextSecondary, fontSize = 10.sp)
                            }
                        }
                        item(key = "hero_promo_row") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                drawerPlan.heroPromoted.forEach { scored ->
                                    PromotedHeroAppCard(
                                        scored = scored,
                                        iconShape = iconShape,
                                        firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                        isBypassed = scored.app.packageName in firewallBypassPackages,
                                        isAppLocked = scored.app.packageName in privacyConfig.lockedPackages,
                                        notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[scored.app.packageName]?.count ?: 0 else 0,
                                        loadIcon = loadIcon,
                                        onClick = { onLaunchApp(scored.app) },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            contextTarget = scored.app
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat((4 - drawerPlan.heroPromoted.size).coerceAtLeast(0)) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    // 2. Rising / Secondary Direct-Access Strip (compact 36.dp icons outside folders)
                    if (drawerPlan.risingPromoted.isNotEmpty()) {
                        item(key = "rising_promo_bar") {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = OneUiColors.CardSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(20.dp))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    drawerPlan.risingPromoted.forEach { scored ->
                                        AppIconTile(
                                            app = scored.app,
                                            firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                            isBypassed = scored.app.packageName in firewallBypassPackages,
                                            isAppLocked = scored.app.packageName in privacyConfig.lockedPackages,
                                            notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[scored.app.packageName]?.count ?: 0 else 0,
                                            iconShape = iconShape,
                                            iconSize = 36.dp,
                                            loadIcon = loadIcon,
                                            onClick = { onLaunchApp(scored.app) },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                contextTarget = scored.app
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat((5 - drawerPlan.risingPromoted.size).coerceAtLeast(0)) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    // 3. Unified 2-Column Adaptive Square 9-Slot (3×3) Smart Folders
                    drawerPlan.folders.chunked(2).forEachIndexed { idx, rowFolders ->
                        item(key = "smart_fld_row_$idx") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                rowFolders.forEach { folder ->
                                    AdaptiveSquareFolderCard(
                                        folder = folder,
                                        scoresByKey = drawerPlan.scoresByKey,
                                        iconShape = iconShape,
                                        loadIcon = loadIcon,
                                        onLaunchApp = onLaunchApp,
                                        onLongPressApp = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            contextTarget = it
                                        },
                                        onExpandFolder = { expandedSmartFolder = folder },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (rowFolders.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }

                    // Subtle Algorithm Footer (zero clutter at top)
                    item(key = "algo_footer") {
                        Text(
                            text = "Adaptive Engine: ${promotionAlgorithm.titleEn} (${promotionAlgorithm.formulaTag}) • Change in Settings",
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

    expandedSmartFolder?.let { folder ->
        SmartFolderExpandDialog(
            folder = folder,
            iconShape = iconShape,
            firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
            firewallBypassPackages = firewallBypassPackages,
            lockedPackages = privacyConfig.lockedPackages,
            notificationBadges = notificationBadges,
            showNotificationDots = privacyConfig.showNotificationDots,
            loadIcon = loadIcon,
            onDismiss = { expandedSmartFolder = null },
            onLaunchApp = { app ->
                expandedSmartFolder = null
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
            onToggleDock = {
                onToggleDockApp(target.packageName)
            },
            onToggleHide = {
                contextTarget = null
                onToggleHideApp(target.packageName)
            },
            onToggleLock = {
                onToggleLockApp(target.packageName)
            },
            onToggleFirewall = {
                onToggleFirewallBypass(target.packageName)
            },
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

/**
 * Enlarged Promoted Hero Card displayed above Smart Folders when an app's predicted probability
 * crosses the active algorithm's threshold.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PromotedHeroAppCard(
    scored: ScoredLauncherApp,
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
    val accent = remember(scored.app.label) { appFallbackColor(scored.app.label) }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = OneUiColors.CardSurface,
        modifier = modifier
            .border(1.dp, OneUiColors.AccentPrimary.copy(alpha = 0.42f), RoundedCornerShape(22.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.14f), Color.Transparent)
                    )
                )
                .padding(top = 6.dp, bottom = 5.dp, start = 4.dp, end = 4.dp)
        ) {
            if (scored.badgeText.isNotEmpty()) {
                Text(
                    text = scored.badgeText,
                    color = OneUiColors.AccentPrimary,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 4.dp)
                )
            }
            AppIconTile(
                app = scored.app,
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
 * Adaptive Square (`aspectRatio(1f)`) 9-Slot Folder Card powered by the active probability algorithm.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AdaptiveSquareFolderCard(
    folder: SmartAppFolder,
    scoresByKey: Map<String, ScoredLauncherApp>,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onLongPressApp: (LauncherAppEntry) -> Unit,
    onExpandFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(folder.accentHex)
    val layout = remember(folder.apps, scoresByKey) {
        SmartAppOrganizer.computeAdaptiveFolderLayout(folder.apps, scoresByKey = scoresByKey)
    }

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
                        text = if (layout.promotedHeroes.isNotEmpty()) {
                            "${folder.subtitle} • ${layout.promotedHeroes.size} fast"
                        } else folder.subtitle,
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

            // Strict 1:1 Square App Container (`aspectRatio(1f)`)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.035f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(18.dp))
                    .padding(7.dp)
            ) {
                when (layout.mode) {
                    AdaptiveFolderMode.UNIFORM_3X3 -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(onClick = onExpandFolder),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            for (r in 0..2) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    for (c in 0..2) {
                                        val idx = r * 3 + c
                                        if (idx == 8 && layout.overflowCount > 0) {
                                            OverflowSquareTile(
                                                count = layout.overflowCount,
                                                accent = accent,
                                                onClick = onExpandFolder,
                                                modifier = Modifier.weight(1f).fillMaxHeight()
                                            )
                                        } else {
                                            val app = layout.secondaryApps.getOrNull(idx)
                                            SquareAppGlyphSlot(
                                                app = app,
                                                iconShape = iconShape,
                                                loadIcon = loadIcon,
                                                directLaunch = false,
                                                accent = accent,
                                                onClick = onExpandFolder,
                                                onLongClick = { if (app != null) onLongPressApp(app) },
                                                modifier = Modifier.weight(1f).fillMaxHeight()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    AdaptiveFolderMode.ONE_HERO_2X2 -> {
                        val hero = layout.promotedHeroes.first()
                        val minis = layout.secondaryApps
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().weight(2f),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                SquareAppGlyphSlot(
                                    app = hero,
                                    iconShape = iconShape,
                                    loadIcon = loadIcon,
                                    directLaunch = true,
                                    accent = accent,
                                    onClick = { onLaunchApp(hero) },
                                    onLongClick = { onLongPressApp(hero) },
                                    modifier = Modifier.weight(2f).fillMaxHeight()
                                )
                                Column(
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    for (i in 0..1) {
                                        val m = minis.getOrNull(i)
                                        SquareAppGlyphSlot(
                                            app = m,
                                            iconShape = iconShape,
                                            loadIcon = loadIcon,
                                            directLaunch = false,
                                            accent = accent,
                                            onClick = onExpandFolder,
                                            onLongClick = { if (m != null) onLongPressApp(m) },
                                            modifier = Modifier.fillMaxWidth().weight(1f)
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                for (i in 2..4) {
                                    if (i == 4 && layout.overflowCount > 0) {
                                        OverflowSquareTile(
                                            count = layout.overflowCount,
                                            accent = accent,
                                            onClick = onExpandFolder,
                                            modifier = Modifier.weight(1f).fillMaxHeight()
                                        )
                                    } else {
                                        val m = minis.getOrNull(i)
                                        SquareAppGlyphSlot(
                                            app = m,
                                            iconShape = iconShape,
                                            loadIcon = loadIcon,
                                            directLaunch = false,
                                            accent = accent,
                                            onClick = onExpandFolder,
                                            onLongClick = { if (m != null) onLongPressApp(m) },
                                            modifier = Modifier.weight(1f).fillMaxHeight()
                                        )
                                    }
                                }
                            }
                        }
                    }

                    AdaptiveFolderMode.MULTI_HERO_SPLIT -> {
                        val h0 = layout.promotedHeroes.getOrNull(0)
                        val h1 = layout.promotedHeroes.getOrNull(1)
                        val h2 = layout.promotedHeroes.getOrNull(2)
                        val minis = layout.secondaryApps

                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SquareAppGlyphSlot(
                                    app = h0,
                                    iconShape = iconShape,
                                    loadIcon = loadIcon,
                                    directLaunch = true,
                                    accent = accent,
                                    onClick = { if (h0 != null) onLaunchApp(h0) else onExpandFolder() },
                                    onLongClick = { if (h0 != null) onLongPressApp(h0) },
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                )
                                SquareAppGlyphSlot(
                                    app = h1,
                                    iconShape = iconShape,
                                    loadIcon = loadIcon,
                                    directLaunch = true,
                                    accent = accent,
                                    onClick = { if (h1 != null) onLaunchApp(h1) else onExpandFolder() },
                                    onLongClick = { if (h1 != null) onLongPressApp(h1) },
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (h2 != null) {
                                    SquareAppGlyphSlot(
                                        app = h2,
                                        iconShape = iconShape,
                                        loadIcon = loadIcon,
                                        directLaunch = true,
                                        accent = accent,
                                        onClick = { onLaunchApp(h2) },
                                        onLongClick = { onLongPressApp(h2) },
                                        modifier = Modifier.weight(1f).fillMaxHeight()
                                    )
                                } else {
                                    val third = minis.firstOrNull()
                                    SquareAppGlyphSlot(
                                        app = third,
                                        iconShape = iconShape,
                                        loadIcon = loadIcon,
                                        directLaunch = false,
                                        accent = accent,
                                        onClick = onExpandFolder,
                                        onLongClick = { if (third != null) onLongPressApp(third) },
                                        modifier = Modifier.weight(1f).fillMaxHeight()
                                    )
                                }

                                val clusterList = if (h2 != null) minis else minis.drop(1)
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
                                                    val idx = r * 2 + c
                                                    if (idx == 3 && layout.overflowCount > 0) {
                                                        Box(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .fillMaxHeight()
                                                                .clip(RoundedCornerShape(5.dp))
                                                                .background(accent.copy(alpha = 0.24f)),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Text("+${layout.overflowCount}", color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                                        }
                                                    } else {
                                                        val m = clusterList.getOrNull(idx)
                                                        SquareAppGlyphSlot(
                                                            app = m,
                                                            iconShape = iconShape,
                                                            loadIcon = loadIcon,
                                                            directLaunch = false,
                                                            accent = accent,
                                                            onClick = onExpandFolder,
                                                            onLongClick = { if (m != null) onLongPressApp(m) },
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SquareAppGlyphSlot(
    app: LauncherAppEntry?,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    directLaunch: Boolean,
    accent: Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (app == null) {
        Spacer(modifier = modifier)
        return
    }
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
            .then(
                if (directLaunch) Modifier.border(1.dp, accent.copy(alpha = 0.55f), shape) else Modifier
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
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

@Composable
private fun OverflowSquareTile(
    count: Int,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(accent.copy(alpha = 0.18f))
            .border(0.8.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text("+$count", color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun SmartFolderExpandDialog(
    folder: SmartAppFolder,
    iconShape: LauncherIconShape,
    firewallRunning: Boolean,
    firewallBypassPackages: Set<String>,
    lockedPackages: Set<String>,
    notificationBadges: Map<String, PackageNotificationBadge>,
    showNotificationDots: Boolean,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onDismiss: () -> Unit,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onLongPressApp: (LauncherAppEntry) -> Unit
) {
    val accent = Color(folder.accentHex)
    Dialog(
        onDismissRequest = onDismiss,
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
                    Column {
                        Text(folder.title, color = OneUiColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("${folder.apps.size} apps • High-probability apps auto-promote", color = accent, fontSize = 11.sp)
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
                    folder.apps.chunked(4).forEachIndexed { idx, rowApps ->
                        item(key = "sf_row_$idx") {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                rowApps.forEach { app ->
                                    AppIconTile(
                                        app = app,
                                        firewallRunning = firewallRunning,
                                        isBypassed = app.packageName in firewallBypassPackages,
                                        isAppLocked = app.packageName in lockedPackages,
                                        notificationCount = if (showNotificationDots) notificationBadges[app.packageName]?.count ?: 0 else 0,
                                        iconShape = iconShape,
                                        iconSize = 40.dp,
                                        loadIcon = loadIcon,
                                        onClick = { onLaunchApp(app) },
                                        onLongClick = { onLongPressApp(app) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(4 - rowApps.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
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
