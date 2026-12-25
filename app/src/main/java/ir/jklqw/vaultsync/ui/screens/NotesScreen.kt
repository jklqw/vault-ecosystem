package ir.jklqw.vaultsync.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.SyncBoardDocType
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.theme.OneUiColors

@Composable
fun NotesScreen(
    state: VaultUiState,
    onAddMemoir: (title: String, body: String, mood: String) -> Unit,
    onAddSyncBoardDoc: (title: String, type: SyncBoardDocType, content: String) -> Unit,
    onPickExternalFile: () -> Unit,
    onAddBookmark: (title: String, url: String, tags: String) -> Unit,
    onExportCalendarIcs: () -> Unit
) {
    // 0 = MEMOIR, 1 = SyncBoard, 2 = Calendar, 3 = Gallery, 4 = Bookmarks
    var subTab by remember { mutableIntStateOf(0) }

    var memoirTitle by remember { mutableStateOf("") }
    var memoirBody by remember { mutableStateOf("") }
    var memoirMood by remember { mutableStateOf("آرام") }

    var docTitle by remember { mutableStateOf("") }
    var docContent by remember { mutableStateOf("") }
    var docType by remember { mutableStateOf(SyncBoardDocType.MARKDOWN) }

    var bmkTitle by remember { mutableStateOf("") }
    var bmkUrl by remember { mutableStateOf("") }
    var bmkTags by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Notes", fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = OneUiColors.TextPrimary)
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                listOf("MEMOIR", "SyncBoard", "تقویم", "گالری", "بوکمارک").forEachIndexed { idx, label ->
                    val active = subTab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (active) OneUiColors.IslandActivePill else OneUiColors.CardSurface)
                            .clickable { subTab = idx }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, fontSize = 11.sp, color = OneUiColors.TextPrimary, maxLines = 1)
                    }
                }
            }
        }

        when (subTab) {
            0 -> {
                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("ثبت خاطره جدید (هماهنگ با MEMOIR و تقویم)", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(value = memoirTitle, onValueChange = { memoirTitle = it }, label = { Text("عنوان خاطره") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = memoirBody, onValueChange = { memoirBody = it }, label = { Text("متن خاطره") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = memoirMood, onValueChange = { memoirMood = it }, label = { Text("حالت") }, modifier = Modifier.fillMaxWidth())
                            Button(
                                onClick = {
                                    if (memoirTitle.isNotBlank()) {
                                        onAddMemoir(memoirTitle, memoirBody, memoirMood)
                                        memoirTitle = ""
                                        memoirBody = ""
                                    }
                                },
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("ذخیره رمزنگاری‌شده") }
                        }
                    }
                }
                if (state.memoirEntries.isNotEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                state.memoirEntries.forEachIndexed { idx, e ->
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("${e.titlePreview}  •  ${e.dayKey}", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                        Text("حالت: ${e.mood}", color = OneUiColors.AiAccent, fontSize = 12.sp)
                                        if (e.body.isNotBlank()) {
                                            Spacer(Modifier.height(4.dp))
                                            Text(e.body, color = OneUiColors.TextSecondary, fontSize = 13.sp)
                                        }
                                    }
                                    if (idx < state.memoirEntries.lastIndex) {
                                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("SyncBoard (Docs • Sheets • Markdown)", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(SyncBoardDocType.DOC, SyncBoardDocType.SHEET, SyncBoardDocType.MARKDOWN).forEach { t ->
                                    FilterChip(selected = docType == t, onClick = { docType = t }, label = { Text(t.label) })
                                }
                            }
                            OutlinedTextField(value = docTitle, onValueChange = { docTitle = it }, label = { Text("عنوان سند / شیت") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = docContent, onValueChange = { docContent = it }, label = { Text("محتوا") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (docTitle.isNotBlank()) {
                                            onAddSyncBoardDoc(docTitle, docType, docContent)
                                            docTitle = ""
                                            docContent = ""
                                        }
                                    },
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text("ذخیره") }
                                OutlinedButton(onClick = onPickExternalFile, shape = RoundedCornerShape(18.dp)) {
                                    Text("ایمپورت فایل گوشی")
                                }
                            }
                        }
                    }
                }
                if (state.syncBoardDocs.isNotEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                state.syncBoardDocs.forEachIndexed { idx, d ->
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("[${d.type.label}] ${d.title}", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                        Text("${d.sourceAppHint} • ${d.mimeType}", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                        Spacer(Modifier.height(4.dp))
                                        Text(d.content.take(180), color = OneUiColors.TextSecondary, fontSize = 13.sp)
                                    }
                                    if (idx < state.syncBoardDocs.lastIndex) {
                                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("تقویم هماهنگ با calendar-vault", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text("رویدادهای تقویم گوشی به صورت خودکار رمزنگاری و روی cal/ سینک می‌شوند.", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                            OutlinedButton(onClick = onExportCalendarIcs, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                                Text("خروجی استاندارد .ics")
                            }
                        }
                    }
                }
                if (state.calendarEvents.isNotEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                state.calendarEvents.forEachIndexed { idx, ev ->
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text(ev.title, color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "${ev.dayKey} • ${if (ev.allDay) "تمام روز" else "${ev.startTime}-${ev.endTime}"}",
                                            color = OneUiColors.SimBlue,
                                            fontSize = 12.sp
                                        )
                                    }
                                    if (idx < state.calendarEvents.lastIndex) {
                                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            3 -> {
                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text("گالری رمزنگاری‌شده (${state.galleryAssets.size})", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "همگام‌سازی خودکار فعال • کیفیت: ${state.serverConfig.galleryQuality.titleFa} • حذف EXIF: ${if (state.serverConfig.stripGalleryExif) "بله" else "خیر"}",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
                if (state.galleryAssets.isEmpty()) {
                    item {
                        EmptyOneUiCard(
                            title = "رسانه‌ای در گالری رمزنگاری‌شده نیست",
                            subtitle = "پس از اعطای دسترسی گالری، عکس‌ها و ویدیوها به صورت خودکار با کیفیت انتخابی و SHA-256 / AES-256-GCM رمزنگاری و سینک می‌شوند."
                        )
                    }
                } else {
                    item {
                        Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                state.galleryAssets.forEachIndexed { idx, asset ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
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
                                                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(12.dp))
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
                                            Text(asset.displayName, color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                            val kb = (asset.uploadedSizeBytes / 1024L).coerceAtLeast(1L)
                                            val chunkTag = if (asset.chunkCount > 0) " • ${asset.chunkCount} تیکه" else ""
                                            val exifTag = if (asset.exifStripped) " • بدون EXIF" else ""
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
                                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            4 -> {
                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("بوکمارک‌های رمزنگاری‌شده", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(value = bmkTitle, onValueChange = { bmkTitle = it }, label = { Text("عنوان") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = bmkUrl, onValueChange = { bmkUrl = it }, label = { Text("URL") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = bmkTags, onValueChange = { bmkTags = it }, label = { Text("برچسب‌ها") }, modifier = Modifier.fillMaxWidth())
                            Button(
                                onClick = {
                                    if (bmkUrl.isNotBlank()) {
                                        onAddBookmark(bmkTitle, bmkUrl, bmkTags)
                                        bmkTitle = ""
                                        bmkUrl = ""
                                        bmkTags = ""
                                    }
                                },
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("ذخیره بوکمارک") }
                        }
                    }
                }
                if (state.bookmarks.isNotEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                state.bookmarks.forEachIndexed { idx, b ->
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text(b.title, color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                        Text(b.url, color = OneUiColors.SimBlue, fontSize = 12.5.sp)
                                    }
                                    if (idx < state.bookmarks.lastIndex) {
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
}
