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
import androidx.compose.foundation.rememberScrollState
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
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherAppsLogic
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyLogic
import ir.jklqw.vaultsync.core.launcher.LauncherShortcutEntry
import ir.jklqw.vaultsync.core.launcher.PackageNotificationBadge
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
 * Full One UI-inspired Android Launcher App Drawer with Privacy Suite:
 * - Encrypted Hidden Apps tab (visible ONLY when Vault is unlocked; completely invisible when locked)
 * - Per-App Vault Lock badges (blocks launching locked apps until Vault is unlocked)
 * - Live VPN Firewall dots & optional local Notification Dots + preview in Long-Press menu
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

    // Automatically exit hidden apps view if vault becomes locked
    LaunchedEffect(isVaultLocked) {
        if (isVaultLocked) showHiddenVaultTab = false
    }

    val safeCols = columns.coerceIn(4, 5)
    val hiddenList = remember(apps, privacyConfig) {
        LauncherPrivacyLogic.hiddenApps(apps, privacyConfig)
    }
    val filtered = remember(apps, query, privacyConfig.hiddenPackages, showHiddenVaultTab, isVaultLocked, selectedCategory) {
        if (!isVaultLocked && showHiddenVaultTab) {
            val q = query.trim()
            if (q.isEmpty()) hiddenList
            else hiddenList.filter { it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true) }
        } else {
            val base = LauncherAppsLogic.filterApps(apps, query, hiddenPackages = privacyConfig.hiddenPackages)
            AppCategoryEngine.filterByCategory(base, selectedCategory)
        }
    }
    val frequent = remember(apps, privacyConfig.hiddenPackages) {
        LauncherAppsLogic.frequentApps(apps, hiddenPackages = privacyConfig.hiddenPackages, limit = safeCols)
    }
    val grouped = remember(filtered, query, showHiddenVaultTab) {
        if (query.isBlank() && !showHiddenVaultTab) LauncherAppsLogic.groupAlphabetically(filtered)
        else if (showHiddenVaultTab) mapOf("Hidden in Vault (${filtered.size})" to filtered)
        else mapOf("Results" to filtered)
    }
    val letters = remember(grouped, query, showHiddenVaultTab) {
        if (query.isBlank() && !showHiddenVaultTab) grouped.keys.toList() else emptyList()
    }

    val letterIndexMap = remember(grouped, frequent.isNotEmpty(), query.isBlank(), showHiddenVaultTab) {
        val map = LinkedHashMap<String, Int>()
        var idx = 0
        if (query.isBlank() && !showHiddenVaultTab && frequent.isNotEmpty()) {
            idx += 2
        }
        grouped.forEach { (letter, list) ->
            map[letter] = idx
            idx += 1 + list.chunked(safeCols).size
        }
        map
    }

    Surface(
        color = OneUiColors.OledBlack.copy(alpha = 0.96f),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar: Search pill + optional Hidden Vault toggle + Close button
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
                                text = if (showHiddenVaultTab) "Search hidden apps..." else "Search ${filtered.size} apps...",
                                color = OneUiColors.TextSecondary,
                                fontSize = 14.sp
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 14.5.sp),
                            cursorBrush = SolidColor(OneUiColors.SimBlue),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    filtered.firstOrNull()?.let { top ->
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
                            modifier = Modifier
                                .clickable { query = "" }
                                .padding(4.dp)
                        )
                    }
                }

                // Hidden Vault Apps chip — ONLY shown when Vault is UNLOCKED and hidden apps exist
                if (!isVaultLocked && hiddenList.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(if (showHiddenVaultTab) OneUiColors.AiAccent else OneUiColors.CardSurface)
                            .border(1.dp, if (showHiddenVaultTab) OneUiColors.AiAccent else OneUiColors.IslandBorder, RoundedCornerShape(22.dp))
                            .clickable { showHiddenVaultTab = !showHiddenVaultTab }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (showHiddenVaultTab) "All" else "Hidden (${hiddenList.size})",
                            color = if (showHiddenVaultTab) Color.White else OneUiColors.AiAccent,
                            fontSize = 11.5.sp,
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

            // Smart On-Device Category Strip (All | Social | Media | Work | Tools | Games | System)
            if (!showHiddenVaultTab) {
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
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) OneUiColors.AccentPrimary else OneUiColors.CardSurface)
                                .border(1.dp, if (active) OneUiColors.AccentPrimary else OneUiColors.Hairline, RoundedCornerShape(14.dp))
                                .clickable { selectedCategory = cat }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = cat.label,
                                color = if (active) Color.White else OneUiColors.TextSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
                    if (query.isBlank() && !showHiddenVaultTab && frequent.isNotEmpty()) {
                        item(key = "freq_hdr") {
                            Text(
                                text = "Frequently Used",
                                color = OneUiColors.SimBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        }
                        item(key = "freq_row") {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = OneUiColors.CardSurface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    frequent.forEach { app ->
                                        AppIconTile(
                                            app = app,
                                            firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                            isBypassed = app.packageName in firewallBypassPackages,
                                            isAppLocked = app.packageName in privacyConfig.lockedPackages,
                                            notificationCount = if (privacyConfig.showNotificationDots) {
                                                notificationBadges[app.packageName]?.count ?: 0
                                            } else 0,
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
                                    repeat((safeCols - frequent.size).coerceAtLeast(0)) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    if (filtered.isEmpty()) {
                        item(key = "empty_drawer") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 56.dp),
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
                                                notificationCount = if (privacyConfig.showNotificationDots) {
                                                    notificationBadges[app.packageName]?.count ?: 0
                                                } else 0,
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
                                        repeat(safeCols - rowApps.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Right-edge A–Z Quick Scrubber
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
                                color = if (active) OneUiColors.SimBlue else OneUiColors.TextSecondary,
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
                            .background(OneUiColors.SimBlue.copy(alpha = 0.92f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(letter, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    contextTarget?.let { target ->
        AppContextMenuDialog(
            app = target,
            isPinned = target.componentKey in pinnedKeys,
            isHidden = target.packageName in privacyConfig.hiddenPackages,
            isAppLocked = target.packageName in privacyConfig.lockedPackages,
            isVaultLocked = isVaultLocked,
            notificationBadge = notificationBadges[target.packageName],
            firewallRunning = firewallRunning,
            isBypassed = target.packageName in firewallBypassPackages,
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
            isInDock = target.packageName in dockAppPackages,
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
            onUninstall = {
                contextTarget = null
                onUninstallApp(target)
            }
        )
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
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                        .background(fallbackBg.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(initial, color = fallbackBg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Local Notification Badge (top-start)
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

            // Per-App Vault Lock badge (bottom-start)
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

            // Work profile indicator (bottom-end)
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

            // Live VPN Firewall dot (top-end)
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

@Composable
fun AppContextMenuDialog(
    app: LauncherAppEntry,
    isPinned: Boolean,
    isInDock: Boolean = false,
    isHidden: Boolean,
    isAppLocked: Boolean,
    isVaultLocked: Boolean,
    notificationBadge: PackageNotificationBadge?,
    firewallRunning: Boolean,
    isBypassed: Boolean,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    loadShortcuts: (LauncherAppEntry) -> List<LauncherShortcutEntry>,
    onDismiss: () -> Unit,
    onLaunch: () -> Unit,
    onLaunchShortcut: (LauncherShortcutEntry) -> Unit,
    onPinToHome: () -> Unit,
    onToggleDock: () -> Unit = {},
    onToggleHide: () -> Unit,
    onToggleLock: () -> Unit,
    onToggleFirewall: () -> Unit,
    onAppInfo: () -> Unit,
    onUninstall: () -> Unit
) {
    val iconBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = app.componentKey) {
        value = withContext(Dispatchers.IO) { loadIcon(app) }
    }
    var shortcuts by remember(app.componentKey) { mutableStateOf<List<LauncherShortcutEntry>>(emptyList()) }
    LaunchedEffect(app.componentKey) {
        shortcuts = withContext(Dispatchers.IO) { loadShortcuts(app) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = Color(0xFF16171D),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(26.dp))
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (iconBitmap != null) {
                        Image(
                            bitmap = iconBitmap!!,
                            contentDescription = app.label,
                            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(13.dp))
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.label, color = OneUiColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(app.packageName, color = OneUiColors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                if (notificationBadge != null && notificationBadge.count > 0) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF1E2436),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(
                                text = "${notificationBadge.count} active notification(s)",
                                color = OneUiColors.SimBlue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (notificationBadge.latestTitle.isNotBlank()) {
                                Text(
                                    text = notificationBadge.latestTitle,
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (shortcuts.isNotEmpty()) {
                    HorizontalDivider(color = OneUiColors.Hairline)
                    Text("Shortcuts", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    shortcuts.forEach { sc ->
                        ContextActionRow(label = sc.shortLabel, accent = OneUiColors.SimBlue) {
                            onLaunchShortcut(sc)
                        }
                    }
                }

                HorizontalDivider(color = OneUiColors.Hairline)

                ContextActionRow(label = "Open App", accent = OneUiColors.TextPrimary, onClick = onLaunch)
                ContextActionRow(
                    label = if (isPinned) "Pin Another Copy to Home" else "Pin to Home Screen",
                    accent = OneUiColors.CallOutgoingGreen,
                    onClick = onPinToHome
                )
                ContextActionRow(
                    label = if (isInDock) "Remove from Bottom Hybrid Dock" else "Pin to Bottom Hybrid Dock",
                    accent = OneUiColors.SimBlue,
                    onClick = onToggleDock
                )
                if (!isVaultLocked) {
                    ContextActionRow(
                        label = if (isHidden) "Unhide from Vault" else "Hide in Vault (Stealth)",
                        accent = OneUiColors.AiAccent,
                        onClick = onToggleHide
                    )
                    ContextActionRow(
                        label = if (isAppLocked) "Vault App Lock: ON (Tap to Disable)" else "Require Vault Unlock to Open",
                        accent = Color(0xFF818CF8),
                        onClick = onToggleLock
                    )
                }
                ContextActionRow(
                    label = if (isBypassed) "VPN Firewall: Allowed (Tap to Restrict)" else "VPN Firewall: Restricted (Tap to Allow)",
                    accent = if (isBypassed) OneUiColors.CallOutgoingGreen else Color(0xFFF59E0B),
                    onClick = onToggleFirewall
                )
                ContextActionRow(label = "App Info", accent = OneUiColors.TextPrimary, onClick = onAppInfo)
                ContextActionRow(label = "Uninstall", accent = OneUiColors.CallMissedRed, onClick = onUninstall)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = OneUiColors.TextSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextActionRow(
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(OneUiColors.CardElevated.copy(alpha = 0.6f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = accent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
