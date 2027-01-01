package ir.jklqw.vaultsync.ui.screens.launcher

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import ir.jklqw.vaultsync.core.launcher.HomeAppPage
import ir.jklqw.vaultsync.core.launcher.HomeItem
import ir.jklqw.vaultsync.core.launcher.AppVisualScale
import ir.jklqw.vaultsync.core.launcher.HuffmanSubtreeEngine
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig
import ir.jklqw.vaultsync.core.launcher.PackageNotificationBadge
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Launcher Home App Page (Pages 1..N next to the Overview Bento Dashboard):
 * - 4-column grid of Pinned Apps and One UI rounded App Folders (2×2 mini-icon preview)
 * - Direct Touch Arrange Mode:
 *     * Drag a pinned app squarely onto another app -> glowing purple merge ring -> auto-creates a Folder!
 *     * Drag a pinned app onto an existing Folder -> glowing green ring -> drops directly inside!
 *     * Drag an app or folder onto the edge of another slot -> live animated reorder!
 * - Long-press outside Arrange mode opens quick context actions (Move to Folder, Firewall, App Info, Unpin)
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeAppPageView(
    page: HomeAppPage,
    pageIndex: Int,
    canRemovePage: Boolean,
    allApps: List<LauncherAppEntry>,
    privacyConfig: LauncherPrivacyConfig = LauncherPrivacyConfig(),
    notificationBadges: Map<String, PackageNotificationBadge> = emptyMap(),
    iconShape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
    firewallRunning: Boolean,
    firewallBypassPackages: Set<String>,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onPinAppToPage: (pageIndex: Int, app: LauncherAppEntry) -> Unit,
    onRemoveItem: (pageIndex: Int, itemId: String) -> Unit,
    onCreateFolder: (pageIndex: Int, title: String) -> Unit,
    onAddAppToFolder: (pageIndex: Int, folderId: String, app: LauncherAppEntry) -> Unit,
    onRemoveAppFromFolder: (pageIndex: Int, folderId: String, componentKey: String) -> Unit,
    onRenameFolder: (pageIndex: Int, folderId: String, newTitle: String) -> Unit,
    onMovePinToFolder: (pageIndex: Int, pinId: String, folderId: String) -> Unit,
    onReorderItems: (pageIndex: Int, fromItemId: String, toItemId: String) -> Unit = { _, _, _ -> },
    onMergePinsToFolder: (pageIndex: Int, draggedPinId: String, targetPinId: String) -> Unit = { _, _, _ -> },
    onAddPage: () -> Unit,
    onRemovePage: (pageIndex: Int) -> Unit,
    onToggleFirewallBypass: (packageName: String) -> Unit,
    onToggleDockApp: (packageName: String) -> Unit = {},
    dockAppPackages: List<String> = emptyList(),
    onOpenAppInfo: (LauncherAppEntry) -> Unit,
    onOpenAppDrawer: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var arrangeMode by remember { mutableStateOf(false) }
    var activeFolderId by remember { mutableStateOf<String?>(null) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showPickAppForPage by remember { mutableStateOf(false) }
    var pinActionTarget by remember { mutableStateOf<HomeItem.AppPin?>(null) }

    val activeFolder = page.items.filterIsInstance<HomeItem.AppFolder>().firstOrNull { it.id == activeFolderId }
    val pageFolders = page.items.filterIsInstance<HomeItem.AppFolder>()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 124.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Page Header + Quick Controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = page.title,
                    color = OneUiColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (arrangeMode) "Drag icon onto icon to create folder" else "${page.items.size} items • Tap Organize to drag",
                    color = if (arrangeMode) OneUiColors.AiAccent else OneUiColors.TextSecondary,
                    fontSize = 11.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (page.items.isNotEmpty()) {
                    SmallLauncherChip(
                        label = if (arrangeMode) "Done" else "Organize",
                        color = if (arrangeMode) OneUiColors.CallOutgoingGreen else OneUiColors.AiAccent
                    ) { arrangeMode = !arrangeMode }
                }
                SmallLauncherChip("+ App", OneUiColors.SimBlue) { showPickAppForPage = true }
                SmallLauncherChip("+ Folder", OneUiColors.TextPrimary) { showNewFolderDialog = true }
            }
        }

        AnimatedVisibility(visible = arrangeMode) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF171A2B),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Color(0xFF3A4170), RoundedCornerShape(18.dp))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Drop center on app = Auto-Folder • Drop edge = Reorder",
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                    SmallLauncherChip("+ Page", OneUiColors.SimBlue) { onAddPage() }
                }
            }
        }

        if (page.items.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = OneUiColors.CardSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(26.dp))
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Your Launcher App Page",
                        color = OneUiColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Pin your favorite apps here, drag icons together to create One UI folders, or open the App Drawer.",
                        color = OneUiColors.TextSecondary,
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showPickAppForPage = true }, shape = RoundedCornerShape(16.dp)) {
                            Text("+ Pin App")
                        }
                        OutlinedButton(onClick = onOpenAppDrawer, shape = RoundedCornerShape(16.dp)) {
                            Text("All Apps")
                        }
                    }
                    if (canRemovePage) {
                        TextButton(onClick = { onRemovePage(pageIndex) }) {
                            Text("Delete This Empty Page", color = OneUiColors.CallMissedRed, fontSize = 12.sp)
                        }
                    }
                }
            }
        } else {
            // Interactive 4-Column Drag-and-Drop App & Folder Grid
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = OneUiColors.CardSurface.copy(alpha = 0.86f),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = if (arrangeMode) 1.5.dp else 1.dp,
                        color = if (arrangeMode) Color(0xFF6366F1).copy(alpha = 0.7f) else OneUiColors.Hairline,
                        shape = RoundedCornerShape(26.dp)
                    )
            ) {
                val latestItems by rememberUpdatedState(page.items)
                var draggingId by remember { mutableStateOf<String?>(null) }
                var dragDx by remember { mutableFloatStateOf(0f) }
                var dragDy by remember { mutableFloatStateOf(0f) }
                var hoverMergeTargetId by remember { mutableStateOf<String?>(null) }
                var hoverDropFolderId by remember { mutableStateOf<String?>(null) }

                val cols = 4
                val cellHeightDp = 82.dp
                val rowsCount = ((page.items.size + cols - 1) / cols).coerceAtLeast(1)

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 14.dp)
                ) {
                    val gridMaxWidthDp = maxWidth
                    val cellWidthDp = gridMaxWidthDp / cols
                    val cellWidthPx = with(density) { cellWidthDp.toPx() }
                    val cellHeightPx = with(density) { cellHeightDp.toPx() }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(cellHeightDp * rowsCount)
                    ) {
                        page.items.forEachIndexed { idx, item ->
                            key(item.id) {
                                val col = idx % cols
                                val row = idx / cols
                                val isDragging = draggingId == item.id
                                val isMergeTarget = hoverMergeTargetId == item.id
                                val isFolderDropTarget = hoverDropFolderId == item.id

                                val animX by animateDpAsState(
                                    targetValue = cellWidthDp * col,
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f),
                                    label = "appX_${item.id}"
                                )
                                val animY by animateDpAsState(
                                    targetValue = cellHeightDp * row,
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f),
                                    label = "appY_${item.id}"
                                )
                                val scale by animateFloatAsState(
                                    targetValue = when {
                                        isDragging -> 1.10f
                                        isMergeTarget || isFolderDropTarget -> 1.07f
                                        else -> 1f
                                    },
                                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
                                    label = "appScale_${item.id}"
                                )

                                Box(
                                    modifier = Modifier
                                        .zIndex(if (isDragging) 20f else 1f)
                                        .offset(x = animX, y = animY)
                                        .offset {
                                            if (isDragging) IntOffset(dragDx.roundToInt(), dragDy.roundToInt())
                                            else IntOffset.Zero
                                        }
                                        .width(cellWidthDp)
                                        .height(cellHeightDp)
                                        .scale(scale)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(
                                            when {
                                                isMergeTarget -> OneUiColors.AiAccent.copy(alpha = 0.24f)
                                                isFolderDropTarget -> OneUiColors.CallOutgoingGreen.copy(alpha = 0.24f)
                                                else -> Color.Transparent
                                            }
                                        )
                                        .border(
                                            width = if (isMergeTarget || isFolderDropTarget) 1.6.dp else 0.dp,
                                            color = when {
                                                isMergeTarget -> OneUiColors.AiAccent
                                                isFolderDropTarget -> OneUiColors.CallOutgoingGreen
                                                else -> Color.Transparent
                                            },
                                            shape = RoundedCornerShape(18.dp)
                                        )
                                        .then(
                                            if (arrangeMode) {
                                                Modifier.pointerInput(item.id, arrangeMode) {
                                                    detectDragGestures(
                                                        onDragStart = {
                                                            draggingId = item.id
                                                            dragDx = 0f
                                                            dragDy = 0f
                                                            hoverMergeTargetId = null
                                                            hoverDropFolderId = null
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        },
                                                        onDragCancel = {
                                                            draggingId = null
                                                            dragDx = 0f
                                                            dragDy = 0f
                                                            hoverMergeTargetId = null
                                                            hoverDropFolderId = null
                                                        },
                                                        onDragEnd = {
                                                            val mTarget = hoverMergeTargetId
                                                            val fTarget = hoverDropFolderId
                                                            if (item is HomeItem.AppPin && mTarget != null) {
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                onMergePinsToFolder(pageIndex, item.id, mTarget)
                                                            } else if (item is HomeItem.AppPin && fTarget != null) {
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                onMovePinToFolder(pageIndex, item.id, fTarget)
                                                            }
                                                            draggingId = null
                                                            dragDx = 0f
                                                            dragDy = 0f
                                                            hoverMergeTargetId = null
                                                            hoverDropFolderId = null
                                                        },
                                                        onDrag = { change, amount ->
                                                            change.consume()
                                                            dragDx += amount.x
                                                            dragDy += amount.y

                                                            val curIdx = latestItems.indexOfFirst { it.id == item.id }
                                                            if (curIdx < 0) return@detectDragGestures
                                                            val baseX = (curIdx % cols) * cellWidthPx
                                                            val baseY = (curIdx / cols) * cellHeightPx
                                                            val centerX = baseX + dragDx + cellWidthPx / 2f
                                                            val centerY = baseY + dragDy + cellHeightPx / 2f

                                                            val targetCol = (centerX / cellWidthPx).toInt().coerceIn(0, cols - 1)
                                                            val targetRow = (centerY / cellHeightPx).toInt().coerceAtLeast(0)
                                                            val targetIdx = targetRow * cols + targetCol
                                                            val targetItem = latestItems.getOrNull(targetIdx)

                                                            if (targetItem != null && targetItem.id != item.id) {
                                                                val targetCenterX = targetCol * cellWidthPx + cellWidthPx / 2f
                                                                val targetCenterY = targetRow * cellHeightPx + cellHeightPx / 2f
                                                                val inCenterZone = abs(centerX - targetCenterX) < cellWidthPx * 0.28f &&
                                                                    abs(centerY - targetCenterY) < cellHeightPx * 0.28f

                                                                if (item is HomeItem.AppPin && targetItem is HomeItem.AppFolder && inCenterZone) {
                                                                    hoverDropFolderId = targetItem.id
                                                                    hoverMergeTargetId = null
                                                                } else if (item is HomeItem.AppPin && targetItem is HomeItem.AppPin && inCenterZone) {
                                                                    hoverMergeTargetId = targetItem.id
                                                                    hoverDropFolderId = null
                                                                } else {
                                                                    hoverMergeTargetId = null
                                                                    hoverDropFolderId = null
                                                                    // Live reorder swap
                                                                    val targetBaseX = targetCol * cellWidthPx
                                                                    val targetBaseY = targetRow * cellHeightPx
                                                                    dragDx -= (targetBaseX - baseX)
                                                                    dragDy -= (targetBaseY - baseY)
                                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                    onReorderItems(pageIndex, item.id, targetItem.id)
                                                                }
                                                            } else {
                                                                hoverMergeTargetId = null
                                                                hoverDropFolderId = null
                                                            }
                                                        }
                                                    )
                                                }
                                            } else Modifier
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when (item) {
                                        is HomeItem.AppPin -> {
                                            val entry = item.toLauncherEntry()
                                            AppIconTile(
                                                app = entry,
                                                firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                                isBypassed = item.packageName in firewallBypassPackages,
                                                isAppLocked = item.packageName in privacyConfig.lockedPackages,
                                                notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[item.packageName]?.count ?: 0 else 0,
                                                iconShape = iconShape,
                                                loadIcon = loadIcon,
                                                onClick = { if (!arrangeMode) onLaunchApp(entry) },
                                                onLongClick = {
                                                    if (!arrangeMode) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        pinActionTarget = item
                                                    }
                                                }
                                            )
                                        }

                                        is HomeItem.AppFolder -> {
                                            FolderIconTile(
                                                folder = item,
                                                iconShape = iconShape,
                                                loadIcon = loadIcon,
                                                onClick = { if (!arrangeMode) activeFolderId = item.id },
                                                onLongClick = {
                                                    if (!arrangeMode) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        activeFolderId = item.id
                                                    }
                                                }
                                            )
                                        }
                                    }

                                    // Remove badge in Organize mode
                                    if (arrangeMode && !isDragging) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(top = 2.dp, end = 4.dp)
                                                .size(20.dp)
                                                .clip(CircleShape)
                                                .background(OneUiColors.CallMissedRed.copy(alpha = 0.88f))
                                                .clickable { onRemoveItem(pageIndex, item.id) },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text("−", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (canRemovePage) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { onRemovePage(pageIndex) }) {
                        Text("Remove page «${page.title}»", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                }
            }
        }
    }

    // Create Folder Dialog
    if (showNewFolderDialog) {
        var title by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            containerColor = OneUiColors.CardSurface,
            title = { Text("New App Folder", color = OneUiColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Folder name (e.g. Social, Tools)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onCreateFolder(pageIndex, title.ifBlank { "Folder" })
                    showNewFolderDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Pick App to Pin to Page
    if (showPickAppForPage) {
        AppPickerModal(
            title = "Pin App to ${page.title}",
            apps = allApps,
            iconShape = iconShape,
            loadIcon = loadIcon,
            onDismiss = { showPickAppForPage = false },
            onSelect = { app ->
                onPinAppToPage(pageIndex, app)
                showPickAppForPage = false
            }
        )
    }

    // One UI Expanded Folder Modal
    activeFolder?.let { folder ->
        AppFolderDialog(
            folder = folder,
            allApps = allApps,
            iconShape = iconShape,
            firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
            firewallBypassPackages = firewallBypassPackages,
            loadIcon = loadIcon,
            onDismiss = { activeFolderId = null },
            onLaunchApp = { app ->
                activeFolderId = null
                onLaunchApp(app)
            },
            onRename = { newTitle -> onRenameFolder(pageIndex, folder.id, newTitle) },
            onAddApp = { app -> onAddAppToFolder(pageIndex, folder.id, app) },
            onRemoveApp = { compKey -> onRemoveAppFromFolder(pageIndex, folder.id, compKey) },
            onDeleteFolder = {
                activeFolderId = null
                onRemoveItem(pageIndex, folder.id)
            }
        )
    }

    // Ultra-Modern Glassmorphic Action Sheet on Long-Press
    pinActionTarget?.let { pin ->
        val entry = pin.toLauncherEntry()
        ModernAppActionSheet(
            app = entry,
            iconShape = iconShape,
            isPinnedToHome = true,
            isInHybridDock = pin.packageName in dockAppPackages,
            isHidden = pin.packageName in privacyConfig.hiddenPackages,
            isAppLocked = pin.packageName in privacyConfig.lockedPackages,
            isVaultLocked = false,
            isBypassedFirewall = pin.packageName in firewallBypassPackages,
            notificationBadge = notificationBadges[pin.packageName],
            availableFolders = pageFolders,
            showOrganizeAction = true,
            showUnpinInsteadOfUninstall = true,
            loadIcon = loadIcon,
            onDismiss = { pinActionTarget = null },
            onLaunch = {
                pinActionTarget = null
                onLaunchApp(entry)
            },
            onToggleDock = { onToggleDockApp(pin.packageName) },
            onToggleFirewall = { onToggleFirewallBypass(pin.packageName) },
            onStartOrganize = {
                pinActionTarget = null
                arrangeMode = true
            },
            onMoveToFolder = { fldId ->
                onMovePinToFolder(pageIndex, pin.id, fldId)
                pinActionTarget = null
            },
            onAppInfo = {
                pinActionTarget = null
                onOpenAppInfo(entry)
            },
            onPrimaryRemove = {
                onRemoveItem(pageIndex, pin.id)
                pinActionTarget = null
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderIconTile(
    folder: HomeItem.AppFolder,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = remember(iconShape) { iconShape.toComposeShape() }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(shape)
                .background(OneUiColors.CardElevated)
                .border(1.dp, OneUiColors.IslandBorder, shape)
                .padding(4.dp)
        ) {
            val preview = folder.apps.take(9)
            if (preview.isEmpty()) {
                Text("+", color = OneUiColors.TextSecondary, fontSize = 16.sp, modifier = Modifier.align(Alignment.Center))
            } else {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (r in 0..2) {
                        Row(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            for (c in 0..2) {
                                val pin = preview.getOrNull(r * 3 + c)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(3.5.dp))
                                        .background(if (pin != null) appFallbackColor(pin.label).copy(alpha = 0.25f) else Color.Transparent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (pin != null) {
                                        val entry = pin.toLauncherEntry()
                                        val bmp by produceState<ImageBitmap?>(null, pin.componentKey) {
                                            value = withContext(Dispatchers.IO) { loadIcon(entry) }
                                        }
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp!!,
                                                contentDescription = pin.label,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Text(pin.label.take(1).uppercase(), color = OneUiColors.TextPrimary, fontSize = 6.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = folder.title,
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
private fun AppFolderDialog(
    folder: HomeItem.AppFolder,
    allApps: List<LauncherAppEntry>,
    iconShape: LauncherIconShape,
    firewallRunning: Boolean,
    firewallBypassPackages: Set<String>,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onDismiss: () -> Unit,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onRename: (String) -> Unit,
    onAddApp: (LauncherAppEntry) -> Unit,
    onRemoveApp: (String) -> Unit,
    onDeleteFolder: () -> Unit
) {
    var editingName by remember { mutableStateOf(false) }
    var draftName by remember(folder.title) { mutableStateOf(folder.title) }
    var showAddPicker by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = Color(0xEE16171E),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(30.dp))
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
                    if (editingName) {
                        OutlinedTextField(
                            value = draftName,
                            onValueChange = { draftName = it },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            onRename(draftName)
                            editingName = false
                        }) { Text("Save") }
                    } else {
                        Text(
                            text = folder.title,
                            color = OneUiColors.TextPrimary,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { editingName = true }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallLauncherChip("+ Add", OneUiColors.SimBlue) { showAddPicker = true }
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(OneUiColors.CardElevated)
                                    .clickable(onClick = onDismiss),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("✕", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                            }
                        }
                    }
                }

                HorizontalDivider(color = OneUiColors.Hairline)

                if (folder.apps.isEmpty()) {
                    Text(
                        text = "Folder is empty. Tap + Add to place apps inside.",
                        color = OneUiColors.TextSecondary,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(vertical = 18.dp)
                    )
                } else {
                    val liveByKey = remember(allApps) { allApps.associateBy { it.componentKey } }
                    val rankedPins = remember(folder.apps, liveByKey) {
                        folder.apps
                            .map { pin -> pin to (liveByKey[pin.componentKey]?.launchCount ?: 0) }
                            .sortedByDescending { it.second }
                    }
                    val maxLaunches = rankedPins.maxOfOrNull { it.second } ?: 0
                    val largePins = rankedPins.filter { HuffmanSubtreeEngine.resolveScaleForUsage(it.second, maxLaunches) == AppVisualScale.LARGE }
                    val mediumPins = rankedPins.filter { HuffmanSubtreeEngine.resolveScaleForUsage(it.second, maxLaunches) == AppVisualScale.MEDIUM }
                    val compactPins = rankedPins.filter { HuffmanSubtreeEngine.resolveScaleForUsage(it.second, maxLaunches) == AppVisualScale.COMPACT }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (largePins.isNotEmpty()) {
                            largePins.chunked(2).forEach { rowPins ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rowPins.forEach { (pin, _) ->
                                        val entry = liveByKey[pin.componentKey] ?: pin.toLauncherEntry()
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = OneUiColors.AccentPrimary.copy(alpha = 0.14f),
                                            modifier = Modifier
                                                .weight(1f)
                                                .border(1.dp, OneUiColors.AccentPrimary.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
                                        ) {
                                            AppIconTile(
                                                app = entry,
                                                firewallRunning = firewallRunning,
                                                isBypassed = pin.packageName in firewallBypassPackages,
                                                iconShape = iconShape,
                                                iconSize = 52.dp,
                                                loadIcon = loadIcon,
                                                onClick = { onLaunchApp(entry) },
                                                onLongClick = { onRemoveApp(pin.componentKey) },
                                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                            )
                                        }
                                    }
                                    if (rowPins.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                        if (mediumPins.isNotEmpty()) {
                            mediumPins.chunked(3).forEach { rowPins ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    rowPins.forEach { (pin, _) ->
                                        val entry = liveByKey[pin.componentKey] ?: pin.toLauncherEntry()
                                        AppIconTile(
                                            app = entry,
                                            firewallRunning = firewallRunning,
                                            isBypassed = pin.packageName in firewallBypassPackages,
                                            iconShape = iconShape,
                                            iconSize = 42.dp,
                                            loadIcon = loadIcon,
                                            onClick = { onLaunchApp(entry) },
                                            onLongClick = { onRemoveApp(pin.componentKey) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(3 - rowPins.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                        if (compactPins.isNotEmpty()) {
                            val cols = if (largePins.isNotEmpty()) 4 else 3
                            val sz = if (largePins.isNotEmpty()) 34.dp else 40.dp
                            compactPins.chunked(cols).forEach { rowPins ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    rowPins.forEach { (pin, _) ->
                                        val entry = liveByKey[pin.componentKey] ?: pin.toLauncherEntry()
                                        AppIconTile(
                                            app = entry,
                                            firewallRunning = firewallRunning,
                                            isBypassed = pin.packageName in firewallBypassPackages,
                                            iconShape = iconShape,
                                            iconSize = sz,
                                            loadIcon = loadIcon,
                                            onClick = { onLaunchApp(entry) },
                                            onLongClick = { onRemoveApp(pin.componentKey) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(cols - rowPins.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                    Text(
                        text = "Frequently used apps grow larger • Long-press to remove • Tap title to rename",
                        color = OneUiColors.TextSecondary,
                        fontSize = 10.5.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onDeleteFolder) {
                        Text("Delete Folder", color = OneUiColors.CallMissedRed, fontSize = 12.sp)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Done", color = OneUiColors.TextPrimary, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }

    if (showAddPicker) {
        AppPickerModal(
            title = "Add App to ${folder.title}",
            apps = allApps,
            iconShape = iconShape,
            loadIcon = loadIcon,
            onDismiss = { showAddPicker = false },
            onSelect = { app ->
                onAddApp(app)
                showAddPicker = false
            }
        )
    }
}

@Composable
private fun AppPickerModal(
    title: String,
    apps: List<LauncherAppEntry>,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onDismiss: () -> Unit,
    onSelect: (LauncherAppEntry) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val shape = remember(iconShape) { iconShape.toComposeShape() }
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter { it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = Color(0xFF15161B),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 32.dp)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(26.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(480.dp)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(title, color = OneUiColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = onDismiss) { Text("Close") }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Filter apps...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filtered, key = { it.componentKey }) { app ->
                        val bmp by produceState<ImageBitmap?>(null, app.componentKey) {
                            value = withContext(Dispatchers.IO) { loadIcon(app) }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelect(app) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp!!,
                                    contentDescription = app.label,
                                    modifier = Modifier.size(34.dp).clip(shape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(shape)
                                        .background(appFallbackColor(app.label).copy(alpha = 0.25f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(app.label.take(1).uppercase(), color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, color = OneUiColors.TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(app.packageName, color = OneUiColors.TextSecondary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text("+ Pin", color = OneUiColors.SimBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallLauncherChip(label: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun PopupRow(label: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(OneUiColors.CardElevated)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
