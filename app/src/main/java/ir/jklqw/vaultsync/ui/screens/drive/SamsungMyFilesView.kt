package ir.jklqw.vaultsync.ui.screens.drive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.drive.DeviceStorageSummary
import ir.jklqw.vaultsync.core.drive.LocalFileItem
import ir.jklqw.vaultsync.core.drive.LocalStorageLogic
import ir.jklqw.vaultsync.core.drive.LocalStorageRepository
import ir.jklqw.vaultsync.core.model.SyncBoardDocument
import ir.jklqw.vaultsync.core.model.VaultDriveFolder
import ir.jklqw.vaultsync.ui.components.D2IconGlyph
import ir.jklqw.vaultsync.ui.components.D2VectorIcon
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class MyFilesDestination {
    HOME,
    INTERNAL_STORAGE,
    VAULT_DRIVE
}

/**
 * Samsung One UI 7 "My Files" Drive & Phone Storage Hub (Async IO + D2Studio Minimalist Vector Icons):
 * - Zero main-thread disk I/O (opening folders is instant via Dispatchers.IO + LRU cache)
 * - Proper minimalist vector icons for every category, storage device, folder & file type
 */
@Composable
fun SamsungMyFilesView(
    folders: List<VaultDriveFolder>,
    files: List<SyncBoardDocument>,
    currentVaultPath: String,
    galleryCount: Int,
    useOfflineMock: Boolean,
    onChangeVaultPath: (String) -> Unit,
    onPickUploadFile: (targetFolder: String) -> Unit,
    onCreateVaultFolder: (name: String, parentPath: String) -> Unit,
    onCreateQuickVaultFile: (title: String, content: String, folderPath: String) -> Unit,
    onRenameVaultFile: (docId: String, newTitle: String) -> Unit,
    onMoveVaultFiles: (docIds: List<String>, targetFolder: String) -> Unit,
    onDeleteVaultItems: (ids: List<String>) -> Unit,
    onExportDecryptedFile: (docId: String, suggestedName: String) -> Unit,
    onEncryptLocalFileToVault: (file: File, targetVaultFolder: String) -> Unit,
    onOpenGalleryTab: () -> Unit,
    onNotify: (String) -> Unit,
    topBarContent: @Composable () -> Unit
) {
    val context = LocalContext.current
    var destination by remember { mutableStateOf(MyFilesDestination.HOME) }
    val rootPath = remember { LocalStorageRepository.rootDirectory().absolutePath }
    var currentLocalPath by remember { mutableStateOf(rootPath) }
    var localRefreshNonce by remember { mutableIntStateOf(0) }
    var localSearchQuery by remember { mutableStateOf("") }
    var showHiddenLocal by remember { mutableStateOf(false) }
    var showNewLocalFolderDialog by remember { mutableStateOf(false) }
    var fileActionTarget by remember { mutableStateOf<LocalFileItem?>(null) }

    var hasStorageAccess by remember { mutableStateOf(LocalStorageRepository.hasFullStorageAccess(context)) }
    var storageSummary by remember { mutableStateOf(DeviceStorageSummary(rootPath, 0L, 0L, 0L)) }
    var rawLocalEntries by remember { mutableStateOf<List<LocalFileItem>>(emptyList()) }
    var isLoadingFolder by remember { mutableStateOf(false) }

    // Async StatFs load on IO thread
    LaunchedEffect(destination, localRefreshNonce) {
        hasStorageAccess = LocalStorageRepository.hasFullStorageAccess(context)
        storageSummary = withContext(Dispatchers.IO) {
            LocalStorageRepository.readStorageSummary()
        }
    }

    // Async non-blocking folder enumeration with instant cache hit
    LaunchedEffect(destination, currentLocalPath, showHiddenLocal, localRefreshNonce) {
        if (destination != MyFilesDestination.INTERNAL_STORAGE) return@LaunchedEffect
        val cached = LocalStorageRepository.getCachedDirectory(currentLocalPath, showHiddenLocal)
        if (cached != null) {
            rawLocalEntries = cached
            isLoadingFolder = false
        } else {
            isLoadingFolder = true
        }
        val force = localRefreshNonce > 0
        val loaded = withContext(Dispatchers.IO) {
            LocalStorageRepository.listDirectoryFast(
                path = currentLocalPath,
                showHidden = showHiddenLocal,
                forceRefresh = force
            )
        }
        rawLocalEntries = loaded
        isLoadingFolder = false
    }

    BackHandler(enabled = destination != MyFilesDestination.HOME) {
        when (destination) {
            MyFilesDestination.INTERNAL_STORAGE -> {
                if (currentLocalPath.trimEnd('/') != rootPath.trimEnd('/')) {
                    val parent = File(currentLocalPath).parent
                    currentLocalPath = if (parent != null && parent.startsWith(rootPath)) parent else rootPath
                } else {
                    destination = MyFilesDestination.HOME
                }
            }
            MyFilesDestination.VAULT_DRIVE -> {
                if (currentVaultPath != "/") onChangeVaultPath("/")
                else destination = MyFilesDestination.HOME
            }
            MyFilesDestination.HOME -> Unit
        }
    }

    when (destination) {
        MyFilesDestination.VAULT_DRIVE -> {
            DriveFileManagerView(
                folders = folders,
                files = files,
                currentPath = currentVaultPath,
                onChangePath = onChangeVaultPath,
                onPickUploadFile = onPickUploadFile,
                onCreateFolder = onCreateVaultFolder,
                onCreateQuickFile = onCreateQuickVaultFile,
                onRenameFile = onRenameVaultFile,
                onMoveFiles = onMoveVaultFiles,
                onDeleteItems = onDeleteVaultItems,
                onExportDecryptedFile = onExportDecryptedFile,
                headerContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        topBarContent()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { destination = MyFilesDestination.HOME }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                D2VectorIcon(D2IconGlyph.ARROW_LEFT, OneUiColors.AccentPrimary, size = 16.dp)
                                Text("My Files", color = OneUiColors.AccentPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                D2VectorIcon(D2IconGlyph.VAULT_SHIELD, OneUiColors.CallOutgoingGreen, size = 15.dp)
                                Text("Encrypted Vault", color = OneUiColors.CallOutgoingGreen, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            )
        }

        MyFilesDestination.INTERNAL_STORAGE -> {
            val entries = remember(rawLocalEntries, localSearchQuery) {
                if (localSearchQuery.isBlank()) rawLocalEntries
                else rawLocalEntries.filter { it.name.contains(localSearchQuery, ignoreCase = true) }
            }
            val crumbs = remember(rootPath, currentLocalPath) {
                LocalStorageLogic.buildBreadcrumbs(rootPath, currentLocalPath)
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(OneUiColors.OledBlack),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item { topBarContent() }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { destination = MyFilesDestination.HOME }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            D2VectorIcon(D2IconGlyph.ARROW_LEFT, OneUiColors.AccentPrimary, size = 16.dp)
                            Text("My Files", color = OneUiColors.AccentPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconActionPill(
                                glyph = if (showHiddenLocal) D2IconGlyph.EYE else D2IconGlyph.EYE_OFF,
                                label = "Hidden",
                                color = if (showHiddenLocal) OneUiColors.AccentPrimary else OneUiColors.TextSecondary
                            ) { showHiddenLocal = !showHiddenLocal }
                            IconActionPill(D2IconGlyph.FOLDER_PLUS, "New", OneUiColors.SimBlue) {
                                showNewLocalFolderDialog = true
                            }
                            IconActionPill(D2IconGlyph.REFRESH, "", OneUiColors.CallOutgoingGreen) {
                                LocalStorageRepository.clearCache(currentLocalPath)
                                localRefreshNonce += 1
                            }
                        }
                    }
                }

                // Breadcrumbs
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        crumbs.forEachIndexed { idx, c ->
                            val isLast = idx == crumbs.lastIndex
                            Text(
                                text = c.label,
                                color = if (isLast) OneUiColors.TextPrimary else OneUiColors.AccentPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        currentLocalPath = c.fullPath
                                        localSearchQuery = ""
                                    }
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                            if (!isLast) {
                                D2VectorIcon(D2IconGlyph.CHEVRON_RIGHT, OneUiColors.TextSecondary, size = 13.dp)
                            }
                        }
                    }
                }

                // Search bar inside Internal Storage
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(OneUiColors.CardSurface)
                            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(22.dp))
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        D2VectorIcon(D2IconGlyph.SEARCH, OneUiColors.TextSecondary, size = 16.dp)
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (localSearchQuery.isEmpty()) {
                                Text("Search in this folder...", color = OneUiColors.TextSecondary, fontSize = 13.5.sp)
                            }
                            BasicTextField(
                                value = localSearchQuery,
                                onValueChange = { localSearchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 14.sp),
                                cursorBrush = SolidColor(OneUiColors.AccentPrimary),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (localSearchQuery.isNotEmpty()) {
                            Text("✕", color = OneUiColors.TextSecondary, modifier = Modifier.clickable { localSearchQuery = "" }.padding(4.dp))
                        }
                    }
                }

                if (!hasStorageAccess) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = Color(0xFF1A1F33),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, OneUiColors.SimBlue.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
                        ) {
                            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Allow All Files Access", color = OneUiColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "Grant All Files Access so My Files can browse your phone's full root directory ($rootPath) and encrypt files directly into Vault Drive.",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                                Button(
                                    onClick = {
                                        LocalStorageRepository.openAllFilesAccessSettings(context)
                                        localRefreshNonce += 1
                                    },
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Text("Grant Access")
                                }
                            }
                        }
                    }
                }

                if (isLoadingFolder && entries.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(strokeWidth = 2.5.dp, color = OneUiColors.AccentPrimary, modifier = Modifier.size(28.dp))
                        }
                    }
                } else if (entries.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Folder is empty", color = OneUiColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(4.dp))
                                Text(currentLocalPath, color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                            }
                        }
                    }
                } else {
                    items(entries, key = { it.absolutePath }) { item ->
                        val tint = Color(item.kind.accentHex)
                        val glyph = D2IconGlyph.forLocalKind(item.kind)
                        val dateLabel = remember(item.lastModifiedMs) { LocalStorageLogic.formatModifiedDate(item.lastModifiedMs) }
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (item.isDirectory) {
                                        currentLocalPath = item.absolutePath
                                        localSearchQuery = ""
                                    } else {
                                        fileActionTarget = item
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(tint.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    D2VectorIcon(glyph = glyph, tint = tint, size = 21.dp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        color = OneUiColors.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (item.isDirectory) {
                                            if (dateLabel.isNotEmpty()) "Folder • $dateLabel" else "Folder"
                                        } else {
                                            val sz = LocalStorageLogic.formatBytes(item.sizeBytes)
                                            if (dateLabel.isNotEmpty()) "$sz • $dateLabel" else sz
                                        },
                                        color = OneUiColors.TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                                if (!item.isDirectory) {
                                    IconActionPill(D2IconGlyph.LOCK, "Encrypt", OneUiColors.CallOutgoingGreen) {
                                        onEncryptLocalFileToVault(File(item.absolutePath), currentVaultPath)
                                    }
                                } else {
                                    D2VectorIcon(D2IconGlyph.CHEVRON_RIGHT, OneUiColors.TextSecondary, size = 16.dp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // ====================================================================
        // SAMSUNG ONE UI 7 "MY FILES" HOME HUB (with D2Studio Minimalist Icons)
        // ====================================================================
        MyFilesDestination.HOME -> {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(OneUiColors.OledBlack),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item { topBarContent() }

                // Samsung My Files Category Grid (2 rows × 3 glass cards with crisp D2 vector icons)
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Categories",
                            color = OneUiColors.TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 6.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(28.dp))
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    MyFilesCategoryTile(D2IconGlyph.IMAGE, "Images", "$galleryCount vault", Color(0xFF34C759), Modifier.weight(1f)) {
                                        currentLocalPath = LocalStorageRepository.quickCategoryPath("dcim")
                                        destination = MyFilesDestination.INTERNAL_STORAGE
                                    }
                                    MyFilesCategoryTile(D2IconGlyph.VIDEO, "Videos", "Movies", Color(0xFFA855F7), Modifier.weight(1f)) {
                                        currentLocalPath = LocalStorageRepository.quickCategoryPath("videos")
                                        destination = MyFilesDestination.INTERNAL_STORAGE
                                    }
                                    MyFilesCategoryTile(D2IconGlyph.AUDIO, "Audio", "Music", Color(0xFFEC407A), Modifier.weight(1f)) {
                                        currentLocalPath = LocalStorageRepository.quickCategoryPath("audio")
                                        destination = MyFilesDestination.INTERNAL_STORAGE
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    MyFilesCategoryTile(D2IconGlyph.DOCUMENT, "Documents", "Docs", Color(0xFF3B82F6), Modifier.weight(1f)) {
                                        currentLocalPath = LocalStorageRepository.quickCategoryPath("documents")
                                        destination = MyFilesDestination.INTERNAL_STORAGE
                                    }
                                    MyFilesCategoryTile(D2IconGlyph.DOWNLOAD, "Downloads", "Local", Color(0xFFF59E0B), Modifier.weight(1f)) {
                                        currentLocalPath = LocalStorageRepository.quickCategoryPath("downloads")
                                        destination = MyFilesDestination.INTERNAL_STORAGE
                                    }
                                    MyFilesCategoryTile(D2IconGlyph.VAULT_SHIELD, "Vault", "${files.size} files", Color(0xFF06B6D4), Modifier.weight(1f)) {
                                        destination = MyFilesDestination.VAULT_DRIVE
                                    }
                                }
                            }
                        }
                    }
                }

                // Storage Locations Section
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Storage Locations",
                            color = OneUiColors.TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 6.dp)
                        )

                        // Card 1: Phone Internal Storage (/storage/emulated/0)
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, OneUiColors.SimBlue.copy(alpha = 0.35f), RoundedCornerShape(28.dp))
                                .clickable {
                                    currentLocalPath = rootPath
                                    destination = MyFilesDestination.INTERNAL_STORAGE
                                }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Brush.horizontalGradient(listOf(OneUiColors.SimBlue.copy(alpha = 0.14f), Color.Transparent)))
                                    .padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(OneUiColors.SimBlue.copy(alpha = 0.2f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            D2VectorIcon(D2IconGlyph.SMARTPHONE, OneUiColors.SimBlue, size = 22.dp)
                                        }
                                        Column {
                                            Text("Internal Storage", color = OneUiColors.TextPrimary, fontSize = 16.5.sp, fontWeight = FontWeight.Bold)
                                            Text(rootPath, color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                        }
                                    }
                                    D2VectorIcon(D2IconGlyph.CHEVRON_RIGHT, OneUiColors.SimBlue, size = 18.dp)
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(OneUiColors.CardElevated)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(storageSummary.usedRatio.coerceIn(0.04f, 1f))
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(OneUiColors.SimBlue)
                                    )
                                }

                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        text = "${LocalStorageLogic.formatBytes(storageSummary.usedBytes)} / ${LocalStorageLogic.formatBytes(storageSummary.totalBytes)}",
                                        color = OneUiColors.TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "${LocalStorageLogic.formatBytes(storageSummary.freeBytes)} free",
                                        color = OneUiColors.CallOutgoingGreen,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }

                        // Card 2: Encrypted Zero-Knowledge Vault Drive
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, OneUiColors.CallOutgoingGreen.copy(alpha = 0.38f), RoundedCornerShape(28.dp))
                                .clickable { destination = MyFilesDestination.VAULT_DRIVE }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Brush.horizontalGradient(listOf(OneUiColors.CallOutgoingGreen.copy(alpha = 0.14f), Color.Transparent)))
                                    .padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(OneUiColors.CallOutgoingGreen.copy(alpha = 0.2f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            D2VectorIcon(D2IconGlyph.CLOUD_LOCK, OneUiColors.CallOutgoingGreen, size = 22.dp)
                                        }
                                        Column {
                                            Text("Encrypted Vault Drive", color = OneUiColors.TextPrimary, fontSize = 16.5.sp, fontWeight = FontWeight.Bold)
                                            Text(
                                                text = if (useOfflineMock) "AES-256-GCM • Local Encrypted Vault" else "AES-256-GCM • Pinned E2EE Cloud",
                                                color = OneUiColors.TextSecondary,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                    D2VectorIcon(D2IconGlyph.CHEVRON_RIGHT, OneUiColors.CallOutgoingGreen, size = 18.dp)
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${files.size} encrypted files • ${folders.size} folders", color = OneUiColors.TextPrimary, fontSize = 12.sp)
                                    Text("Zero-Knowledge", color = OneUiColors.CallOutgoingGreen, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onPickUploadFile(currentVaultPath) },
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                D2VectorIcon(D2IconGlyph.UPLOAD, OneUiColors.TextPrimary, size = 15.dp)
                                Spacer(Modifier.size(6.dp))
                                Text("Import File", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = onOpenGalleryTab,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                D2VectorIcon(D2IconGlyph.GALLERY, OneUiColors.TextPrimary, size = 15.dp)
                                Spacer(Modifier.size(6.dp))
                                Text("Gallery ($galleryCount)", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewLocalFolderDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewLocalFolderDialog = false },
            containerColor = OneUiColors.CardSurface,
            title = { Text("New Folder in Phone Storage", color = OneUiColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (LocalStorageRepository.createFolder(currentLocalPath, name)) {
                        localRefreshNonce += 1
                        onNotify("Created folder «$name»")
                    } else {
                        onNotify("Could not create folder (check All Files Access)")
                    }
                    showNewLocalFolderDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewLocalFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    fileActionTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { fileActionTarget = null },
            containerColor = OneUiColors.CardSurface,
            title = { Text(item.name, color = OneUiColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "${item.kind.label} • ${LocalStorageLogic.formatBytes(item.sizeBytes)}",
                        color = OneUiColors.TextSecondary,
                        fontSize = 12.sp
                    )
                    HorizontalDivider(color = OneUiColors.Hairline)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (!LocalStorageRepository.openFileWithSystem(context, item.absolutePath)) {
                                    onNotify("No app found to open ${item.name}")
                                }
                                fileActionTarget = null
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            D2VectorIcon(D2IconGlyph.EXTERNAL_OPEN, Color.White, size = 15.dp)
                            Spacer(Modifier.size(5.dp))
                            Text("Open", fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                onEncryptLocalFileToVault(File(item.absolutePath), currentVaultPath)
                                fileActionTarget = null
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            D2VectorIcon(D2IconGlyph.LOCK, Color.White, size = 15.dp)
                            Spacer(Modifier.size(5.dp))
                            Text("Encrypt", fontSize = 12.sp)
                        }
                    }
                    TextButton(
                        onClick = {
                            if (LocalStorageRepository.deletePath(item.absolutePath)) {
                                localRefreshNonce += 1
                                onNotify("Deleted ${item.name}")
                            } else {
                                onNotify("Could not delete ${item.name}")
                            }
                            fileActionTarget = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        D2VectorIcon(D2IconGlyph.TRASH, OneUiColors.CallMissedRed, size = 15.dp)
                        Spacer(Modifier.size(6.dp))
                        Text("Delete from Phone", color = OneUiColors.CallMissedRed, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { fileActionTarget = null }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun MyFilesCategoryTile(
    glyph: D2IconGlyph,
    title: String,
    subtitle: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.30f), RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.20f)),
            contentAlignment = Alignment.Center
        ) {
            D2VectorIcon(glyph = glyph, tint = color, size = 20.dp)
        }
        Text(title, color = OneUiColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(subtitle, color = OneUiColors.TextSecondary, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun IconActionPill(
    glyph: D2IconGlyph,
    label: String,
    color: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.15f))
            .border(1.dp, color.copy(alpha = 0.38f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        D2VectorIcon(glyph = glyph, tint = color, size = 14.dp)
        if (label.isNotEmpty()) {
            Text(label, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
