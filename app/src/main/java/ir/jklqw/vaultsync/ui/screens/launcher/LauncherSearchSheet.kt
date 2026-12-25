package ir.jklqw.vaultsync.ui.screens.launcher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.SpotlightResult
import ir.jklqw.vaultsync.core.launcher.UniversalSearchEngine
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Zero-Knowledge Spotlight Search Overlay:
 * Searches apps, calculator math, URLs, commands, and (when unlocked) encrypted contacts,
 * Drive files, MEMOIR notes, and bookmarks strictly on-device.
 */
@Composable
fun LauncherSearchSheet(
    state: VaultUiState,
    isVaultLocked: Boolean,
    hiddenPackages: Set<String>,
    iconShape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onCallNumber: (String) -> Unit,
    onMessageNumber: (String) -> Unit,
    onOpenDriveFile: (folderPath: String) -> Unit,
    onOpenMemoir: () -> Unit,
    onAskAi: (prompt: String) -> Unit,
    onRunCommand: (commandId: String) -> Unit,
    onNotify: (String) -> Unit,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)

    val context = LocalContext.current
    var query by remember { mutableStateOf("") }

    val results = remember(
        query,
        isVaultLocked,
        state.launcherApps,
        hiddenPackages,
        state.contacts,
        state.syncBoardDocs,
        state.memoirEntries,
        state.bookmarks
    ) {
        UniversalSearchEngine.search(
            rawQuery = query,
            isVaultLocked = isVaultLocked,
            apps = state.launcherApps,
            hiddenPackages = hiddenPackages,
            contacts = state.contacts,
            files = state.syncBoardDocs,
            memoirs = state.memoirEntries,
            bookmarks = state.bookmarks
        )
    }

    fun openExternalUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun copyText(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
        onNotify("Copied $value")
    }

    fun triggerResult(res: SpotlightResult) {
        when (res) {
            is SpotlightResult.MathResult -> {
                copyText("Calc", res.formattedResult)
                onClose()
            }
            is SpotlightResult.UrlResult -> {
                openExternalUrl(res.url)
                onClose()
            }
            is SpotlightResult.QuickCommandResult -> {
                onClose()
                onRunCommand(res.commandId)
            }
            is SpotlightResult.AppResult -> {
                onClose()
                onLaunchApp(res.app)
            }
            is SpotlightResult.ContactResult -> {
                res.contact.phones.firstOrNull()?.let {
                    onClose()
                    onCallNumber(it)
                }
            }
            is SpotlightResult.FileResult -> {
                onClose()
                onOpenDriveFile(res.document.folderPath)
            }
            is SpotlightResult.MemoirResult -> {
                onClose()
                onOpenMemoir()
            }
            is SpotlightResult.BookmarkResult -> {
                openExternalUrl(res.bookmark.url)
                onClose()
            }
            is SpotlightResult.AiPromptResult -> {
                onClose()
                onAskAi(res.prompt)
            }
        }
    }

    Surface(
        color = OneUiColors.OledBlack.copy(alpha = 0.96f),
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Spotlight Input Pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(OneUiColors.CardSurface)
                        .border(1.dp, OneUiColors.SimBlue.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = if (isVaultLocked) "Search apps, math (24*15), URLs..."
                                else "Spotlight: apps, contacts, files, math...",
                                color = OneUiColors.TextSecondary,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 15.sp),
                            cursorBrush = SolidColor(OneUiColors.SimBlue),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = { results.firstOrNull()?.let(::triggerResult) }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (query.isNotEmpty()) {
                        Text(
                            text = "✕",
                            color = OneUiColors.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable { query = "" }
                                .padding(4.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(OneUiColors.CardSurface)
                        .border(1.dp, OneUiColors.IslandBorder, CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (isVaultLocked) {
                Text(
                    text = "Offline Spotlight • Vault is locked (encrypted contacts, notes & files hidden)",
                    color = OneUiColors.TextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (results.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("No matches found", color = OneUiColors.TextPrimary, fontSize = 15.5.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            Text("Try an app name, math like 125*8, or a domain.", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                        }
                    }
                } else {
                    items(results, key = { it.key }) { item ->
                        SpotlightRowCard(
                            item = item,
                            iconShape = iconShape,
                            loadIcon = loadIcon,
                            onClick = { triggerResult(item) },
                            onMessageContact = { phone ->
                                onClose()
                                onMessageNumber(phone)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpotlightRowCard(
    item: SpotlightResult,
    iconShape: LauncherIconShape,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onClick: () -> Unit,
    onMessageContact: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = OneUiColors.CardSurface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (item) {
                is SpotlightResult.MathResult -> {
                    BadgeBox("=", OneUiColors.CallOutgoingGreen)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("= ${item.formattedResult}", color = OneUiColors.CallOutgoingGreen, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("${item.expression} • Tap to copy", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                }

                is SpotlightResult.UrlResult -> {
                    BadgeBox("WEB", OneUiColors.SimBlue)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.url, color = OneUiColors.SimBlue, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Open URL in browser", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                }

                is SpotlightResult.QuickCommandResult -> {
                    BadgeBox("CMD", OneUiColors.AiAccent)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.title, color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(item.subtitle, color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                }

                is SpotlightResult.AppResult -> {
                    val bmp by produceState<ImageBitmap?>(null, item.app.componentKey) {
                        value = withContext(Dispatchers.IO) { loadIcon(item.app) }
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp!!,
                            contentDescription = item.app.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(38.dp).clip(iconShape.toComposeShape())
                        )
                    } else {
                        BadgeBox(item.app.label.take(1).uppercase(), appFallbackColor(item.app.label))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.app.label, color = OneUiColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("App • ${item.app.packageName}", color = OneUiColors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                is SpotlightResult.ContactResult -> {
                    val phone = item.contact.phones.firstOrNull().orEmpty()
                    BadgeBox(item.contact.displayName.take(1).uppercase(), OneUiColors.CallOutgoingGreen)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.contact.displayName, color = OneUiColors.TextPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(phone.ifBlank { "Contact" }, color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                    if (phone.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(OneUiColors.SimBlue.copy(alpha = 0.2f))
                                .clickable { onMessageContact(phone) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("SMS", color = OneUiColors.SimBlue, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                is SpotlightResult.FileResult -> {
                    BadgeBox("DOC", Color(0xFFF59E0B))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.document.title, color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Drive • ${item.document.folderPath}", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                }

                is SpotlightResult.MemoirResult -> {
                    BadgeBox("MEM", OneUiColors.AiAccent)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.entry.titlePreview, color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Memoir • ${item.entry.dayKey}", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                }

                is SpotlightResult.BookmarkResult -> {
                    BadgeBox("LNK", OneUiColors.SimBlue)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.bookmark.title, color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.bookmark.url, color = OneUiColors.SimBlue, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                is SpotlightResult.AiPromptResult -> {
                    BadgeBox("ASK", OneUiColors.SimBlue)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ask: \"${item.prompt}\"", color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Start encrypted conversation", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgeBox(text: String, color: Color) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.2f)),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
