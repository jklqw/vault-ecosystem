package ir.jklqw.vaultsync.ui.screens.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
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
import ir.jklqw.vaultsync.core.launcher.AppCategory
import ir.jklqw.vaultsync.core.launcher.AppCategoryEngine
import ir.jklqw.vaultsync.core.launcher.AppDrawerViewMode
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherAppsLogic
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyLogic
import ir.jklqw.vaultsync.core.launcher.LauncherShortcutEntry
import ir.jklqw.vaultsync.core.launcher.PackageNotificationBadge
import ir.jklqw.vaultsync.core.launcher.SmartAppFolder
import ir.jklqw.vaultsync.core.launcher.SmartAppOrganizer
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
 * Next-Gen VaultSync App Drawer with Smaller Crisp Icons & Adaptive Square 9-Slot (3×3) Smart Folders:
 * 1. `Brands` (Ecosystem Folders with square 3×3 9-slot containers that dynamically enlarge frequently used apps into 1-tap direct-launch tiles + Quick Access bar outside folders)
 * 2. `Huffman` (Frequency-coded prefix tree with compact icons + square 3×3 prefix buckets)
 * 3. `26 A–Z` (Compact 3-column square 3×3 folder tiles for every letter A..Z)
 * 4. `Grid` (Compact 4/5-col grid + Smart Category filter pills + right-edge A–Z scrubber)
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
    drawerViewMode: AppDrawerViewMode = AppDrawerViewMode.ECOSYSTEMS,
    onChangeViewMode: (AppDrawerViewMode) -> Unit = {},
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

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var query by remember { mutableStateOf("") }
    var showHiddenVaultTab by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf(AppCategory.ALL) }
    var scrubbingLetter by remember { mutableStateOf<String?>(null) }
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

    val topFrequentOutside = remember(apps, privacyConfig.hiddenPackages) {
        LauncherAppsLogic.frequentApps(apps, hiddenPackages = privacyConfig.hiddenPackages, limit = 5)
    }
    val gridFiltered = remember(visibleBase, selectedCategory, showHiddenVaultTab) {
        if (showHiddenVaultTab) visibleBase else AppCategoryEngine.filterByCategory(visibleBase, selectedCategory)
    }
    val ecosystemFolders = remember(visibleBase) { SmartAppOrganizer.buildEcosystemFolders(visibleBase) }
    val huffmanLayout = remember(visibleBase) { SmartAppOrganizer.buildHuffmanLayout(visibleBase) }
    val azFolders = remember(visibleBase) { SmartAppOrganizer.buildAlphabetFolders(visibleBase) }

    val activeMode = if (query.isNotBlank() || showHiddenVaultTab) AppDrawerViewMode.GRID else drawerViewMode

    val grouped = remember(gridFiltered, query, showHiddenVaultTab) {
        if (query.isBlank() && !showHiddenVaultTab) LauncherAppsLogic.groupAlphabetically(gridFiltered)
        else if (showHiddenVaultTab) mapOf("Hidden in Vault (${gridFiltered.size})" to gridFiltered)
        else mapOf("Results (${gridFiltered.size})" to gridFiltered)
    }
    val letters = remember(grouped, activeMode, query, showHiddenVaultTab) {
        if (activeMode == AppDrawerViewMode.GRID && query.isBlank() && !showHiddenVaultTab) grouped.keys.toList() else emptyList()
    }
    val letterIndexMap = remember(grouped, letters) {
        val map = LinkedHashMap<String, Int>()
        var idx = 0
        grouped.forEach { (letter, list) ->
            map[letter] = idx
            idx += 1 + list.chunked(safeCols).size
        }
        map
    }

    Surface(
        color = OneUiColors.OledBlack.copy(alpha = 0.97f),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Search Pill + Hidden Vault Chip + Close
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

            // 4-Mode Modern View Switcher: Brands | Huffman | 26 A–Z | Grid
            if (!showHiddenVaultTab && query.isBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppDrawerViewMode.entries.forEach { mode ->
                        val active = drawerViewMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) OneUiColors.AccentPrimary else OneUiColors.CardSurface)
                                .border(1.dp, if (active) OneUiColors.AccentPrimary else OneUiColors.Hairline, RoundedCornerShape(14.dp))
                                .clickable { onChangeViewMode(mode) }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                color = if (active) Color.White else OneUiColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            // Smart Category Strip (only in Grid mode)
            if (activeMode == AppDrawerViewMode.GRID && !showHiddenVaultTab && query.isBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppCategory.entries.forEach { cat ->
                        val active = cat == selectedCategory
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) OneUiColors.AccentPrimary.copy(alpha = 0.24f) else OneUiColors.CardSurface)
                                .border(1.dp, if (active) OneUiColors.AccentPrimary else OneUiColors.Hairline, RoundedCornerShape(12.dp))
                                .clickable { selectedCategory = cat }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = cat.label,
                                color = if (active) OneUiColors.AccentPrimary else OneUiColors.TextSecondary,
                                fontSize = 10.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeMode) {
                    // ================================================================
                    // MODE 1: BRAND & ECOSYSTEM ADAPTIVE SQUARE 9-SLOT FOLDERS
                    // ================================================================
                    AppDrawerViewMode.ECOSYSTEMS -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Outside-folder Direct Quick Access strip for user's most-used apps
                            if (topFrequentOutside.isNotEmpty()) {
                                item(key = "quick_outside_hdr") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Quick Access", color = OneUiColors.CallOutgoingGreen, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                        Text("Direct outside folders", color = OneUiColors.TextSecondary, fontSize = 10.sp)
                                    }
                                }
                                item(key = "quick_outside_bar") {
                                    Surface(
                                        shape = RoundedCornerShape(22.dp),
                                        color = OneUiColors.CardSurface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(1.dp, OneUiColors.CallOutgoingGreen.copy(alpha = 0.25f), RoundedCornerShape(22.dp))
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceEvenly
                                        ) {
                                            topFrequentOutside.forEach { app ->
                                                AppIconTile(
                                                    app = app,
                                                    firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                                    isBypassed = app.packageName in firewallBypassPackages,
                                                    isAppLocked = app.packageName in privacyConfig.lockedPackages,
                                                    notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[app.packageName]?.count ?: 0 else 0,
                                                    iconShape = iconShape,
                                                    iconSize = 38.dp,
                                                    loadIcon = loadIcon,
                                                    onClick = { onLaunchApp(app) },
                                                    onLongClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextTarget = app
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            repeat((5 - topFrequentOutside.size).coerceAtLeast(0)) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }

                            ecosystemFolders.chunked(2).forEachIndexed { idx, rowFolders ->
                                item(key = "eco_row_$idx") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        rowFolders.forEach { folder ->
                                            AdaptiveSquareFolderCard(
                                                folder = folder,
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
                            item { Spacer(Modifier.height(18.dp)) }
                        }
                    }

                    // ================================================================
                    // MODE 2: HUFFMAN FREQUENCY PREFIX-CODE TREE
                    // ================================================================
                    AppDrawerViewMode.HUFFMAN -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = OneUiColors.CardSurface,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, OneUiColors.AccentPrimary.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Huffman Frequency Tree", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                            Text("Frequent apps = shortest codes & 1-tap root access", color = OneUiColors.TextSecondary, fontSize = 10.sp)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(OneUiColors.AccentPrimary.copy(alpha = 0.2f))
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = "Avg ${"%.1f".format(huffmanLayout.avgCodeLength)}b",
                                                color = OneUiColors.AccentPrimary,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }

                            if (huffmanLayout.topTier.isNotEmpty()) {
                                item {
                                    Text("Priority Codes (1-Tap Root)", color = OneUiColors.CallOutgoingGreen, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
                                }
                                item {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        huffmanLayout.topTier.forEach { item ->
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(18.dp))
                                                    .background(OneUiColors.CardSurface)
                                                    .border(1.dp, OneUiColors.CallOutgoingGreen.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                                                    .padding(vertical = 6.dp, horizontal = 3.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                Text(item.bitCode, color = OneUiColors.CallOutgoingGreen, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                                AppIconTile(
                                                    app = item.app,
                                                    firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                                    isBypassed = item.app.packageName in firewallBypassPackages,
                                                    isAppLocked = item.app.packageName in privacyConfig.lockedPackages,
                                                    notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[item.app.packageName]?.count ?: 0 else 0,
                                                    iconShape = iconShape,
                                                    iconSize = 40.dp,
                                                    loadIcon = loadIcon,
                                                    onClick = { onLaunchApp(item.app) },
                                                    onLongClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextTarget = item.app
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (huffmanLayout.midTier.isNotEmpty()) {
                                item {
                                    Text("Mid-Frequency Branch", color = OneUiColors.SimBlue, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
                                }
                                huffmanLayout.midTier.chunked(4).forEachIndexed { rIdx, rowList ->
                                    item(key = "hmid_$rIdx") {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            rowList.forEach { item ->
                                                Column(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(OneUiColors.CardSurface.copy(alpha = 0.7f))
                                                        .padding(vertical = 3.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally
                                                ) {
                                                    Text(item.bitCode, color = OneUiColors.SimBlue, fontSize = 8.sp, fontWeight = FontWeight.SemiBold)
                                                    AppIconTile(
                                                        app = item.app,
                                                        firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                                        isBypassed = item.app.packageName in firewallBypassPackages,
                                                        isAppLocked = item.app.packageName in privacyConfig.lockedPackages,
                                                        notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[item.app.packageName]?.count ?: 0 else 0,
                                                        iconShape = iconShape,
                                                        iconSize = 36.dp,
                                                        loadIcon = loadIcon,
                                                        onClick = { onLaunchApp(item.app) },
                                                        onLongClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            contextTarget = item.app
                                                        }
                                                    )
                                                }
                                            }
                                            repeat(4 - rowList.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }

                            if (huffmanLayout.buckets.isNotEmpty()) {
                                item {
                                    Text("Compressed Prefix Buckets (Square 3×3)", color = OneUiColors.AiAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
                                }
                                huffmanLayout.buckets.chunked(2).forEachIndexed { bIdx, rowBuckets ->
                                    item(key = "hbucket_$bIdx") {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            rowBuckets.forEach { bucket ->
                                                AdaptiveSquareFolderCard(
                                                    folder = bucket,
                                                    iconShape = iconShape,
                                                    loadIcon = loadIcon,
                                                    onLaunchApp = onLaunchApp,
                                                    onLongPressApp = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextTarget = it
                                                    },
                                                    onExpandFolder = { expandedSmartFolder = bucket },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            if (rowBuckets.size == 1) Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                            item { Spacer(Modifier.height(18.dp)) }
                        }
                    }

                    // ================================================================
                    // MODE 3: 26 A–Z COMPACT SQUARE 9-SLOT FOLDERS
                    // ================================================================
                    AppDrawerViewMode.ALPHABET_26 -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            if (topFrequentOutside.isNotEmpty()) {
                                item(key = "az_quick_outside") {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = OneUiColors.CardSurface,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
                                            horizontalArrangement = Arrangement.SpaceEvenly
                                        ) {
                                            topFrequentOutside.forEach { app ->
                                                AppIconTile(
                                                    app = app,
                                                    firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                                    isBypassed = app.packageName in firewallBypassPackages,
                                                    isAppLocked = app.packageName in privacyConfig.lockedPackages,
                                                    notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[app.packageName]?.count ?: 0 else 0,
                                                    iconShape = iconShape,
                                                    iconSize = 36.dp,
                                                    loadIcon = loadIcon,
                                                    onClick = { onLaunchApp(app) },
                                                    onLongClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextTarget = app
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            repeat((5 - topFrequentOutside.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }

                            azFolders.chunked(3).forEachIndexed { idx, rowFolders ->
                                item(key = "az_row_$idx") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        rowFolders.forEach { folder ->
                                            AlphabetSquareFolderCard(
                                                folder = folder,
                                                iconShape = iconShape,
                                                loadIcon = loadIcon,
                                                onLaunchApp = onLaunchApp,
                                                onLongPressApp = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    contextTarget = it
                                                },
                                                onExpandFolder = {
                                                    if (folder.apps.size == 1) onLaunchApp(folder.apps.first())
                                                    else expandedSmartFolder = folder
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        repeat(3 - rowFolders.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                            item { Spacer(Modifier.height(18.dp)) }
                        }
                    }

                    // ================================================================
                    // MODE 4: COMPACT GRID + SMART CATEGORIES + A–Z SCRUBBER
                    // ================================================================
                    AppDrawerViewMode.GRID -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 14.dp,
                                end = if (letters.size > 4) 30.dp else 14.dp,
                                top = 4.dp,
                                bottom = 28.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (gridFiltered.isEmpty()) {
                                item(key = "empty_drawer") {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 56.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text("No matching apps", color = OneUiColors.TextPrimary, fontSize = 15.5.sp, fontWeight = FontWeight.Medium)
                                        Spacer(Modifier.height(4.dp))
                                        Text("Try a different name or package query.", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                                    }
                                }
                            } else {
                                grouped.forEach { (letter, sectionApps) ->
                                    item(key = "hdr_$letter") {
                                        Text(
                                            text = letter,
                                            color = if (showHiddenVaultTab) OneUiColors.AiAccent else OneUiColors.TextSecondary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(start = 8.dp, top = 4.dp)
                                        )
                                    }
                                    sectionApps.chunked(safeCols).forEachIndexed { rowIdx, rowApps ->
                                        item(key = "row_${letter}_$rowIdx") {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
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
                        }

                        if (letters.size > 4) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = 3.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(OneUiColors.CardSurface.copy(alpha = 0.78f))
                                    .padding(vertical = 6.dp, horizontal = 3.dp)
                                    .pointerInput(letters) {
                                        detectVerticalDragGestures(
                                            onDragEnd = { scrubbingLetter = null },
                                            onDragCancel = { scrubbingLetter = null },
                                            onVerticalDrag = { change, _ ->
                                                val h = size.height.coerceAtLeast(1)
                                                val frac = (change.position.y / h.toFloat()).coerceIn(0f, 0.999f)
                                                val letter = letters[(frac * letters.size).toInt().coerceIn(0, letters.lastIndex)]
                                                if (letter != scrubbingLetter) {
                                                    scrubbingLetter = letter
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    letterIndexMap[letter]?.let { idx ->
                                                        scope.launch { listState.scrollToItem(idx) }
                                                    }
                                                }
                                            }
                                        )
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                letters.forEach { l ->
                                    val active = l == scrubbingLetter
                                    Text(
                                        text = l,
                                        color = if (active) OneUiColors.AccentPrimary else OneUiColors.TextSecondary,
                                        fontSize = 9.5.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        modifier = Modifier
                                            .clickable {
                                                letterIndexMap[l]?.let { idx ->
                                                    scope.launch { listState.scrollToItem(idx) }
                                                }
                                            }
                                            .padding(horizontal = 4.dp, vertical = 0.5.dp)
                                    )
                                }
                            }
                        }

                        scrubbingLetter?.let { letter ->
                            Box(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(OneUiColors.AccentPrimary.copy(alpha = 0.92f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(letter, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                            }
                        }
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
 * Adaptive Square (`aspectRatio(1f)`) 9-Slot Folder Card:
 * - Default (unused): crisp 3×3 square grid of 9 small square icons (tap opens folder)
 * - 1 frequently used app (`launchCount >= 2`): Top-Left 2×2 enlarged direct-launch hero + 5 compact slots around it (4+5 = 9 exact cells)
 * - 2+ frequently used apps: Up to 3 enlarged direct-launch tiles in a 2×2 macro square + bottom-right 2×2 mini preview cluster
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AdaptiveSquareFolderCard(
    folder: SmartAppFolder,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onLongPressApp: (LauncherAppEntry) -> Unit,
    onExpandFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(folder.accentHex)
    val layout = remember(folder.apps) { SmartAppOrganizer.computeAdaptiveFolderLayout(folder.apps) }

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
            // Compact Folder Header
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
                    // 3×3 Uniform Square Grid (9 compact square icons)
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
                                                iconShape = iconShape,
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

                    // 1 Promoted Hero (Top-Left 2×2 Direct-Launch) + 5 Compact 1×1 Slots (Right col 2 + Bottom row 3)
                    AdaptiveFolderMode.ONE_HERO_2X2 -> {
                        val hero = layout.promotedHeroes.first()
                        val minis = layout.secondaryApps
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            // Top 2 rows (weight 2f): Left 2 cols = Hero 2×2, Right 1 col = 2 stacked mini icons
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
                            // Bottom row (weight 1f): 3 compact slots (last becomes +N if overflow)
                            Row(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                for (i in 2..4) {
                                    if (i == 4 && layout.overflowCount > 0) {
                                        OverflowSquareTile(
                                            count = layout.overflowCount,
                                            accent = accent,
                                            iconShape = iconShape,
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

                    // 2+ Promoted Heroes: 2×2 Macro Square (up to 3 Enlarged Direct-Launch Tiles + Bottom-Right 2×2 Mini Cluster)
                    AdaptiveFolderMode.MULTI_HERO_SPLIT -> {
                        val h0 = layout.promotedHeroes.getOrNull(0)
                        val h1 = layout.promotedHeroes.getOrNull(1)
                        val h2 = layout.promotedHeroes.getOrNull(2)
                        val minis = layout.secondaryApps

                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // Top half: 2 Large Direct-Launch Promoted Apps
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

                            // Bottom half: 3rd Large Direct-Launch App (if 3 promoted) + 2×2 Mini Cluster to expand folder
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
                                    // If exactly 2 promoted apps, show top remaining app in bottom-left or empty expand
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

                                // Bottom-Right 2×2 Mini Cluster (tap opens full folder)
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
    iconShape: LauncherIconShape,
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

/**
 * Compact 3-Column Square 9-Slot (3×3) Folder Tile for the 26 A–Z mode.
 * Also supports adaptive direct-launch promotion if an app in that letter is heavily used!
 */
@Composable
private fun AlphabetSquareFolderCard(
    folder: SmartAppFolder,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onLongPressApp: (LauncherAppEntry) -> Unit,
    onExpandFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(folder.accentHex)
    val layout = remember(folder.apps) { SmartAppOrganizer.computeAdaptiveFolderLayout(folder.apps) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = OneUiColors.CardSurface,
        modifier = modifier
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
            .clickable(onClick = onExpandFolder)
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(folder.title, color = accent, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                Text(folder.subtitle, color = OneUiColors.TextSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
            }

            // Square 1:1 3×3 (9-slot) container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(13.dp))
                    .background(Color.White.copy(alpha = 0.03f))
                    .padding(4.dp)
            ) {
                if (layout.mode == AdaptiveFolderMode.ONE_HERO_2X2 || layout.mode == AdaptiveFolderMode.MULTI_HERO_SPLIT) {
                    val hero = layout.promotedHeroes.first()
                    val rest = folder.apps.filterNot { it.componentKey == hero.componentKey }
                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(modifier = Modifier.fillMaxWidth().weight(2f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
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
                            Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                for (i in 0..1) {
                                    SquareAppGlyphSlot(
                                        app = rest.getOrNull(i),
                                        iconShape = iconShape,
                                        loadIcon = loadIcon,
                                        directLaunch = false,
                                        accent = accent,
                                        onClick = onExpandFolder,
                                        onLongClick = {},
                                        modifier = Modifier.fillMaxWidth().weight(1f)
                                    )
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            for (i in 2..4) {
                                SquareAppGlyphSlot(
                                    app = rest.getOrNull(i),
                                    iconShape = iconShape,
                                    loadIcon = loadIcon,
                                    directLaunch = false,
                                    accent = accent,
                                    onClick = onExpandFolder,
                                    onLongClick = {},
                                    modifier = Modifier.weight(1f).fillMaxHeight()
                                )
                            }
                        }
                    }
                } else {
                    val preview = folder.apps.take(9)
                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        for (r in 0..2) {
                            Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                for (c in 0..2) {
                                    val app = preview.getOrNull(r * 3 + c)
                                    SquareAppGlyphSlot(
                                        app = app,
                                        iconShape = iconShape,
                                        loadIcon = loadIcon,
                                        directLaunch = false,
                                        accent = accent,
                                        onClick = onExpandFolder,
                                        onLongClick = {},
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
                        Text("${folder.apps.size} apps • Most used apps auto-promote outside", color = accent, fontSize = 11.sp)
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
