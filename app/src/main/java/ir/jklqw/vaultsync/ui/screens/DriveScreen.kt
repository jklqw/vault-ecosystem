package ir.jklqw.vaultsync.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.DriveFileManagerLogic
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.DriveSubTab
import ir.jklqw.vaultsync.ui.screens.drive.DriveFileManagerView
import ir.jklqw.vaultsync.ui.components.OverviewTopAccountBar
import ir.jklqw.vaultsync.ui.screens.drive.DriveGalleryView
import ir.jklqw.vaultsync.ui.screens.drive.SamsungMyFilesView
import java.io.File
import ir.jklqw.vaultsync.ui.theme.OneUiColors

@Composable
fun DriveScreen(
    state: VaultUiState,
    selectedSubTab: DriveSubTab,
    firewallRunning: Boolean,
    onChangeDrivePath: (String) -> Unit,
    onPickUploadFile: (targetFolder: String) -> Unit,
    onCreateFolder: (name: String, parentPath: String) -> Unit,
    onCreateQuickFile: (title: String, content: String, folderPath: String) -> Unit,
    onRenameFile: (docId: String, newTitle: String) -> Unit,
    onMoveFiles: (docIds: List<String>, targetFolder: String) -> Unit,
    onDeleteDriveItems: (ids: List<String>) -> Unit,
    onExportDecryptedFile: (docId: String, suggestedName: String) -> Unit,
    onSyncNow: () -> Unit,
    onExportBootstrap: () -> Unit,
    onOpenSettings: () -> Unit,
    onEncryptLocalFileToVault: (file: File, targetVaultFolder: String) -> Unit = { _, _ -> },
    onOpenGalleryTab: () -> Unit = {},
    onOpenAccountMenu: () -> Unit = {},
    onNotify: (String) -> Unit = {},
    topBarTrailing: @Composable (() -> Unit)? = null
) {
    val cfg = state.serverConfig

    val activeProfile = state.accountProfiles.firstOrNull { it.isActive } ?: state.accountProfiles.firstOrNull()
    val header: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Top Account Bar shown EXCLUSIVELY in Drive
            OverviewTopAccountBar(
                profile = activeProfile,
                firewallRunning = firewallRunning,
                busy = state.busy,
                onOpenAccountMenu = onOpenAccountMenu
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (selectedSubTab == DriveSubTab.FILES) "My Files" else "Drive • ${selectedSubTab.label}",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = OneUiColors.TextPrimary
                    )
                    Text(
                        text = if (cfg.useLocalMockDrive) "Local Storage & Offline Encrypted Vault" else "Local Storage & ${cfg.driveBaseUrl}",
                        fontSize = 11.5.sp,
                        color = OneUiColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                topBarTrailing?.invoke()
            }
        }
    }

    when (selectedSubTab) {
        DriveSubTab.FILES -> SamsungMyFilesView(
            folders = state.driveFolders,
            files = state.syncBoardDocs,
            currentVaultPath = state.currentDrivePath,
            galleryCount = state.galleryAssets.size,
            useOfflineMock = cfg.useLocalMockDrive,
            onChangeVaultPath = onChangeDrivePath,
            onPickUploadFile = onPickUploadFile,
            onCreateVaultFolder = onCreateFolder,
            onCreateQuickVaultFile = onCreateQuickFile,
            onRenameVaultFile = onRenameFile,
            onMoveVaultFiles = onMoveFiles,
            onDeleteVaultItems = onDeleteDriveItems,
            onExportDecryptedFile = onExportDecryptedFile,
            onEncryptLocalFileToVault = onEncryptLocalFileToVault,
            onOpenGalleryTab = onOpenGalleryTab,
            onNotify = onNotify,
            topBarContent = header
        )

        DriveSubTab.GALLERY -> DriveGalleryView(
            assets = state.galleryAssets,
            qualityPreset = cfg.galleryQuality,
            stripExif = cfg.stripGalleryExif,
            onOpenQualitySettings = onOpenSettings,
            headerContent = header
        )

        DriveSubTab.SYNC -> {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(OneUiColors.OledBlack),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { header() }
                item {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = OneUiColors.CardSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Encrypted Transfers & Sync Queue",
                                color = OneUiColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (state.busy) "Syncing encrypted envelopes..." else "Auto-sync active • SHA-256 verified",
                                color = if (state.busy) Color(0xFFF59E0B) else OneUiColors.CallOutgoingGreen,
                                fontSize = 12.sp
                            )
                            state.lastSync?.let { rep ->
                                Text(
                                    text = "Last Sync: Pushed ${rep.pushed} • Pulled ${rep.pulled} • Chunks ${rep.chunksUploaded} • Verified ${rep.hashesVerified} • Blobs ${rep.remoteBlobCount}",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 11.5.sp
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onSyncNow,
                                    enabled = !state.busy,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (state.busy) "Syncing..." else "Sync Now")
                                }
                                OutlinedButton(
                                    onClick = onOpenSettings,
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Text(if (firewallRunning) "Firewall ON" else "Policy")
                                }
                            }
                        }
                    }
                }

                if (state.recentTransfers.isEmpty()) {
                    item {
                        EmptyOneUiCard(
                            title = "No recent transfers",
                            subtitle = "File uploads, exports, and encrypted Drive sync passes will be logged here."
                        )
                    }
                } else {
                    item {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                state.recentTransfers.forEachIndexed { idx, tr ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "${tr.direction} • ${tr.title}",
                                                color = OneUiColors.TextPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(tr.detail, color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                        }
                                        Text(
                                            text = tr.status,
                                            color = when (tr.status) {
                                                "DONE" -> OneUiColors.CallOutgoingGreen
                                                "FAILED" -> OneUiColors.CallMissedRed
                                                else -> Color(0xFFF59E0B)
                                            },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    if (idx < state.recentTransfers.lastIndex) {
                                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        DriveSubTab.STORAGE -> {
            val total = state.moduleCounts.values.sum()
            val galleryBytes = state.galleryAssets.sumOf { it.uploadedSizeBytes }
            val filesBytes = state.syncBoardDocs.sumOf { DriveFileManagerLogic.estimateSizeBytes(it) }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(OneUiColors.OledBlack),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { header() }
                item {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = OneUiColors.CardSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Vault Storage Breakdown", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(
                                "$total envelopes • Files: ${DriveFileManagerLogic.formatBytes(filesBytes)} • Gallery: ${DriveFileManagerLogic.formatBytes(galleryBytes)}",
                                color = OneUiColors.SimBlue,
                                fontSize = 12.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = onExportBootstrap,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Export .zkcal.json", maxLines = 1, fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = onOpenSettings,
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Text("Settings", maxLines = 1, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                item {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = OneUiColors.CardSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            SyncModule.entries.forEachIndexed { idx, module ->
                                val count = state.moduleCounts[module] ?: 0
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${module.titleFa} ($count)", color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                        Text("type=${module.namespace} • ${module.drivePrefix}/", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                                    }
                                    Text("AES-256", color = OneUiColors.CallOutgoingGreen, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }
                                if (idx < SyncModule.entries.lastIndex) {
                                    HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
