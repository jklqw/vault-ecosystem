package ir.jklqw.vaultsync.ui.screens.drive

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.DriveFileFilter
import ir.jklqw.vaultsync.core.model.DriveFileManagerLogic
import ir.jklqw.vaultsync.core.model.DriveSortField
import ir.jklqw.vaultsync.core.model.DriveViewMode
import ir.jklqw.vaultsync.core.model.SyncBoardDocType
import ir.jklqw.vaultsync.core.model.SyncBoardDocument
import ir.jklqw.vaultsync.core.model.VaultDriveFolder
import ir.jklqw.vaultsync.ui.screens.EmptyOneUiCard
import ir.jklqw.vaultsync.ui.components.D2IconGlyph
import ir.jklqw.vaultsync.ui.components.D2VectorIcon
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Full Encrypted File Manager view (MaterialFiles / Fossify File Manager inspired):
 * - Folder navigation with clickable Breadcrumbs & system Back support
 * - Search, Filter by file type, Sort (Name/Date/Size/Type + asc/desc), List/Grid toggle
 * - Multi-select bar for Move, Rename, Export/Decrypt to device, Delete
 * - Multi-action FAB for Upload File, New Folder, New Markdown File
 * - Inline Preview modal for Text/Markdown/CSV/Images
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DriveFileManagerView(
    folders: List<VaultDriveFolder>,
    files: List<SyncBoardDocument>,
    currentPath: String,
    onChangePath: (String) -> Unit,
    onPickUploadFile: (targetFolder: String) -> Unit,
    onCreateFolder: (name: String, parentPath: String) -> Unit,
    onCreateQuickFile: (title: String, content: String, folderPath: String) -> Unit,
    onRenameFile: (docId: String, newTitle: String) -> Unit,
    onMoveFiles: (docIds: List<String>, targetFolder: String) -> Unit,
    onDeleteItems: (ids: List<String>) -> Unit,
    onExportDecryptedFile: (docId: String, suggestedName: String) -> Unit,
    headerContent: @Composable () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var viewMode by remember { mutableStateOf(DriveViewMode.LIST) }
    var sortBy by remember { mutableStateOf(DriveSortField.DATE) }
    var sortAsc by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(DriveFileFilter.ALL) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    var showFabMenu by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SyncBoardDocument?>(null) }
    var previewDoc by remember { mutableStateOf<SyncBoardDocument?>(null) }

    val inSelectionMode = selectedIds.isNotEmpty()
    val breadcrumbs = remember(currentPath) { DriveFileManagerLogic.buildBreadcrumbs(currentPath) }
    val visibleFolders = remember(folders, currentPath, searchQuery) {
        DriveFileManagerLogic.foldersInPath(folders, currentPath, searchQuery)
    }
    val visibleFiles = remember(files, currentPath, searchQuery, filter, sortBy, sortAsc) {
        DriveFileManagerLogic.filesInPath(files, currentPath, searchQuery, filter, sortBy, sortAsc)
    }
    val allFolderPaths = remember(folders) { DriveFileManagerLogic.allAvailableFolderPaths(folders) }

    BackHandler(enabled = inSelectionMode || currentPath != "/") {
        if (inSelectionMode) {
            selectedIds = emptySet()
        } else {
            onChangePath(DriveFileManagerLogic.parentOf(currentPath))
        }
    }

    fun toggleSelect(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(OneUiColors.OledBlack),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 148.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { headerContent() }

            // Multi-select contextual action bar
            item {
                AnimatedVisibility(visible = inSelectionMode) {
                    val selectedFiles = files.filter { it.id in selectedIds }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFF172036),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, OneUiColors.SimBlue.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${selectedIds.size} selected",
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                TextButton(onClick = { selectedIds = emptySet() }) {
                                    Text("Cancel", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (selectedFiles.size == 1) {
                                    ActionChip("Rename", OneUiColors.TextPrimary, Modifier.weight(1f)) {
                                        renameTarget = selectedFiles.first()
                                    }
                                    ActionChip("Export", OneUiColors.CallOutgoingGreen, Modifier.weight(1f)) {
                                        val f = selectedFiles.first()
                                        onExportDecryptedFile(f.id, f.title)
                                        selectedIds = emptySet()
                                    }
                                }
                                if (selectedFiles.isNotEmpty()) {
                                    ActionChip("Move", OneUiColors.SimBlue, Modifier.weight(1f)) {
                                        showMoveDialog = true
                                    }
                                }
                                ActionChip("Delete", OneUiColors.CallMissedRed, Modifier.weight(1f)) {
                                    onDeleteItems(selectedIds.toList())
                                    selectedIds = emptySet()
                                }
                            }
                        }
                    }
                }
            }

            // Search pill + List/Grid toggle + Sort toggle
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color(0xFF1A1B1F))
                            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(22.dp))
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text("Search files & folders...", color = OneUiColors.TextSecondary, fontSize = 13.5.sp)
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 13.5.sp),
                                cursorBrush = SolidColor(OneUiColors.SimBlue),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Text(
                                "✕",
                                color = OneUiColors.TextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clickable { searchQuery = "" }
                                    .padding(4.dp)
                            )
                        }
                    }

                    // View mode toggle (List / Grid)
                    Box(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(OneUiColors.CardSurface)
                            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(16.dp))
                            .clickable {
                                viewMode = if (viewMode == DriveViewMode.LIST) DriveViewMode.GRID else DriveViewMode.LIST
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (viewMode == DriveViewMode.LIST) "Grid" else "List",
                            color = OneUiColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Breadcrumb Trail
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    breadcrumbs.forEachIndexed { idx, crumb ->
                        val isCurrent = idx == breadcrumbs.lastIndex
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isCurrent) OneUiColors.IslandActivePill else OneUiColors.CardSurface)
                                .clickable { onChangePath(crumb.path) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = crumb.label,
                                color = if (isCurrent) OneUiColors.TextPrimary else OneUiColors.TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                        if (!isCurrent) {
                            Text("/", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }

            // Filter & Sort Strip
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DriveFileFilter.entries.forEach { f ->
                        val active = f == filter
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (active) OneUiColors.SimBlue.copy(alpha = 0.25f) else OneUiColors.CardSurface)
                                .border(
                                    1.dp,
                                    if (active) OneUiColors.SimBlue else OneUiColors.Hairline,
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable { filter = f }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                f.label,
                                color = if (active) OneUiColors.SimBlue else OneUiColors.TextSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    // Sort cycle chip
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(OneUiColors.CardElevated)
                            .clickable {
                                val entries = DriveSortField.entries
                                val nextIdx = (entries.indexOf(sortBy) + 1) % entries.size
                                sortBy = entries[nextIdx]
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            "Sort: ${sortBy.label}",
                            color = OneUiColors.TextPrimary,
                            fontSize = 11.5.sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(OneUiColors.CardElevated)
                            .clickable { sortAsc = !sortAsc }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(
                            if (sortAsc) "↑" else "↓",
                            color = OneUiColors.TextPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Folders Section
            if (visibleFolders.isNotEmpty()) {
                item {
                    Text(
                        "Folders (${visibleFolders.size})",
                        color = OneUiColors.TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
                if (viewMode == DriveViewMode.GRID) {
                    val folderRows = visibleFolders.chunked(2)
                    folderRows.forEach { pair ->
                        item(key = "fgrid_${pair.joinToString { it.id }}") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { folder ->
                                    val selected = folder.id in selectedIds
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(if (selected) Color(0xFF1D2842) else OneUiColors.CardSurface)
                                            .border(
                                                1.dp,
                                                if (selected) OneUiColors.SimBlue else OneUiColors.Hairline,
                                                RoundedCornerShape(20.dp)
                                            )
                                            .combinedClickable(
                                                onClick = {
                                                    if (inSelectionMode) toggleSelect(folder.id)
                                                    else onChangePath(folder.fullPath)
                                                },
                                                onLongClick = { toggleSelect(folder.id) }
                                            )
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text("DIR", color = Color(0xFFF59E0B), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            folder.name,
                                            color = OneUiColors.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(folder.fullPath, color = OneUiColors.TextSecondary, fontSize = 10.5.sp, maxLines = 1)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    item {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                visibleFolders.forEachIndexed { idx, folder ->
                                    val selected = folder.id in selectedIds
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(if (selected) Color(0xFF1D2842) else Color.Transparent)
                                            .combinedClickable(
                                                onClick = {
                                                    if (inSelectionMode) toggleSelect(folder.id)
                                                    else onChangePath(folder.fullPath)
                                                },
                                                onLongClick = { toggleSelect(folder.id) }
                                            )
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color(0xFFF59E0B).copy(alpha = 0.18f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            D2VectorIcon(D2IconGlyph.FOLDER, Color(0xFFF59E0B), size = 20.dp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(folder.name, color = OneUiColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                                            Text(folder.fullPath, color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        Text("›", color = OneUiColors.TextSecondary, fontSize = 18.sp)
                                    }
                                    if (idx < visibleFolders.lastIndex) {
                                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 14.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Files Section
            if (visibleFiles.isEmpty() && visibleFolders.isEmpty()) {
                item {
                    EmptyOneUiCard(
                        title = if (currentPath == "/") "This vault folder is empty" else "Empty folder: $currentPath",
                        subtitle = "Tap + below to upload encrypted files from your phone, create a folder, or add a Markdown note."
                    )
                }
            } else if (visibleFiles.isNotEmpty()) {
                item {
                    Text(
                        "Files (${visibleFiles.size})",
                        color = OneUiColors.TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }

                if (viewMode == DriveViewMode.GRID) {
                    val fileRows = visibleFiles.chunked(2)
                    fileRows.forEach { pair ->
                        item(key = "grid_${pair.joinToString { it.id }}") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { doc ->
                                    val selected = doc.id in selectedIds
                                    val sizeLabel = DriveFileManagerLogic.formatBytes(DriveFileManagerLogic.estimateSizeBytes(doc))
                                    val badgeColor = fileBadgeColor(doc.type)
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(if (selected) Color(0xFF1D2842) else OneUiColors.CardSurface)
                                            .border(
                                                1.dp,
                                                if (selected) OneUiColors.SimBlue else OneUiColors.Hairline,
                                                RoundedCornerShape(20.dp)
                                            )
                                            .combinedClickable(
                                                onClick = {
                                                    if (inSelectionMode) toggleSelect(doc.id)
                                                    else previewDoc = doc
                                                },
                                                onLongClick = { toggleSelect(doc.id) }
                                            )
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(badgeColor.copy(alpha = 0.2f))
                                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                        ) {
                                            Text(doc.type.label.uppercase(), color = badgeColor, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text(
                                            doc.title,
                                            color = OneUiColors.TextPrimary,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text("$sizeLabel • AES-256", color = OneUiColors.TextSecondary, fontSize = 10.5.sp)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    item {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                visibleFiles.forEachIndexed { idx, doc ->
                                    val selected = doc.id in selectedIds
                                    val sizeLabel = DriveFileManagerLogic.formatBytes(DriveFileManagerLogic.estimateSizeBytes(doc))
                                    val badgeColor = fileBadgeColor(doc.type)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(if (selected) Color(0xFF1D2842) else Color.Transparent)
                                            .combinedClickable(
                                                onClick = {
                                                    if (inSelectionMode) toggleSelect(doc.id)
                                                    else previewDoc = doc
                                                },
                                                onLongClick = { toggleSelect(doc.id) }
                                            )
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(badgeColor.copy(alpha = 0.18f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                if (selected) "✓" else doc.type.label.take(3).uppercase(),
                                                color = if (selected) OneUiColors.SimBlue else badgeColor,
                                                fontSize = if (selected) 15.sp else 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                doc.title,
                                                color = OneUiColors.TextPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "$sizeLabel • ${doc.mimeType} • ${doc.folderPath}",
                                                color = OneUiColors.TextSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (idx < visibleFiles.lastIndex) {
                                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 14.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Expandable Multi-Action FAB above Bottom Morphing Island
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 86.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnimatedVisibility(visible = showFabMenu) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FabSubAction("Upload File") {
                        showFabMenu = false
                        onPickUploadFile(currentPath)
                    }
                    FabSubAction("New Folder") {
                        showFabMenu = false
                        showNewFolderDialog = true
                    }
                    FabSubAction("New Text / MD") {
                        showFabMenu = false
                        showNewFileDialog = true
                    }
                }
            }

            Surface(
                onClick = { showFabMenu = !showFabMenu },
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF4F46E5),
                shadowElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (showFabMenu) "✕" else "+",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (showFabMenu) "Close" else "Upload",
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    // New Folder Dialog
    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            containerColor = OneUiColors.CardSurface,
            title = { Text("New Encrypted Folder", color = OneUiColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Inside: $currentPath", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                    OutlinedTextField(
                        value = folderName,
                        onValueChange = { folderName = it },
                        label = { Text("Folder name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (folderName.isNotBlank()) {
                            onCreateFolder(folderName, currentPath)
                            showNewFolderDialog = false
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    // New Quick Text / Markdown File Dialog
    if (showNewFileDialog) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            containerColor = OneUiColors.CardSurface,
            title = { Text("New Encrypted File", color = OneUiColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Filename (e.g. notes.md)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text("Content") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (title.isNotBlank()) {
                            onCreateQuickFile(title, body, currentPath)
                            showNewFileDialog = false
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Rename Dialog
    renameTarget?.let { target ->
        var nextTitle by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = OneUiColors.CardSurface,
            title = { Text("Rename File", color = OneUiColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = nextTitle,
                    onValueChange = { nextTitle = it },
                    label = { Text("New name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (nextTitle.isNotBlank()) {
                            onRenameFile(target.id, nextTitle)
                            renameTarget = null
                            selectedIds = emptySet()
                        }
                    }
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    // Move Files Dialog
    if (showMoveDialog) {
        val fileIds = files.filter { it.id in selectedIds }.map { it.id }
        AlertDialog(
            onDismissRequest = { showMoveDialog = false },
            containerColor = OneUiColors.CardSurface,
            title = { Text("Move ${fileIds.size} file(s) to...", color = OneUiColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    allFolderPaths.forEach { path ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(OneUiColors.CardElevated)
                                .clickable {
                                    onMoveFiles(fileIds, path)
                                    showMoveDialog = false
                                    selectedIds = emptySet()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(if (path == "/") "/ (Root Drive)" else path, color = OneUiColors.TextPrimary, fontSize = 13.5.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoveDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Inline File Preview Dialog (Text / Markdown / CSV / Base64 Image)
    previewDoc?.let { doc ->
        Dialog(
            onDismissRequest = { previewDoc = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = Color(0xFF141519),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 28.dp)
                    .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(26.dp))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                doc.title,
                                color = OneUiColors.TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${doc.mimeType} • ${DriveFileManagerLogic.formatBytes(DriveFileManagerLogic.estimateSizeBytes(doc))} • ${doc.folderPath}",
                                color = OneUiColors.TextSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(OneUiColors.CardElevated)
                                .clickable { previewDoc = null },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("✕", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                        }
                    }

                    HorizontalDivider(color = OneUiColors.Hairline)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(OneUiColors.OledBlack)
                            .padding(12.dp)
                    ) {
                        val isBase64Img = doc.content.startsWith("base64:") && doc.mimeType.startsWith("image/")
                        if (isBase64Img) {
                            val bmp = remember(doc.id) {
                                runCatching {
                                    val raw = ZeroKnowledgeCrypto.fromBase64(doc.content.removePrefix("base64:"))
                                    BitmapFactory.decodeByteArray(raw, 0, raw.size)?.asImageBitmap()
                                }.getOrNull()
                            }
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = doc.title,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Text("Encrypted image preview unavailable.", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                            }
                        } else if (doc.content.startsWith("base64:")) {
                            Text(
                                "Encrypted binary file (${DriveFileManagerLogic.formatBytes(DriveFileManagerLogic.estimateSizeBytes(doc))}).\nUse Export below to decrypt locally.",
                                color = OneUiColors.TextSecondary,
                                fontSize = 13.sp
                            )
                        } else {
                            Text(
                                text = doc.content.ifBlank { "(Empty file)" },
                                color = OneUiColors.TextPrimary,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                modifier = Modifier.verticalScroll(rememberScrollState())
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                onExportDecryptedFile(doc.id, doc.title)
                                previewDoc = null
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Export / Decrypt", fontSize = 12.5.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                renameTarget = doc
                                previewDoc = null
                            },
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text("Rename", fontSize = 12.5.sp)
                        }
                        TextButton(
                            onClick = {
                                onDeleteItems(listOf(doc.id))
                                previewDoc = null
                            }
                        ) {
                            Text("Delete", color = OneUiColors.CallMissedRed, fontSize = 12.5.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionChip(
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = tint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun FabSubAction(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = OneUiColors.CardElevated,
        shadowElevation = 6.dp,
        modifier = Modifier.border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(14.dp))
    ) {
        Text(
            text = label,
            color = OneUiColors.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
        )
    }
}

private fun fileBadgeColor(type: SyncBoardDocType): Color = when (type) {
    SyncBoardDocType.MARKDOWN -> OneUiColors.AiAccent
    SyncBoardDocType.SHEET -> OneUiColors.CallOutgoingGreen
    SyncBoardDocType.DOC -> OneUiColors.SimBlue
    SyncBoardDocType.IMPORTED_FILE -> Color(0xFFF59E0B)
}
