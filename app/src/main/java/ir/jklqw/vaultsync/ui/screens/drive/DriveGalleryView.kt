package ir.jklqw.vaultsync.ui.screens.drive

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.DriveFileManagerLogic
import ir.jklqw.vaultsync.core.model.GalleryAssetSummary
import ir.jklqw.vaultsync.core.model.GalleryQualityPreset
import ir.jklqw.vaultsync.ui.screens.EmptyOneUiCard
import ir.jklqw.vaultsync.ui.theme.OneUiColors

@Composable
fun DriveGalleryView(
    assets: List<GalleryAssetSummary>,
    qualityPreset: GalleryQualityPreset,
    stripExif: Boolean,
    onOpenQualitySettings: () -> Unit,
    headerContent: @Composable () -> Unit
) {
    var previewAsset by remember { mutableStateOf<GalleryAssetSummary?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { headerContent() }

        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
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
                            "Encrypted Gallery (${assets.size})",
                            color = OneUiColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "${qualityPreset.titleFa} • EXIF Stripped: ${if (stripExif) "Yes" else "No"}",
                            color = OneUiColors.TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                    TextButton(onClick = onOpenQualitySettings) {
                        Text("Quality", color = OneUiColors.SimBlue, fontSize = 12.sp)
                    }
                }
            }
        }

        if (assets.isEmpty()) {
            item {
                EmptyOneUiCard(
                    title = "No encrypted media yet",
                    subtitle = "Grant media access to automatically compress, strip EXIF/GPS, and encrypt your photos & videos."
                )
            }
        } else {
            val rows = assets.chunked(3)
            rows.forEach { triple ->
                item(key = triple.joinToString("_") { it.id }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        triple.forEach { asset ->
                            val bmp = remember(asset.thumbnailBase64) {
                                asset.thumbnailBase64?.let { b64 ->
                                    runCatching {
                                        val bytes = ZeroKnowledgeCrypto.fromBase64(b64)
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                    }.getOrNull()
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(OneUiColors.CardSurface)
                                    .clickable { previewAsset = asset },
                                contentAlignment = Alignment.Center
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = asset.displayName,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Text("MEDIA", color = OneUiColors.TextSecondary, fontSize = 10.sp)
                                }
                                if (asset.chunkCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(4.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color.Black.copy(alpha = 0.65f))
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    ) {
                                        Text("${asset.chunkCount}c", color = Color.White, fontSize = 9.sp)
                                    }
                                }
                            }
                        }
                        repeat(3 - triple.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    previewAsset?.let { asset ->
        Dialog(
            onDismissRequest = { previewAsset = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = Color(0xFF131418),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 24.dp)
                    .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(26.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            asset.displayName,
                            color = OneUiColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(OneUiColors.CardElevated)
                                .clickable { previewAsset = null },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("✕", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                        }
                    }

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
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.Black)
                        )
                    }

                    Text(
                        text = "Quality: ${asset.qualityPreset.name} • Size: ${DriveFileManagerLogic.formatBytes(asset.uploadedSizeBytes)} • EXIF Stripped: ${asset.exifStripped}",
                        color = OneUiColors.SimBlue,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "SHA-256: ${asset.contentSha256}",
                        color = OneUiColors.TextSecondary,
                        fontSize = 10.5.sp
                    )
                }
            }
        }
    }
}
