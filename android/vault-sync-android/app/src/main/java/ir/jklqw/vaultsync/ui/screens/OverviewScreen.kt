package ir.jklqw.vaultsync.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import android.appwidget.AppWidgetHostView
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.graphics.ImageBitmap
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import androidx.compose.ui.graphics.Brush
import ir.jklqw.vaultsync.core.launcher.FocusTimerState
import ir.jklqw.vaultsync.core.launcher.HostedAndroidWidgetInfo
import ir.jklqw.vaultsync.core.launcher.LiveMediaState
import ir.jklqw.vaultsync.ui.theme.VaultThemeMode
import ir.jklqw.vaultsync.core.launcher.PackageNotificationBadge
import ir.jklqw.vaultsync.ui.screens.launcher.AndroidWidgetsHostSection
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.ui.screens.launcher.HomeAppPageView
import ir.jklqw.vaultsync.ui.screens.launcher.HomePageManagerDialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.model.GadgetCategory
import ir.jklqw.vaultsync.core.model.GadgetSize
import ir.jklqw.vaultsync.core.model.GadgetType
import ir.jklqw.vaultsync.core.network.TrafficAuditLog
import ir.jklqw.vaultsync.core.sensors.DeviceSensorHub
import ir.jklqw.vaultsync.core.sensors.SystemTelemetryCollector
import ir.jklqw.vaultsync.core.sensors.SystemTelemetrySnapshot
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.DriveSubTab
import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import ir.jklqw.vaultsync.ui.navigation.NotesSubTab
import ir.jklqw.vaultsync.ui.navigation.PhoneSubTab
import ir.jklqw.vaultsync.ui.navigation.PrimarySection
import ir.jklqw.vaultsync.ui.screens.overview.DraggableBentoGrid
import ir.jklqw.vaultsync.ui.screens.overview.RenderOverviewGadgetCard
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime

/**
 * Editable Overview Dashboard (Phases 3, 9, 10):
 * - Direct touch Drag-to-Move (long-press any widget or drag top grip in Edit mode)
 * - Direct touch Drag-to-Resize from the bottom-right corner handle (1×1 / 2×1 / 1×2 / 2×2)
 * - Live System Telemetry (CPU, GPU/FPS, RAM/Disk, Battery/Thermal, Network Speed)
 * - Live Hardware Sensors (Compass, Gyroscope & Bubble Level, Light/Accel/Baro/Proximity)
 */
