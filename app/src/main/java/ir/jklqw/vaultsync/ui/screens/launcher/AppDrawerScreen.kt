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
 * Next-Gen VaultSync App Drawer with 4 Switchable Modern Views:
 * 1. `Brands` (Ecosystem Folders — Google, Samsung, Meta, Microsoft, Open Source, etc., with direct 1-tap launch of top 3 apps)
 * 2. `Huffman` (Frequency-coded prefix tree: shortest codes -> top hero tier; long tail -> prefix buckets with bit-length telemetry)
 * 3. `26 A–Z` (Compact 3-column glass folder tiles for every active letter A..Z)
 * 4. `Grid` (Classic 4/5-col grid + Smart Category filter pills + right-edge A–Z scrubber)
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
                        .height(46.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(OneUiColors.CardSurface)
                        .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(24.dp))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = if (showHiddenVaultTab) "Search hidden apps..." else "Search ${visibleBase.size} apps...",
                                color = OneUiColors.TextSecondary,
                                fontSize = 14.sp
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 14.5.sp),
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
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (showHiddenVaultTab) OneUiColors.AiAccent else OneUiColors.CardSurface)
                            .border(1.dp, if (showHiddenVaultTab) OneUiColors.AiAccent else OneUiColors.IslandBorder, RoundedCornerShape(22.dp))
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
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(OneUiColors.CardSurface)
                        .border(1.dp, OneUiColors.IslandBorder, CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Text("↓", color = OneUiColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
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
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.label,
                                color = if (active) Color.White else OneUiColors.TextSecondary,
                                fontSize = 11.5.sp,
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
                                fontSize = 11.sp,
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
                    // MODE 1: BRAND & ECOSYSTEM SMART CLUSTERS
                    // ================================================================
                    AppDrawerViewMode.ECOSYSTEMS -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                Text(
                                    text = "Smart Brand & Ecosystem Folders • Tap app to launch, tap +N to expand",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }
                            ecosystemFolders.chunked(2).forEachIndexed { idx, rowFolders ->
                                item(key = "eco_row_$idx") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        rowFolders.forEach { folder ->
                                            EcosystemSmartFolderCard(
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
                            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Huffman Frequency Tree", color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                            Text("Shortest bit-codes = instant access • Long tail auto-bucketed", color = OneUiColors.TextSecondary, fontSize = 10.5.sp)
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
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }

                            if (huffmanLayout.topTier.isNotEmpty()) {
                                item {
                                    Text("Priority Codes (1-Tap Root)", color = OneUiColors.CallOutgoingGreen, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
                                }
                                item {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        huffmanLayout.topTier.forEach { item ->
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(20.dp))
                                                    .background(OneUiColors.CardSurface)
                                                    .border(1.dp, OneUiColors.CallOutgoingGreen.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                Text(item.bitCode, color = OneUiColors.CallOutgoingGreen, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                                                AppIconTile(
                                                    app = item.app,
                                                    firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                                    isBypassed = item.app.packageName in firewallBypassPackages,
                                                    isAppLocked = item.app.packageName in privacyConfig.lockedPackages,
                                                    notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[item.app.packageName]?.count ?: 0 else 0,
                                                    iconShape = iconShape,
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
                                    Text("Mid-Frequency Branch", color = OneUiColors.SimBlue, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
                                }
                                huffmanLayout.midTier.chunked(4).forEachIndexed { rIdx, rowList ->
                                    item(key = "hmid_$rIdx") {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            rowList.forEach { item ->
                                                Column(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .background(OneUiColors.CardSurface.copy(alpha = 0.7f))
                                                        .padding(vertical = 4.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally
                                                ) {
                                                    Text(item.bitCode, color = OneUiColors.SimBlue, fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold)
                                                    AppIconTile(
                                                        app = item.app,
                                                        firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                                        isBypassed = item.app.packageName in firewallBypassPackages,
                                                        isAppLocked = item.app.packageName in privacyConfig.lockedPackages,
                                                        notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[item.app.packageName]?.count ?: 0 else 0,
                                                        iconShape = iconShape,
                                                        iconSize = 46.dp,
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
                                    Text("Compressed Prefix Buckets (Long Tail)", color = OneUiColors.AiAccent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
                                }
                                huffmanLayout.buckets.chunked(2).forEachIndexed { bIdx, rowBuckets ->
                                    item(key = "hbucket_$bIdx") {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            rowBuckets.forEach { bucket ->
                                                EcosystemSmartFolderCard(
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
                    // MODE 3: 26 A–Z COMPACT GLASS FOLDERS
                    // ================================================================
                    AppDrawerViewMode.ALPHABET_26 -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            azFolders.chunked(3).forEachIndexed { idx, rowFolders ->
                                item(key = "az_row_$idx") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        rowFolders.forEach { folder ->
                                            AlphabetMiniFolderCard(
                                                folder = folder,
                                                iconShape = iconShape,
                                                loadIcon = loadIcon,
                                                onClick = {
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
                    // MODE 4: CLASSIC GRID + SMART CATEGORIES + A–Z SCRUBBER
                    // ================================================================
                    AppDrawerViewMode.GRID -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 14.dp,
                                end = if (letters.size > 4) 32.dp else 14.dp,
                                top = 4.dp,
                                bottom = 28.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (gridFiltered.isEmpty()) {
                                item(key = "empty_drawer") {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 56.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text("No matching apps", color = OneUiColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                                        Spacer(Modifier.height(4.dp))
                                        Text("Try a different name or package query.", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                                    }
                                }
                            } else {
                                grouped.forEach { (letter, sectionApps) ->
                                    item(key = "hdr_$letter") {
                                        Text(
                                            text = letter,
                                            color = if (showHiddenVaultTab) OneUiColors.AiAccent else OneUiColors.TextSecondary,
                                            fontSize = 12.sp,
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

    // Expanded Smart Folder Modal (for Brands, Huffman Buckets, or 26 A–Z Folders)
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

    // Ultra-Modern Glassmorphic Action Sheet on Long-Press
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EcosystemSmartFolderCard(
    folder: SmartAppFolder,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onLongPressApp: (LauncherAppEntry) -> Unit,
    onExpandFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(folder.accentHex)
    val shape = remember(iconShape) { iconShape.toComposeShape() }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = OneUiColors.CardSurface,
        modifier = modifier
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(24.dp))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onExpandFolder),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(folder.title, color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(folder.subtitle, color = accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("›", color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Interactive 2×2 preview: top 3 launch directly on tap, 4th launches if <=4 or expands "+N"
            val slots = folder.apps.take(4)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (r in 0..1) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (c in 0..1) {
                            val idx = r * 2 + c
                            if (idx == 3 && folder.apps.size > 4) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp)
                                        .clip(shape)
                                        .background(accent.copy(alpha = 0.18f))
                                        .border(1.dp, accent.copy(alpha = 0.4f), shape)
                                        .clickable(onClick = onExpandFolder),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("+${folder.apps.size - 3}", color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                val app = slots.getOrNull(idx)
                                if (app != null) {
                                    val bmp by produceState<ImageBitmap?>(null, app.componentKey) {
                                        value = withContext(Dispatchers.IO) { loadIcon(app) }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(52.dp)
                                            .clip(shape)
                                            .background(appFallbackColor(app.label).copy(alpha = 0.22f))
                                            .combinedClickable(
                                                onClick = { onLaunchApp(app) },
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
                                            Text(app.label.take(1).uppercase(), color = OneUiColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                } else {
                                    Spacer(Modifier.weight(1f).height(52.dp))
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
private fun AlphabetMiniFolderCard(
    folder: SmartAppFolder,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(folder.accentHex)
    val shape = remember(iconShape) { iconShape.toComposeShape() }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = OneUiColors.CardSurface,
        modifier = modifier
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(folder.title, color = accent, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                Text(folder.subtitle, color = OneUiColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
            val preview = folder.apps.take(4)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (r in 0..1) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (c in 0..1) {
                            val app = preview.getOrNull(r * 2 + c)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(shape)
                                    .background(if (app != null) appFallbackColor(app.label).copy(alpha = 0.2f) else Color.Transparent),
                                contentAlignment = Alignment.Center
                            ) {
                                if (app != null) {
                                    val bmp by produceState<ImageBitmap?>(null, app.componentKey) {
                                        value = withContext(Dispatchers.IO) { loadIcon(app) }
                                    }
                                    if (bmp != null) {
                                        Image(bitmap = bmp!!, contentDescription = app.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    } else {
                                        Text(app.label.take(1).uppercase(), color = OneUiColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                        Text(folder.title, color = OneUiColors.TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Text("${folder.apps.size} apps • Long-press for quick actions", color = accent, fontSize = 11.5.sp)
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(OneUiColors.CardElevated)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                    }
                }
                HorizontalDivider(color = OneUiColors.Hairline)

                LazyColumn(
                    modifier = Modifier.height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
    iconSize: Dp = 52.dp,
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
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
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
                    Text(initial, color = fallbackBg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (notificationCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .clip(CircleShape)
                        .background(Color(0xFFEF4444))
                        .border(1.dp, Color.Black, CircleShape)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (notificationCount > 9) "9+" else notificationCount.toString(),
                        color = Color.White,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (isAppLocked) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF1E1B4B))
                        .border(1.dp, Color(0xFF818CF8), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("L", color = Color(0xFFC7D2FE), fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (app.isWorkProfile) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF0F172A))
                        .border(1.dp, OneUiColors.SimBlue, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("W", color = OneUiColors.SimBlue, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (firewallRunning) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (isBypassed) OneUiColors.CallOutgoingGreen else OneUiColors.CallMissedRed)
                        .border(1.dp, Color.Black, CircleShape)
                )
            }
        }

        Text(
            text = app.label,
            color = OneUiColors.TextPrimary,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}
