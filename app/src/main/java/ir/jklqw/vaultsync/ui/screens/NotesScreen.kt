package ir.jklqw.vaultsync.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.SyncBoardDocType
import ir.jklqw.vaultsync.core.model.WorkspaceLogic
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.NotesSubTab
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Unified Workspace Hub (Phase 7):
 * - Memoir: encrypted daily diary with mood selector chips
 * - SyncBoard: Docs / Sheets / Markdown with inline Markdown Preview toggle
 * - Calendar: Fossify Calendar-inspired Month Grid + Day Agenda + .ics export
 * - Links: Encrypted Bookmarks with tag filter chips and one-tap URL copy
 */
@Composable
fun NotesScreen(
    state: VaultUiState,
    selectedSubTab: NotesSubTab,
    onAddMemoir: (title: String, body: String, mood: String) -> Unit,
    onAddSyncBoardDoc: (title: String, type: SyncBoardDocType, content: String) -> Unit,
    onPickExternalFile: () -> Unit,
    onAddBookmark: (title: String, url: String, tags: String) -> Unit,
    onExportCalendarIcs: () -> Unit,
    onNotify: (String) -> Unit = {},
    topBarTrailing: @Composable (() -> Unit)? = null
) {
    val context = LocalContext.current

    var memoirTitle by remember { mutableStateOf("") }
    var memoirBody by remember { mutableStateOf("") }
    var memoirMood by remember { mutableStateOf("آرام") }

    var docTitle by remember { mutableStateOf("") }
    var docContent by remember { mutableStateOf("") }
    var docType by remember { mutableStateOf(SyncBoardDocType.MARKDOWN) }
    var mdPreviewMode by remember { mutableStateOf(false) }

    var activeMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDayKey by remember { mutableStateOf<String?>(null) }

    var bmkTitle by remember { mutableStateOf("") }
    var bmkUrl by remember { mutableStateOf("") }
    var bmkTags by remember { mutableStateOf("") }
    var selectedTag by remember { mutableStateOf<String?>(null) }

    val monthTitleFmt = remember { DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH) }
    val calendarCells = remember(activeMonth, state.calendarEvents) {
        WorkspaceLogic.buildMonthGrid(activeMonth, state.calendarEvents)
    }
    val visibleCalendarEvents = remember(state.calendarEvents, selectedDayKey, activeMonth) {
        WorkspaceLogic.eventsForDayOrMonth(state.calendarEvents, selectedDayKey, activeMonth)
    }
    val allBookmarkTags = remember(state.bookmarks) {
        WorkspaceLogic.collectBookmarkTags(state.bookmarks)
    }
    val filteredBookmarks = remember(state.bookmarks, selectedTag) {
        WorkspaceLogic.filterBookmarks(state.bookmarks, selectedTag, "")
    }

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
                    Text("Workspace", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = OneUiColors.TextPrimary)
                    Text(selectedSubTab.label, fontSize = 12.sp, color = OneUiColors.TextSecondary)
                }
                topBarTrailing?.invoke()
            }
        }

        when (selectedSubTab) {
            NotesSubTab.MEMOIR -> {
                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("ثبت خاطره جدید (هماهنگ با MEMOIR و تقویم)", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("آرام", "پرانرژی", "متمرکز", "خسته", "سپاسگزار").forEach { mood ->
                                    val active = memoirMood == mood
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (active) OneUiColors.AiAccent.copy(alpha = 0.24f) else OneUiColors.CardElevated)
                                            .border(1.dp, if (active) OneUiColors.AiAccent else OneUiColors.Hairline, RoundedCornerShape(14.dp))
                                            .clickable { memoirMood = mood }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text(mood, color = if (active) OneUiColors.AiAccent else OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                    }
                                }
                            }
                            OutlinedTextField(value = memoirTitle, onValueChange = { memoirTitle = it }, label = { Text("عنوان خاطره") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = memoirBody, onValueChange = { memoirBody = it }, label = { Text("متن خاطره") }, minLines = 3, modifier = Modifier.fillMaxWidth())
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
                if (state.memoirEntries.isEmpty()) {
                    item {
                        EmptyOneUiCard(
                            title = "هنوز خاطره‌ای ثبت نشده است",
                            subtitle = "یادداشت‌های روزانه شما با کلید MEMOIR رمزنگاری و با dayKey به تقویم متصل می‌شوند."
                        )
                    }
                } else {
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

            NotesSubTab.BOARD -> {
                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("SyncBoard", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                if (docType == SyncBoardDocType.MARKDOWN) {
                                    TextButton(onClick = { mdPreviewMode = !mdPreviewMode }) {
                                        Text(if (mdPreviewMode) "Edit" else "Preview MD", color = OneUiColors.SimBlue, fontSize = 12.sp)
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(SyncBoardDocType.DOC, SyncBoardDocType.SHEET, SyncBoardDocType.MARKDOWN).forEach { t ->
                                    FilterChip(selected = docType == t, onClick = { docType = t }, label = { Text(t.label) })
                                }
                            }
                            OutlinedTextField(value = docTitle, onValueChange = { docTitle = it }, label = { Text("عنوان سند / شیت") }, modifier = Modifier.fillMaxWidth())
                            if (mdPreviewMode && docType == SyncBoardDocType.MARKDOWN) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = OneUiColors.CardElevated,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        val lines = WorkspaceLogic.renderMarkdownPreviewLines(docContent)
                                        if (lines.isEmpty()) {
                                            Text("Nothing to preview yet...", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                                        } else {
                                            lines.forEach { (txt, isHeading) ->
                                                Text(
                                                    text = txt,
                                                    color = OneUiColors.TextPrimary,
                                                    fontSize = if (isHeading) 16.sp else 13.5.sp,
                                                    fontWeight = if (isHeading) FontWeight.Bold else FontWeight.Normal
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                OutlinedTextField(value = docContent, onValueChange = { docContent = it }, label = { Text("محتوا") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (docTitle.isNotBlank()) {
                                            onAddSyncBoardDoc(docTitle, docType, docContent)
                                            docTitle = ""
                                            docContent = ""
                                            mdPreviewMode = false
                                        }
                                    },
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text("ذخیره") }
                                OutlinedButton(onClick = onPickExternalFile, shape = RoundedCornerShape(18.dp)) {
                                    Text("ایمپورت فایل")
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
                                        Text("${d.sourceAppHint} • ${d.folderPath}", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            if (d.content.startsWith("base64:")) "(Encrypted binary file)" else d.content.take(180),
                                            color = OneUiColors.TextSecondary,
                                            fontSize = 13.sp
                                        )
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

            NotesSubTab.CALENDAR -> {
                val cells = calendarCells
                val visibleEvents = visibleCalendarEvents

                // Fossify Calendar-inspired Interactive Month Grid Card
                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = { activeMonth = activeMonth.minusMonths(1); selectedDayKey = null }) {
                                    Text("‹ Prev", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                                }
                                Text(
                                    text = monthTitleFmt.format(activeMonth.atDay(1)),
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                TextButton(onClick = { activeMonth = activeMonth.plusMonths(1); selectedDayKey = null }) {
                                    Text("Next ›", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                                }
                            }

                            // Weekday headers
                            Row(modifier = Modifier.fillMaxWidth()) {
                                listOf("M", "T", "W", "T", "F", "S", "S").forEach { d ->
                                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                        Text(d, color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }

                            // Weeks
                            cells.chunked(7).forEach { week ->
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    week.forEach { cell ->
                                        val isSelected = cell.dayKey != null && cell.dayKey == selectedDayKey
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(40.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(
                                                    when {
                                                        isSelected -> OneUiColors.SimBlue
                                                        cell.isToday -> OneUiColors.IslandActivePill
                                                        else -> Color.Transparent
                                                    }
                                                )
                                                .clickable(enabled = cell.dayKey != null) {
                                                    selectedDayKey = if (isSelected) null else cell.dayKey
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (cell.dayOfMonth != null) {
                                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                    Text(
                                                        text = cell.dayOfMonth.toString(),
                                                        color = if (isSelected) Color.White else OneUiColors.TextPrimary,
                                                        fontSize = 12.5.sp,
                                                        fontWeight = if (cell.isToday || isSelected) FontWeight.Bold else FontWeight.Normal
                                                    )
                                                    if (cell.eventCount > 0) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(5.dp)
                                                                .clip(CircleShape)
                                                                .background(if (isSelected) Color.White else OneUiColors.CallOutgoingGreen)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = selectedDayKey?.let { "Agenda: $it" } ?: "All events in month (${visibleEvents.size})",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                                OutlinedButton(
                                    onClick = onExportCalendarIcs,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                ) {
                                    Text("Export .ics", fontSize = 11.5.sp)
                                }
                            }
                        }
                    }
                }

                if (visibleEvents.isEmpty()) {
                    item {
                        EmptyOneUiCard(
                            title = "No events for this period",
                            subtitle = "Android calendar events sync automatically with calendar-vault on Drive."
                        )
                    }
                } else {
                    item {
                        Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                visibleEvents.forEachIndexed { idx, ev ->
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text(ev.title, color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "${ev.dayKey} • ${if (ev.allDay) "All day" else "${ev.startTime}-${ev.endTime}"}",
                                            color = OneUiColors.SimBlue,
                                            fontSize = 12.sp
                                        )
                                        if (ev.description.isNotBlank()) {
                                            Text(ev.description, color = OneUiColors.TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    if (idx < visibleEvents.lastIndex) {
                                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            NotesSubTab.LINKS -> {
                val allTags = allBookmarkTags

                item {
                    Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("بوکمارک‌های رمزنگاری‌شده", color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(value = bmkTitle, onValueChange = { bmkTitle = it }, label = { Text("عنوان") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = bmkUrl, onValueChange = { bmkUrl = it }, label = { Text("URL") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = bmkTags, onValueChange = { bmkTags = it }, label = { Text("برچسب‌ها (با کاما)") }, modifier = Modifier.fillMaxWidth())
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

                if (allTags.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(selected = selectedTag == null, onClick = { selectedTag = null }, label = { Text("All") })
                            allTags.forEach { tag ->
                                FilterChip(
                                    selected = selectedTag == tag,
                                    onClick = { selectedTag = if (selectedTag == tag) null else tag },
                                    label = { Text("#$tag") }
                                )
                            }
                        }
                    }
                }

                if (filteredBookmarks.isNotEmpty()) {
                    item {
                        Surface(shape = RoundedCornerShape(24.dp), color = OneUiColors.CardSurface, modifier = Modifier.fillMaxWidth()) {
                            Column {
                                filteredBookmarks.forEachIndexed { idx, b ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cm?.setPrimaryClip(ClipData.newPlainText("Bookmark", b.url))
                                                onNotify("Copied URL: ${b.url}")
                                            }
                                            .padding(16.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(b.title, color = OneUiColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                            Text(b.url, color = OneUiColors.SimBlue, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text("Copy", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                                    }
                                    if (idx < filteredBookmarks.lastIndex) {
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