@Composable
fun OverviewScreen(
    state: VaultUiState,
    firewallRunning: Boolean,
    onOpenSection: (PrimarySection) -> Unit,
    onOpenPhoneTab: (PhoneSubTab) -> Unit,
    onOpenMessagesTab: (MessagesSubTab) -> Unit,
    onOpenNotesTab: (NotesSubTab) -> Unit,
    onOpenDriveTab: (DriveSubTab) -> Unit,
    onOpenAccountMenu: () -> Unit,
    onOpenSettings: () -> Unit,
    onSyncNow: () -> Unit,
    onLockVault: () -> Unit,
    onQuickSaveMemoir: (title: String, body: String) -> Unit,
    onQuickAiPrompt: (prompt: String) -> Unit,
    onAddGadget: (GadgetType) -> Unit,
    onRemoveGadget: (GadgetType) -> Unit,
    onResizeGadget: (GadgetType, GadgetSize) -> Unit,
    onReorderGadget: (fromType: GadgetType, toType: GadgetType) -> Unit,
    onTogglePrivacyBlur: () -> Unit,
    onResetDashboard: () -> Unit,
    onApplyPureBlackBackground: () -> Unit = {},
    onDismissBlackBackgroundTip: () -> Unit = {},
    isVaultLocked: Boolean = false,
    homeResetNonce: Int = 0,
    onRequestUnlock: () -> Unit = {},
    loadAppIcon: (LauncherAppEntry) -> ImageBitmap? = { null },
    onLaunchApp: (LauncherAppEntry) -> Unit = {},
    onPinAppToPage: (pageIndex: Int, app: LauncherAppEntry) -> Unit = { _, _ -> },
    onRemoveHomeItem: (pageIndex: Int, itemId: String) -> Unit = { _, _ -> },
    onCreateHomeFolder: (pageIndex: Int, title: String) -> Unit = { _, _ -> },
    onAddAppToHomeFolder: (pageIndex: Int, folderId: String, app: LauncherAppEntry) -> Unit = { _, _, _ -> },
    onRemoveAppFromHomeFolder: (pageIndex: Int, folderId: String, componentKey: String) -> Unit = { _, _, _ -> },
    onRenameHomeFolder: (pageIndex: Int, folderId: String, newTitle: String) -> Unit = { _, _, _ -> },
    onMovePinToHomeFolder: (pageIndex: Int, pinId: String, folderId: String) -> Unit = { _, _, _ -> },
    onReorderHomeItems: (pageIndex: Int, fromItemId: String, toItemId: String) -> Unit = { _, _, _ -> },
    onMergePinsToHomeFolder: (pageIndex: Int, draggedPinId: String, targetPinId: String) -> Unit = { _, _, _ -> },
    onAddHomePage: () -> Unit = {},
    onRenameHomePage: (pageIndex: Int, newTitle: String) -> Unit = { _, _ -> },
    onMoveHomePage: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    onRemoveHomePage: (pageIndex: Int) -> Unit = {},
    iconShape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
    onToggleFirewallBypass: (packageName: String) -> Unit = {},
    onToggleDockApp: (packageName: String) -> Unit = {},
    dockAppPackages: List<String> = emptyList(),
    onOpenAppInfo: (LauncherAppEntry) -> Unit = {},
    onOpenAppDrawer: () -> Unit = {},
    onOpenSpotlight: () -> Unit = {},
    onSwipeDownGesture: () -> Unit = {},
    onDoubleTapGesture: () -> Unit = {},
    notificationBadges: Map<String, PackageNotificationBadge> = emptyMap(),
    hostedAndroidWidgets: List<HostedAndroidWidgetInfo> = emptyList(),
    createAndroidWidgetView: (Context, HostedAndroidWidgetInfo) -> AppWidgetHostView? = { _, _ -> null },
    onPickAndroidWidget: () -> Unit = {},
    onCycleAndroidWidgetHeight: (appWidgetId: Int) -> Unit = {},
    onRemoveAndroidWidget: (appWidgetId: Int) -> Unit = {},
    focusTimer: FocusTimerState = FocusTimerState(),
    liveMedia: LiveMediaState = LiveMediaState(),
    torchEnabled: Boolean = false,
    onStartFocusPreset: (minutes: Int, label: String) -> Unit = { _, _ -> },
    onToggleFocusTimer: () -> Unit = {},
    onStopFocusTimer: () -> Unit = {},
    onMediaPrev: () -> Unit = {},
    onMediaPlayPause: () -> Unit = {},
    onMediaNext: () -> Unit = {},
    onToggleTorch: () -> Unit = {},
    onToggleFirewall: () -> Unit = {}
) {
    val context = LocalContext.current
    var isEditing by remember { mutableStateOf(false) }
    var showCatalog by remember { mutableStateOf(false) }
    var showPageManager by remember { mutableStateOf(false) }
    val pagerScope = rememberCoroutineScope()
    var nowTime by remember { mutableStateOf(LocalTime.now()) }
    var nowDate by remember { mutableStateOf(LocalDate.now()) }

    val dashboard = state.dashboardConfig
    val activeTypes = remember(dashboard.gadgets) { dashboard.gadgets.map { it.type }.toSet() }
    val needGpuFrames = GadgetType.GPU_RENDER_MONITOR in activeTypes || GadgetType.RESOURCE_FIREWALL in activeTypes
    val needEnvironment = GadgetType.SENSOR_SUITE in activeTypes
    val needCompass = GadgetType.COMPASS in activeTypes || needEnvironment
    val needGyro = GadgetType.GYROSCOPE_LEVEL in activeTypes || needEnvironment

    val telemetryCollector = remember(context) { SystemTelemetryCollector(context) }
    var telemetry by remember { mutableStateOf(SystemTelemetrySnapshot()) }

    val sensorHub = remember(context) { DeviceSensorHub(context) }
    val sensors by sensorHub.snapshot.collectAsState()

    val blocked by TrafficAuditLog.blockedCount.collectAsState()
    val allowed by TrafficAuditLog.allowedCount.collectAsState()

    // Lifecycle-bound GPU frame callback
    DisposableEffect(needGpuFrames) {
        if (needGpuFrames) telemetryCollector.startFrameMonitor()
        onDispose { telemetryCollector.stopFrameMonitor() }
    }

    // Lifecycle-bound hardware sensors (zero drain when Overview is closed)
    DisposableEffect(needCompass, needGyro, needEnvironment) {
        if (needCompass || needGyro || needEnvironment) {
            sensorHub.start(
                needCompass = needCompass,
                needGyro = needGyro,
                needEnvironment = needEnvironment
            )
        } else {
            sensorHub.stop()
        }
        onDispose { sensorHub.stop() }
    }

    // Live 1.5s hardware telemetry + clock ticker
    LaunchedEffect(Unit) {
        while (true) {
            nowTime = LocalTime.now()
            nowDate = LocalDate.now()
            telemetry = telemetryCollector.sample()
            delay(1_500L)
        }
    }

    val activeProfile = state.accountProfiles.firstOrNull { it.isActive }
        ?: state.accountProfiles.firstOrNull()

    val appPages = state.launcherWorkspace.pages
    val totalPages = 1 + appPages.size
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { totalPages })

    LaunchedEffect(homeResetNonce) {
        if (homeResetNonce > 0 && pagerState.currentPage != 0) {
            pagerState.animateScrollToPage(0)
        }
    }

    val activeThemeMode = VaultThemeMode.fromStored(state.serverConfig.themeMode)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
    ) {
        if (activeThemeMode == VaultThemeMode.DARK || activeThemeMode == VaultThemeMode.LIGHT) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                OneUiColors.AccentPrimary.copy(alpha = if (activeThemeMode == VaultThemeMode.LIGHT) 0.12f else 0.18f),
                                Color.Transparent
                            )
                        )
                    )
            )
        }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom < 0.84f && !showPageManager) {
                        showPageManager = true
                    }
                }
            }
    ) {
        // Ultra-minimal Launcher Gesture & Page Dots Strip (No Top Account Bar — moved exclusively to Drive)
        var headerDragY by remember { mutableStateOf(0f) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (headerDragY > 36f) onSwipeDownGesture()
                            headerDragY = 0f
                        },
                        onDragCancel = { headerDragY = 0f },
                        onVerticalDrag = { _, dy ->
                            if (dy > 0f) headerDragY += dy
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { onDoubleTapGesture() })
                }
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left subtle action: only shown when locked or editing
            if (isVaultLocked) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(OneUiColors.AccentPrimary.copy(alpha = 0.25f))
                        .border(1.dp, OneUiColors.AccentPrimary.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .clickable(onClick = onRequestUnlock)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text("Unlock", color = OneUiColors.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                }
            } else if (isEditing) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(OneUiColors.AccentPrimary)
                        .clickable { isEditing = false }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("Done", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Spacer(Modifier.width(40.dp))
            }

            // Center minimal clickable Page Indicator Dots (tap or pinch-in to manage pages & edit widgets)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { showPageManager = true }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(totalPages) { pageIdx ->
                    val active = pagerState.currentPage == pageIdx
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .width(if (active) 18.dp else 6.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (active) OneUiColors.AccentPrimary else OneUiColors.Hairline)
                    )
                }
            }

            // Right subtle Spotlight dot
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenSpotlight)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("⌕", color = OneUiColors.TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { pageIdx ->
            if (pageIdx == 0) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 120.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
        // Proactive Pure Black OLED Background Suggestion Banner (shown once until applied or dismissed)
        AnimatedVisibility(visible = !state.serverConfig.blackBackgroundTipDismissed && !isEditing) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color(0xFF0A0C12),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, OneUiColors.CallOutgoingGreen.copy(alpha = 0.5f), RoundedCornerShape(22.dp))
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "پیشنهاد VaultSync: پس‌زمینه مشکی مطلق (OLED)",
                            color = OneUiColors.CallOutgoingGreen,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "✕",
                            color = OneUiColors.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onDismissBlackBackgroundTip)
                                .padding(4.dp)
                        )
                    }
                    Text(
                        text = "برای بهترین کنتراست ویجت‌ها و کاهش مصرف باتری، پیشنهاد می‌کنیم پس‌زمینه و والپیپر را مشکی مطلق بگذارید.",
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onApplyPureBlackBackground,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = OneUiColors.CallOutgoingGreen),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("تنظیم پس‌زمینه مشکی", color = Color.Black, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        TextButton(onClick = onDismissBlackBackgroundTip) {
                            Text("الان نه", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                        }
                    }
                }
            }
        }

        // Edit Mode instruction + Add / Reset toolbar
        AnimatedVisibility(visible = isEditing) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF171A2B),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFF3A4170), RoundedCornerShape(20.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Drag to Move • Pull Corner to Resize",
                            color = OneUiColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Supports 1×1, 2×1, 1×2 & 2×2 widgets",
                            color = OneUiColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onResetDashboard) {
                            Text("Reset", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                        }
                        Button(
                            onClick = { showCatalog = true },
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("+ Widget", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        if (dashboard.gadgets.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = OneUiColors.CardSurface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Your Overview is empty", color = OneUiColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Add CPU, GPU, Compass, Gyroscope, Gallery, or Vault widgets.", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                    Button(onClick = { showCatalog = true }, shape = RoundedCornerShape(16.dp)) {
                        Text("+ Add Widgets")
                    }
                }
            }
        } else {
            DraggableBentoGrid(
                gadgets = dashboard.gadgets,
                isEditing = isEditing,
                onEnterEditMode = { isEditing = true },
                onReorder = onReorderGadget,
                onResize = onResizeGadget,
                onRemove = onRemoveGadget
            ) { gadget ->
                RenderOverviewGadgetCard(
                    gadget = gadget,
                    state = state,
                    nowTime = nowTime,
                    nowDate = nowDate,
                    telemetry = telemetry,
                    sensors = sensors,
                    firewallRunning = firewallRunning,
                    blockedCount = blocked,
                    allowedCount = allowed,
                    privacyBlur = dashboard.privacyBlurEnabled,
                    interactive = !isEditing,
                    isVaultLocked = isVaultLocked,
                    onRequestUnlock = onRequestUnlock,
                    onOpenPhoneTab = onOpenPhoneTab,
                    onOpenMessagesTab = onOpenMessagesTab,
                    onOpenNotesTab = onOpenNotesTab,
                    onOpenDriveTab = onOpenDriveTab,
                    onOpenSettings = onOpenSettings,
                    onSyncNow = onSyncNow,
                    onLockVault = onLockVault,
                    onQuickSaveMemoir = onQuickSaveMemoir,
                    onQuickAiPrompt = onQuickAiPrompt,
                    focusTimer = focusTimer,
                    liveMedia = liveMedia,
                    torchEnabled = torchEnabled,
                    onStartFocusPreset = onStartFocusPreset,
                    onToggleFocusTimer = onToggleFocusTimer,
                    onStopFocusTimer = onStopFocusTimer,
                    onMediaPrev = onMediaPrev,
                    onMediaPlayPause = onMediaPlayPause,
                    onMediaNext = onMediaNext,
                    onToggleTorch = onToggleTorch,
                    onToggleFirewall = onToggleFirewall
                )
            }
        }

        AndroidWidgetsHostSection(
            widgets = hostedAndroidWidgets,
            isEditing = isEditing,
            createHostView = createAndroidWidgetView,
            onCycleHeight = onCycleAndroidWidgetHeight,
            onRemoveWidget = onRemoveAndroidWidget
        )

        if (isEditing) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                TextButton(onClick = onPickAndroidWidget) {
                    Text(
                        text = "+ Add Android System / App Widget",
                        color = OneUiColors.SimBlue,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        if (!isEditing && dashboard.availableToAdd().isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                TextButton(onClick = { showCatalog = true }) {
                    Text(
                        text = "+ Add widgets (${dashboard.availableToAdd().size} more: CPU, GPU, Sensors…)",
                        color = OneUiColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }
                }
            } else {
                val appPageIdx = pageIdx - 1
                val appPage = appPages.getOrNull(appPageIdx)
                if (appPage != null) {
                    HomeAppPageView(
                        page = appPage,
                        pageIndex = appPageIdx,
                        canRemovePage = appPages.size > 1,
                        allApps = state.launcherApps,
                        privacyConfig = state.launcherPrivacy,
                        notificationBadges = notificationBadges,
                        iconShape = iconShape,
                        firewallRunning = firewallRunning,
                        firewallBypassPackages = state.serverConfig.firewallBypassPackages,
                        loadIcon = loadAppIcon,
                        onLaunchApp = onLaunchApp,
                        onPinAppToPage = onPinAppToPage,
                        onRemoveItem = onRemoveHomeItem,
                        onCreateFolder = onCreateHomeFolder,
                        onAddAppToFolder = onAddAppToHomeFolder,
                        onRemoveAppFromFolder = onRemoveAppFromHomeFolder,
                        onRenameFolder = onRenameHomeFolder,
                        onMovePinToFolder = onMovePinToHomeFolder,
                        onReorderItems = onReorderHomeItems,
                        onMergePinsToFolder = onMergePinsToHomeFolder,
                        onAddPage = onAddHomePage,
                        onRemovePage = onRemoveHomePage,
                        onToggleFirewallBypass = onToggleFirewallBypass,
                        onToggleDockApp = onToggleDockApp,
                        dockAppPackages = dockAppPackages,
                        onOpenAppInfo = onOpenAppInfo,
                        onOpenAppDrawer = onOpenAppDrawer
                    )
                }
            }
        }
    }

    }

    if (showPageManager) {
        HomePageManagerDialog(
            currentPagerIndex = pagerState.currentPage,
            widgetCount = dashboard.gadgets.size + hostedAndroidWidgets.size,
            appPages = appPages,
            onDismiss = { showPageManager = false },
            onJumpToPagerIndex = { targetIdx ->
                pagerScope.launch {
                    pagerState.animateScrollToPage(targetIdx.coerceIn(0, totalPages - 1))
                }
            },
            onEditWidgets = {
                pagerScope.launch { pagerState.animateScrollToPage(0) }
                isEditing = true
            },
            onOpenSettings = if (isVaultLocked) onRequestUnlock else onOpenSettings,
            onAddPage = onAddHomePage,
            onRenameAppPage = onRenameHomePage,
            onMoveAppPage = onMoveHomePage,
            onRemoveAppPage = onRemoveHomePage
        )
    }

    if (showCatalog) {
        GadgetCatalogDialog(
            available = dashboard.availableToAdd(),
            onDismiss = { showCatalog = false },
            onAdd = onAddGadget,
            onResetDefault = {
                onResetDashboard()
                showCatalog = false
            }
        )
    }
}

