package ir.jklqw.vaultsync.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.DriveSubTab
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Vault Drive Screen aligned with the Bottom Morphing Island (`Files | Gallery | Sync | Storage`).
 * Server, Firewall, and Auto-Lock settings now reside in `SettingsScreen` via the top-right Account Avatar.
 */
@Composable
fun DriveScreen(
    state: VaultUiState,
    selectedSubTab: DriveSubTab,
    firewallRunning: Boolean,
    onPickExternalFile: () -> Unit,
    onSyncNow: () -> Unit,
    onExportBootstrap: () -> Unit,
    onOpenSettings: () -> Unit,
    topBarTrailing: @Composable (() -> Unit)? = null
) {
    val cfg = state.serverConfig

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Drive",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = OneUiColors.TextPrimary
                    )
                    Text(
                        text = "${selectedSubTab.label} • ${if (cfg.useLocalMockDrive) "Offline Vault" else cfg.driveBaseUrl}",
                        fontSize = 12.sp,
                        color = OneUiColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                topBarTrailing?.invoke()
            }
        }

        when (selectedSubTab) {
            DriveSubTab.FILES -> {
                item {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = OneUiColors.CardSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(24.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Encrypted File Vault",
                                color = OneUiColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.5.sp
                            )
                            Text(
                                "Import any file from device storage to encrypt with AES-256-GCM and sync to your self-hosted Drive.",
                                color = OneUiColors.TextSecondary,
                                fontSize = 12.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onPickExternalFile,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Upload / Import File", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = onSyncNow,
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Text(if (state.busy) "Syncing..." else "Sync")
                                }
                            }
                        }
                    }
                }

                if (state.syncBoardDocs.isEmpty()) {
                    item {
                        EmptyOneUiCard(
                            title = "No uploaded files yet",
                            subtitle = "Tap Upload / Import File to encrypt documents, spreadsheets, or binaries into your Drive vault."
                        )
                    }
                } else {
                    item {
                        Text(
                            "Files & Documents (${state.syncBoardDocs.size})",
                            color = OneUiColors.TextSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                    }
                    item {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                state.syncBoardDocs.forEachIndexed { idx, doc ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(OneUiColors.CardElevated),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                doc.type.label.take(3).uppercase(),
                                                color = OneUiColors.SimBlue,
                                                fontSize = 10.sp,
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
                                                "${doc.mimeType} • ${doc.sourceAppHint}",
                                                color = OneUiColors.TextSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (idx < state.syncBoardDocs.lastIndex) {
                                        HorizontalDivider(
                                            color = OneUiColors.Hairline,
                                            modifier = Modifier.padding(horizontal = 16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            DriveSubTab.GALLERY -> {
                item {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = OneUiColors.CardSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "گالری رمزنگاری‌شده (${state.galleryAssets.size})",
                                    color = OneUiColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "کیفیت: ${cfg.galleryQuality.titleFa} • حذف EXIF: ${if (cfg.stripGalleryExif) "بله" else "خیر"}",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                            TextButton(onClick = onOpenSettings) {
                                Text("Quality", color = OneUiColors.SimBlue, fontSize = 12.sp)
                            }
                        }
                    }
                }

                if (state.galleryAssets.isEmpty()) {
                    item {
                        EmptyOneUiCard(
                            title = "رسانه‌ای در گالری رمزنگاری‌شده نیست",
                            subtitle = "پس از اعطای دسترسی گالری، عکس‌ها و ویدیوها با کیفیت انتخابی و SHA-256 / AES-256-GCM رمزنگاری و سینک می‌شوند."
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
                                state.galleryAssets.forEachIndexed { idx, asset ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val bmp = remember(asset.thumbnailBase64) {
                                            asset.thumbnailBase64?.let { b64 ->
                                                runCatching {
                                                    val bytes = ZeroKnowledgeCrypto.fromBase64(b64)
                                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                                }.getOrNull()
                                            }
                                        }
                                        if (bmp != null) {
                                            Image(
                                                bitmap = bmp,
                                                contentDescription = asset.displayName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(52.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(52.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(OneUiColors.CardElevated),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text("MEDIA", fontSize = 10.sp, color = OneUiColors.TextSecondary)
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                asset.displayName,
                                                color = OneUiColors.TextPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val kb = (asset.uploadedSizeBytes / 1024L).coerceAtLeast(1L)
                                            val chunkTag = if (asset.chunkCount > 0) " • ${asset.chunkCount} chunks" else ""
                                            val exifTag = if (asset.exifStripped) " • No EXIF" else ""
                                            Text(
                                                "${asset.qualityPreset.name} • ${kb}KB$chunkTag$exifTag",
                                                color = OneUiColors.SimBlue,
                                                fontSize = 11.5.sp
                                            )
                                            Text(
                                                "SHA256: ${asset.contentSha256.take(16)}…",
                                                color = OneUiColors.TextSecondary,
                                                fontSize = 10.5.sp
                                            )
                                        }
                                    }
                                    if (idx < state.galleryAssets.lastIndex) {
                                        HorizontalDivider(
                                            color = OneUiColors.Hairline,
                                            modifier = Modifier.padding(horizontal = 16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            DriveSubTab.SYNC -> {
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
                                "همگام‌سازی رمزنگاری‌شده + تایید SHA-256",
                                color = OneUiColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (state.busy) "در حال همگام‌سازی پس‌زمینه..." else "همگام‌سازی خودکار فعال • X-Vault-Data-Type + X-Ciphertext-SHA256",
                                color = if (state.busy) Color(0xFFF59E0B) else OneUiColors.CallOutgoingGreen,
                                fontSize = 12.sp
                            )
                            state.lastSync?.let { rep ->
                                Text(
                                    text = "آخرین سینک: ارسال ${rep.pushed} • دریافت ${rep.pulled} • تیکه‌های گالری ${rep.chunksUploaded} • هش تاییدشده ${rep.hashesVerified} • کل Blob: ${rep.remoteBlobCount}",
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
                                    Text(if (firewallRunning) "Firewall ON" else "Server Policy")
                                }
                            }
                        }
                    }
                }
            }

            DriveSubTab.STORAGE -> {
                item {
                    val total = state.moduleCounts.values.sum()
                    val galleryBytes = state.galleryAssets.sumOf { it.uploadedSizeBytes }
                    val galleryMb = galleryBytes / (1024.0 * 1024.0)
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = OneUiColors.CardSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "Vault Storage Breakdown",
                                color = OneUiColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "$total encrypted envelopes • Media payload: ${"%.2f".format(galleryMb)} MB",
                                color = OneUiColors.SimBlue,
                                fontSize = 12.5.sp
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
                                        Text(
                                            "${module.titleFa} ($count)",
                                            color = OneUiColors.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            "type=${module.namespace} • ${module.drivePrefix}/",
                                            color = OneUiColors.TextSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Text(
                                        text = "AES-256",
                                        color = OneUiColors.CallOutgoingGreen,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                if (idx < SyncModule.entries.lastIndex) {
                                    HorizontalDivider(
                                        color = OneUiColors.Hairline,
                                        modifier = Modifier.padding(horizontal = 16.dp)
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
