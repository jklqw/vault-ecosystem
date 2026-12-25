package ir.jklqw.vaultsync.ui.screens.launcher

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.launcher.HomeAppPage
import ir.jklqw.vaultsync.core.launcher.HomeItem
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherPrivacyConfig
import ir.jklqw.vaultsync.core.launcher.PackageNotificationBadge
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Launcher Home App Page (Pages 1..N next to the Overview Bento Dashboard):
 * - 4-column grid of Pinned Apps and One UI rounded App Folders (with 2×2 mini-icon preview)
 * - Direct "+ App", "+ Folder", and "+ Page" actions
 * - Long-press any pinned app to Move into Folder, Toggle Firewall, Unpin, or App Info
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
    onAddPage: () -> Unit,
    onRemovePage: (pageIndex: Int) -> Unit,
    onToggleFirewallBypass: (packageName: String) -> Unit,
    onOpenAppInfo: (LauncherAppEntry) -> Unit,
    onOpenAppDrawer: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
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
        // Page header with quick add controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = page.title,
                    color = OneUiColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${page.items.size} items • Long-press to organize",
                    color = OneUiColors.TextSecondary,
                    fontSize = 11.5.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallLauncherChip("+ App", OneUiColors.SimBlue) { showPickAppForPage = true }
                SmallLauncherChip("+ Folder", OneUiColors.AiAccent) { showNewFolderDialog = true }
                SmallLauncherChip("+ Page", OneUiColors.TextPrimary) { onAddPage() }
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
                        text = "Pin your favorite apps here, create One UI folders, or open the App Drawer.",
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
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = OneUiColors.CardSurface.copy(alpha = 0.85f),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(26.dp))
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    page.items.chunked(4).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            rowItems.forEach { item ->
                                when (item) {
                                    is HomeItem.AppPin -> {
                                        val entry = item.toLauncherEntry()
                                        AppIconTile(
                                            app = entry,
                                            firewallRunning = firewallRunning && privacyConfig.showFirewallDots,
                                            isBypassed = item.packageName in firewallBypassPackages,
                                            isAppLocked = item.packageName in privacyConfig.lockedPackages,
                                            notificationCount = if (privacyConfig.showNotificationDots) notificationBadges[item.packageName]?.count ?: 0 else 0,
                                            loadIcon = loadIcon,
                                            onClick = { onLaunchApp(entry) },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                pinActionTarget = item
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }

                                    is HomeItem.AppFolder -> {
                                        FolderIconTile(
                                            folder = item,
                                            loadIcon = loadIcon,
                                            onClick = { activeFolderId = item.id },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                activeFolderId = item.id
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                            repeat(4 - rowItems.size) {
                                Spacer(Modifier.weight(1f))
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
            firewallRunning = firewallRunning,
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

    // Long-Press Pinned App Action Dialog
    pinActionTarget?.let { pin ->
        val entry = pin.toLauncherEntry()
        val isBypassed = pin.packageName in firewallBypassPackages
        AlertDialog(
            onDismissRequest = { pinActionTarget = null },
            containerColor = OneUiColors.CardSurface,
            title = { Text(pin.label, color = OneUiColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PopupRow("Open App", OneUiColors.TextPrimary) {
                        pinActionTarget = null
                        onLaunchApp(entry)
                    }
                    if (pageFolders.isNotEmpty()) {
                        Text("Move into Folder:", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                        pageFolders.forEach { fld ->
                            PopupRow("→ ${fld.title}", OneUiColors.AiAccent) {
                                onMovePinToFolder(pageIndex, pin.id, fld.id)
                                pinActionTarget = null
                            }
                        }
                    }
                    PopupRow(
                        if (isBypassed) "Firewall: Allowed (Tap to Restrict)" else "Firewall: Restricted (Tap to Allow)",
                        if (isBypassed) OneUiColors.CallOutgoingGreen else Color(0xFFF59E0B)
                    ) {
                        onToggleFirewallBypass(pin.packageName)
                    }
                    PopupRow("App Info", OneUiColors.TextPrimary) {
                        pinActionTarget = null
                        onOpenAppInfo(entry)
                    }
                    PopupRow("Unpin from Home", OneUiColors.CallMissedRed) {
                        onRemoveItem(pageIndex, pin.id)
                        pinActionTarget = null
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pinActionTarget = null }) { Text("Close") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderIconTile(
    folder: HomeItem.AppFolder,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // 2×2 Mini-icon folder preview squircle
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(OneUiColors.CardElevated)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(16.dp))
                .padding(5.dp)
        ) {
            val preview = folder.apps.take(4)
            if (preview.isEmpty()) {
                Text(
                    text = "+",
                    color = OneUiColors.TextSecondary,
                    fontSize = 18.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    for (r in 0..1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            for (c in 0..1) {
                                val pin = preview.getOrNull(r * 2 + c)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(if (pin != null) appFallbackColor(pin.label).copy(alpha = 0.28f) else Color.Transparent),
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
                                            Text(pin.label.take(1).uppercase(), color = OneUiColors.TextPrimary, fontSize = 8.sp, fontWeight = FontWeight.Bold)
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
    privacyConfig: LauncherPrivacyConfig = LauncherPrivacyConfig(),
    notificationBadges: Map<String, PackageNotificationBadge> = emptyMap(),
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
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        folder.apps.chunked(3).forEach { rowPins ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rowPins.forEach { pin ->
                                    val entry = pin.toLauncherEntry()
                                    AppIconTile(
                                        app = entry,
                                        firewallRunning = firewallRunning,
                                        isBypassed = pin.packageName in firewallBypassPackages,
                                        loadIcon = loadIcon,
                                        onClick = { onLaunchApp(entry) },
                                        onLongClick = { onRemoveApp(pin.componentKey) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(3 - rowPins.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    Text(
                        text = "Long-press an app to remove it from this folder • Tap title to rename",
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
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onDismiss: () -> Unit,
    onSelect: (LauncherAppEntry) -> Unit
) {
    var query by remember { mutableStateOf("") }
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
                                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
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