@Composable
private fun GadgetCatalogDialog(
    available: List<GadgetType>,
    onDismiss: () -> Unit,
    onAdd: (GadgetType) -> Unit,
    onResetDefault: () -> Unit
) {
    var selectedCategory by remember { mutableStateOf<GadgetCategory?>(null) }
    val filtered = remember(available, selectedCategory) {
        if (selectedCategory == null) available
        else available.filter { it.category == selectedCategory }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF15161A),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(28.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Widget Catalog", color = OneUiColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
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

                // Category filter chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CatalogCategoryChip("All", selectedCategory == null) { selectedCategory = null }
                    GadgetCategory.entries.forEach { cat ->
                        CatalogCategoryChip(cat.label, selectedCategory == cat) { selectedCategory = cat }
                    }
                }

                if (filtered.isEmpty()) {
                    Text(
                        text = if (available.isEmpty()) "All widgets are already on your Overview."
                        else "All widgets in this category are already added.",
                        color = OneUiColors.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    filtered.forEach { type ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(OneUiColors.CardSurface)
                                .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(18.dp))
                                .clickable { onAdd(type) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(type.title, color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                    Text(type.defaultSize.label, color = OneUiColors.SimBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(type.subtitle, color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF6366F1))
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("+ Add", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                HorizontalDivider(color = OneUiColors.Hairline)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onResetDefault) {
                        Text("Reset Default", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = OneUiColors.CardElevated)
                    ) {
                        Text("Done", color = OneUiColors.TextPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogCategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Color(0xFF6366F1) else OneUiColors.CardSurface)
            .border(1.dp, if (selected) Color(0xFF6366F1) else OneUiColors.Hairline, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else OneUiColors.TextSecondary,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}
