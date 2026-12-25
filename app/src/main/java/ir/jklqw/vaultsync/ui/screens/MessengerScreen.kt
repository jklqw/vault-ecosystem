package ir.jklqw.vaultsync.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import ir.jklqw.vaultsync.core.model.ContactVaultEntry
import ir.jklqw.vaultsync.core.model.MessengerThreadItem
import ir.jklqw.vaultsync.core.model.PendingChatAttachment
import ir.jklqw.vaultsync.modules.ai.ChatModelEntry
import ir.jklqw.vaultsync.modules.ai.ModelDirectory
import ir.jklqw.vaultsync.modules.media.VoiceAudioPlayer
import ir.jklqw.vaultsync.modules.media.VoiceRecorderHelper
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.delay
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val AvatarPalette = listOf(
    Color(0xFF4F8CFF),
    Color(0xFF34A853),
    Color(0xFFE37400),
    Color(0xFFAB47BC),
    Color(0xFF00ACC1),
    Color(0xFFEC407A),
    Color(0xFF5C6BC0),
    Color(0xFF26A69A)
)

private val OutgoingBlue = Color(0xFF0B57D0)
private val IncomingSurface = Color(0xFF1E1F22)
private val SearchBarBg = Color(0xFF1C1D20)
private val ComposerBg = Color(0xFF1E1F23)

private fun avatarColorFor(name: String): Color =
    AvatarPalette[abs(name.hashCode()) % AvatarPalette.size]

private fun formatMessageTime(tsMs: Long): String {
    if (tsMs <= 0L) return ""
    val zdt = Instant.ofEpochMilli(tsMs).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    return when {
        zdt.toLocalDate() == today -> DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH).format(zdt)
        zdt.toLocalDate() == today.minusDays(1) -> "Yesterday"
        zdt.year == today.year -> DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH).format(zdt)
        else -> DateTimeFormatter.ofPattern("MM/dd/yy", Locale.ENGLISH).format(zdt)
    }
}

private fun formatClock(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return "$m:${s.toString().padStart(2, '0')}"
}

@Composable
fun MessengerScreen(
    state: VaultUiState,
    selectedSubTab: MessagesSubTab,
    onSelectThread: (String?) -> Unit,
    onOpenSmsConversation: (address: String) -> Unit,
    onStartModelConversation: (modelId: String) -> Unit,
    onSendAiMessage: (threadId: String, text: String, attachment: PendingChatAttachment?) -> Unit,
    onDeleteAiThread: (threadId: String) -> Unit,
    onSendSms: (address: String, body: String, encryptOnWire: Boolean, peerSecret: String, attachment: PendingChatAttachment?) -> Unit,
    onCreateAttachmentFromUri: (Uri, String) -> PendingChatAttachment?,
    onCreateBitmapAttachment: (Bitmap) -> PendingChatAttachment?,
    onPlaceCall: (String) -> Unit,
    onRequestSmsRole: () -> Unit,
    onReportError: (String) -> Unit,
    onComposingStateChange: (Boolean) -> Unit = {},
    topBarTrailing: @Composable (() -> Unit)? = null
) {
    var showNewChat by remember { mutableStateOf(false) }

    // Resolve active thread — also handles newly opened empty SMS drafts (`sms:<address>`)
    val activeThread = remember(state.activeThreadKey, state.messengerThreads, state.contacts) {
        val key = state.activeThreadKey ?: return@remember null
        val existing = state.messengerThreads.firstOrNull { it.threadKey == key }
        if (existing != null) return@remember existing
        if (key.startsWith("sms:")) {
            val addr = key.removePrefix("sms:")
            val digits = addr.filter(Char::isDigit).takeLast(10)
            val contactName = state.contacts.firstOrNull { c ->
                digits.isNotEmpty() && c.phones.any { it.filter(Char::isDigit).takeLast(10) == digits }
            }?.displayName ?: addr
            MessengerThreadItem.SmsThread(
                address = addr,
                displayTitle = contactName,
                messages = emptyList(),
                hasWireEncrypted = false,
                lastTimestampMs = System.currentTimeMillis()
            )
        } else null
    }

    LaunchedEffect(activeThread != null, showNewChat) {
        onComposingStateChange(activeThread != null || showNewChat)
    }

    BackHandler(enabled = activeThread != null || showNewChat) {
        if (activeThread != null) {
            VoiceAudioPlayer.stop()
            onSelectThread(null)
        } else if (showNewChat) {
            showNewChat = false
        }
    }

    if (activeThread != null) {
        GoogleMessagesConversationView(
            thread = activeThread,
            aiThinking = state.aiThinking,
            onBack = {
                VoiceAudioPlayer.stop()
                onSelectThread(null)
            },
            onSendAiMessage = onSendAiMessage,
            onDeleteAiThread = onDeleteAiThread,
            onSendSms = onSendSms,
            onCreateAttachmentFromUri = onCreateAttachmentFromUri,
            onCreateBitmapAttachment = onCreateBitmapAttachment,
            onPlaceCall = onPlaceCall,
            onReportError = onReportError
        )
        return
    }

    if (showNewChat) {
        NewConversationScreen(
            contacts = state.contacts,
            defaultModel = state.serverConfig.aiModelName,
            onBack = { showNewChat = false },
            onPickContact = { address ->
                showNewChat = false
                onOpenSmsConversation(address)
            },
            onPickModel = { modelId ->
                showNewChat = false
                onStartModelConversation(modelId)
            }
        )
        return
    }

    // Main Google Messages Inbox View
    var searchQuery by remember { mutableStateOf("") }
    var showMenu by remember { mutableStateOf(false) }

    val matchingThreads = remember(state.messengerThreads, searchQuery, selectedSubTab) {
        val byTab = when (selectedSubTab) {
            MessagesSubTab.ALL -> state.messengerThreads
            MessagesSubTab.SMS -> state.messengerThreads.filterIsInstance<MessengerThreadItem.SmsThread>()
            MessagesSubTab.AI_CHAT -> state.messengerThreads.filterIsInstance<MessengerThreadItem.AiThread>()
        }
        if (searchQuery.isBlank()) byTab
        else byTab.filter {
            it.title.contains(searchQuery, ignoreCase = true) ||
                it.preview.contains(searchQuery, ignoreCase = true)
        }
    }

    val quickContacts = remember(state.contacts, searchQuery) {
        if (searchQuery.isBlank()) emptyList()
        else state.contacts.filter {
            it.displayName.contains(searchQuery, ignoreCase = true) ||
                it.phones.any { p -> p.contains(searchQuery, ignoreCase = true) }
        }.take(4)
    }

    val quickModels = remember(searchQuery, state.serverConfig.aiModelName) {
        if (searchQuery.isBlank()) emptyList()
        else ModelDirectory.search(searchQuery, state.serverConfig.aiModelName).take(5)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 148.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Google Messages style top search pill bar
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(SearchBarBg)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SearchIcon(color = OneUiColors.TextSecondary, size = 18.dp)
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search messages, contacts, or models",
                                color = OneUiColors.TextSecondary,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 15.sp),
                            cursorBrush = SolidColor(Color(0xFF8AB4F8)),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable { searchQuery = "" },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("✕", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                        }
                    } else if (!state.setupReadiness.isDefaultSms) {
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable { showMenu = true },
                                contentAlignment = Alignment.Center
                            ) {
                                MoreDotsIcon(color = OneUiColors.TextSecondary)
                            }
                            DropdownMenu(
                                expanded = showMenu,
                                onDismissRequest = { showMenu = false },
                                containerColor = OneUiColors.CardElevated
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Set as default SMS app", color = OneUiColors.TextPrimary) },
                                    onClick = { showMenu = false; onRequestSmsRole() }
                                )
                            }
                        }
                    }
                    topBarTrailing?.invoke()
                }
                Spacer(Modifier.height(10.dp))
            }

            // Show default SMS card ONLY when permission/role is NOT yet granted
            if (!state.setupReadiness.isDefaultSms && searchQuery.isBlank()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFF141E2E),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Set VaultSync as default SMS",
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "Receive and encrypt messages directly in this inbox.",
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 11.5.sp
                                )
                            }
                            Button(
                                onClick = onRequestSmsRole,
                                shape = RoundedCornerShape(20.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8AB4F8)),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text("Set", color = Color(0xFF041E49), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // Live search matches for Contacts & Models (no separate "Agent" section!)
            if (searchQuery.isNotBlank() && (quickContacts.isNotEmpty() || quickModels.isNotEmpty() || ModelDirectory.isLikelyPhoneNumber(searchQuery))) {
                if (ModelDirectory.isLikelyPhoneNumber(searchQuery)) {
                    item {
                        RecipientRow(
                            title = "Send to ${searchQuery.trim()}",
                            subtitle = "Start a new conversation",
                            avatarLabel = "#",
                            avatarColor = OutgoingBlue,
                            onClick = { onOpenSmsConversation(searchQuery.trim()) }
                        )
                    }
                }
                items(quickContacts, key = { "qc_${it.id}" }) { contact ->
                    val phone = contact.phones.firstOrNull().orEmpty()
                    if (phone.isNotBlank()) {
                        RecipientRow(
                            title = contact.displayName,
                            subtitle = phone,
                            avatarLabel = contact.displayName.take(1).uppercase(),
                            avatarColor = avatarColorFor(contact.displayName),
                            onClick = { onOpenSmsConversation(phone) }
                        )
                    }
                }
                items(quickModels, key = { "qm_${it.id}" }) { model ->
                    RecipientRow(
                        title = model.displayName,
                        subtitle = model.description,
                        avatarLabel = model.displayName.take(1).uppercase(),
                        avatarColor = avatarColorFor(model.displayName),
                        onClick = { onStartModelConversation(model.id) }
                    )
                }
                if (matchingThreads.isNotEmpty()) {
                    item {
                        HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
            }

            // Unified chronological conversation list (contacts + models together, Google Messages style)
            if (matchingThreads.isEmpty() && searchQuery.isBlank()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 72.dp, horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1A2233)),
                            contentAlignment = Alignment.Center
                        ) {
                            ChatBubbleIcon(color = Color(0xFF8AB4F8), size = 28.dp)
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "No conversations yet",
                            color = OneUiColors.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Tap Start chat and type a contact name, phone number, or model like \"gemini\".",
                            color = OneUiColors.TextSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            } else {
                items(matchingThreads, key = { it.threadKey }) { item ->
                    GoogleThreadRow(
                        item = item,
                        onClick = { onSelectThread(item.threadKey) }
                    )
                }
            }
        }

        // Google Messages rounded-rectangle "Start chat" FAB above the thin bottom island
        Surface(
            onClick = { showNewChat = true },
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFF004A77),
            shadowElevation = 6.dp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 74.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ChatBubbleIcon(color = Color(0xFFC2E7FF), size = 18.dp)
                Text(
                    text = "Start chat",
                    color = Color(0xFFC2E7FF),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun GoogleThreadRow(
    item: MessengerThreadItem,
    onClick: () -> Unit
) {
    val avatarColor = remember(item.title) { avatarColorFor(item.title) }
    val initial = remember(item.title) { item.title.trim().firstOrNull()?.uppercase() ?: "?" }
    val isEncryptedSms = item is MessengerThreadItem.SmsThread && item.hasWireEncrypted
    val timeStr = remember(item.lastTimestampMs) { formatMessageTime(item.lastTimestampMs) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(avatarColor.copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                color = avatarColor,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.title,
                    color = OneUiColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = timeStr,
                    color = OneUiColors.TextSecondary,
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (isEncryptedSms) {
                    LockTinyIcon(color = OneUiColors.CallOutgoingGreen, size = 12.dp)
                }
                Text(
                    text = item.preview.ifBlank { "No messages" },
                    color = OneUiColors.TextSecondary,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * Google Messages "New conversation" screen:
 * Single `To:` field where contacts, phone numbers, and model names (e.g. "gemini") live together.
 */
@Composable
private fun NewConversationScreen(
    contacts: List<ContactVaultEntry>,
    defaultModel: String,
    onBack: () -> Unit,
    onPickContact: (phone: String) -> Unit,
    onPickModel: (modelId: String) -> Unit
) {
    var toQuery by remember { mutableStateOf("") }

    val matchingContacts = remember(contacts, toQuery) {
        if (toQuery.isBlank()) contacts.take(15)
        else contacts.filter {
            it.displayName.contains(toQuery, ignoreCase = true) ||
                it.phones.any { p -> p.contains(toQuery, ignoreCase = true) }
        }
    }

    val matchingModels = remember(toQuery, defaultModel) {
        ModelDirectory.search(toQuery, defaultModel)
    }

    val isPhone = remember(toQuery) { ModelDirectory.isLikelyPhoneNumber(toQuery) }
    val showCustomHandle = remember(toQuery, matchingModels, isPhone) {
        val t = toQuery.trim()
        t.length >= 2 && !isPhone && matchingModels.none { it.id.equals(t, ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Top header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                BackArrowIcon(color = OneUiColors.TextPrimary)
            }
            Spacer(Modifier.width(4.dp))
            Text(
                "New conversation",
                color = OneUiColors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium
            )
        }

        // Inline Google Messages "To" bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SearchBarBg)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("To", color = OneUiColors.TextSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (toQuery.isEmpty()) {
                    Text(
                        "Type a name, phone number, or model (e.g. gemini)",
                        color = OneUiColors.TextSecondary,
                        fontSize = 14.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = toQuery,
                    onValueChange = { toQuery = it },
                    singleLine = true,
                    textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 15.5.sp),
                    cursorBrush = SolidColor(Color(0xFF8AB4F8)),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (toQuery.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable { toQuery = "" },
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                }
            }
        }

        HorizontalDivider(color = OneUiColors.Hairline)

        // Unified contact + model list (NO "Agent" header or section!)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (isPhone) {
                item {
                    RecipientRow(
                        title = "Send to ${toQuery.trim()}",
                        subtitle = "SMS message",
                        avatarLabel = "#",
                        avatarColor = OutgoingBlue,
                        onClick = { onPickContact(toQuery.trim()) }
                    )
                }
            }

            // When user types a non-phone query (like "gemini"), surface matching models immediately like contacts
            if (toQuery.isNotBlank()) {
                items(matchingModels, key = { "m_${it.id}" }) { model ->
                    ModelRecipientRow(model = model, onClick = { onPickModel(model.id) })
                }
                items(matchingContacts, key = { "c_${it.id}" }) { contact ->
                    val phone = contact.phones.firstOrNull().orEmpty()
                    if (phone.isNotBlank()) {
                        RecipientRow(
                            title = contact.displayName,
                            subtitle = phone,
                            avatarLabel = contact.displayName.take(1).uppercase(),
                            avatarColor = avatarColorFor(contact.displayName),
                            onClick = { onPickContact(phone) }
                        )
                    }
                }
                if (showCustomHandle) {
                    item {
                        RecipientRow(
                            title = toQuery.trim(),
                            subtitle = "Start chat with \"${toQuery.trim()}\"",
                            avatarLabel = toQuery.trim().take(1).uppercase(),
                            avatarColor = avatarColorFor(toQuery.trim()),
                            onClick = { onPickModel(toQuery.trim()) }
                        )
                    }
                }
            } else {
                // Before typing: show contacts followed seamlessly by popular models
                items(matchingContacts, key = { "c_${it.id}" }) { contact ->
                    val phone = contact.phones.firstOrNull().orEmpty()
                    if (phone.isNotBlank()) {
                        RecipientRow(
                            title = contact.displayName,
                            subtitle = phone,
                            avatarLabel = contact.displayName.take(1).uppercase(),
                            avatarColor = avatarColorFor(contact.displayName),
                            onClick = { onPickContact(phone) }
                        )
                    }
                }
                items(matchingModels, key = { "m_${it.id}" }) { model ->
                    ModelRecipientRow(model = model, onClick = { onPickModel(model.id) })
                }
            }
        }
    }
}

@Composable
private fun ModelRecipientRow(model: ChatModelEntry, onClick: () -> Unit) {
    RecipientRow(
        title = model.displayName,
        subtitle = model.description,
        avatarLabel = model.displayName.take(1).uppercase(),
        avatarColor = avatarColorFor(model.displayName),
        onClick = onClick
    )
}

@Composable
private fun RecipientRow(
    title: String,
    subtitle: String,
    avatarLabel: String,
    avatarColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(avatarColor.copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center
        ) {
            Text(avatarLabel, color = avatarColor, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = OneUiColors.TextPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                color = OneUiColors.TextSecondary,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Full Google Messages-style conversation screen with:
 * - Photo picker & camera capture
 * - File attachment picker
 * - Real voice note recording (MediaRecorder) & inline playback (MediaPlayer)
 * - Optional [ZK1] E2EE SMS encryption dialog
 */
@Composable
private fun GoogleMessagesConversationView(
    thread: MessengerThreadItem,
    aiThinking: Boolean,
    onBack: () -> Unit,
    onSendAiMessage: (threadId: String, text: String, attachment: PendingChatAttachment?) -> Unit,
    onDeleteAiThread: (threadId: String) -> Unit,
    onSendSms: (address: String, body: String, encryptOnWire: Boolean, peerSecret: String, attachment: PendingChatAttachment?) -> Unit,
    onCreateAttachmentFromUri: (Uri, String) -> PendingChatAttachment?,
    onCreateBitmapAttachment: (Bitmap) -> PendingChatAttachment?,
    onPlaceCall: (String) -> Unit,
    onReportError: (String) -> Unit
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var pendingAttachment by remember { mutableStateOf<PendingChatAttachment?>(null) }
    var attachTrayOpen by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showEncryptionDialog by remember { mutableStateOf(false) }
    var encryptSms by remember { mutableStateOf(false) }
    var peerSecret by remember { mutableStateOf("") }

    // Voice recording & playback state
    val recorderHelper = remember { VoiceRecorderHelper(context) }
    var isRecording by remember { mutableStateOf(false) }
    var recordSeconds by remember { mutableIntStateOf(0) }
    var playingPath by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            recorderHelper.stopAndCancel()
            VoiceAudioPlayer.stop()
        }
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            recordSeconds = 0
            while (isRecording) {
                delay(1000L)
                recordSeconds += 1
            }
        }
    }

    fun startVoiceRecording() {
        try {
            recorderHelper.startRecording()
            isRecording = true
            attachTrayOpen = false
        } catch (e: Exception) {
            isRecording = false
            onReportError("Could not start voice recording: ${e.message}")
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceRecording()
        else onReportError("Microphone permission is required to send voice messages.")
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            pendingAttachment = onCreateAttachmentFromUri(uri, "image")
            attachTrayOpen = false
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        if (bmp != null) {
            pendingAttachment = onCreateBitmapAttachment(bmp)
            attachTrayOpen = false
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingAttachment = onCreateAttachmentFromUri(uri, "file")
            attachTrayOpen = false
        }
    }

    fun sendCurrentMessage(overrideAttachment: PendingChatAttachment? = null) {
        val text = draft.trim()
        val att = overrideAttachment ?: pendingAttachment
        if (text.isEmpty() && att == null) return
        draft = ""
        pendingAttachment = null
        attachTrayOpen = false
        when (thread) {
            is MessengerThreadItem.AiThread -> onSendAiMessage(thread.thread.id, text, att)
            is MessengerThreadItem.SmsThread -> onSendSms(thread.address, text, encryptSms, peerSecret, att)
        }
    }

    val listState = rememberLazyListState()
    val totalCount = when (thread) {
        is MessengerThreadItem.AiThread -> thread.thread.messages.size + if (aiThinking) 1 else 0
        is MessengerThreadItem.SmsThread -> thread.messages.size
    }
    LaunchedEffect(totalCount) {
        if (totalCount > 0) listState.animateScrollToItem(totalCount - 1)
    }

    val avatarColor = remember(thread.title) { avatarColorFor(thread.title) }
    val initial = remember(thread.title) { thread.title.trim().firstOrNull()?.uppercase() ?: "?" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Google Messages top app bar
        Surface(color = Color(0xFF0E0F12), modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    BackArrowIcon(color = OneUiColors.TextPrimary)
                }

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(avatarColor.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(initial, color = avatarColor, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = thread.title,
                        color = OneUiColors.TextPrimary,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when (thread) {
                        is MessengerThreadItem.SmsThread ->
                            if (encryptSms && peerSecret.isNotBlank()) "End-to-end encrypted (ZK1)" else thread.address
                        is MessengerThreadItem.AiThread -> thread.thread.model
                    }
                    Text(
                        text = subtitle,
                        color = if (encryptSms && peerSecret.isNotBlank()) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (thread is MessengerThreadItem.SmsThread) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { onPlaceCall(thread.address) },
                        contentAlignment = Alignment.Center
                    ) {
                        PhoneTinyIcon(color = OneUiColors.TextPrimary)
                    }
                }

                Box {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { showMoreMenu = true },
                        contentAlignment = Alignment.Center
                    ) {
                        MoreDotsIcon(color = OneUiColors.TextPrimary)
                    }
                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false },
                        containerColor = OneUiColors.CardElevated
                    ) {
                        if (thread is MessengerThreadItem.SmsThread) {
                            DropdownMenuItem(
                                text = { Text("ZK1 encryption", color = OneUiColors.TextPrimary) },
                                onClick = { showMoreMenu = false; showEncryptionDialog = true }
                            )
                        }
                        if (thread is MessengerThreadItem.AiThread) {
                            DropdownMenuItem(
                                text = { Text("Delete conversation", color = OneUiColors.CallMissedRed) },
                                onClick = { showMoreMenu = false; onDeleteAiThread(thread.thread.id) }
                            )
                        }
                    }
                }
            }
        }

        // Message stream
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            when (thread) {
                is MessengerThreadItem.AiThread -> {
                    val msgs = thread.thread.messages
                    itemsIndexed(msgs, key = { _, m -> m.id }) { idx, msg ->
                        val isMine = msg.role == "user"
                        val prevSame = idx > 0 && msgs[idx - 1].role == msg.role
                        val nextSame = idx < msgs.lastIndex && msgs[idx + 1].role == msg.role
                        if (!prevSame && idx > 0) Spacer(Modifier.height(6.dp))
                        GoogleMessageBubble(
                            text = msg.content,
                            isMine = isMine,
                            timestampMs = msg.timestampMs,
                            showTimestamp = !nextSame,
                            prevSame = prevSame,
                            nextSame = nextSame,
                            encrypted = false,
                            attachmentType = msg.attachmentType,
                            attachmentPath = msg.attachmentPath,
                            attachmentLabel = msg.attachmentLabel,
                            attachmentDurationSec = msg.attachmentDurationSec,
                            attachmentPreviewBase64 = msg.attachmentPreviewBase64,
                            playingPath = playingPath,
                            onToggleVoice = { path ->
                                VoiceAudioPlayer.toggle(path) { playingPath = it }
                            }
                        )
                    }
                    if (aiThinking) {
                        item {
                            Spacer(Modifier.height(6.dp))
                            TypingDotsBubble()
                        }
                    }
                }

                is MessengerThreadItem.SmsThread -> {
                    val msgs = thread.messages
                    itemsIndexed(msgs, key = { _, m -> m.id }) { idx, sms ->
                        val prevSame = idx > 0 && msgs[idx - 1].isOutgoing == sms.isOutgoing
                        val nextSame = idx < msgs.lastIndex && msgs[idx + 1].isOutgoing == sms.isOutgoing
                        if (!prevSame && idx > 0) Spacer(Modifier.height(6.dp))
                        GoogleMessageBubble(
                            text = sms.body,
                            isMine = sms.isOutgoing,
                            timestampMs = sms.timestampMs,
                            showTimestamp = !nextSame,
                            prevSame = prevSame,
                            nextSame = nextSame,
                            encrypted = sms.isWireEncrypted,
                            attachmentType = sms.attachmentType,
                            attachmentPath = sms.attachmentPath,
                            attachmentLabel = sms.attachmentLabel,
                            attachmentDurationSec = sms.attachmentDurationSec,
                            attachmentPreviewBase64 = sms.attachmentPreviewBase64,
                            playingPath = playingPath,
                            onToggleVoice = { path ->
                                VoiceAudioPlayer.toggle(path) { playingPath = it }
                            }
                        )
                    }
                }
            }
        }

        // Expandable Google Messages "+" attachment tray
        AnimatedVisibility(
            visible = attachTrayOpen && !isRecording,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Surface(
                color = Color(0xFF141519),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    AttachTrayItem("Gallery", Color(0xFF34A853), onClick = { photoPickerLauncher.launch("image/*") }) {
                        GalleryTinyIcon(color = Color.White, size = 20.dp)
                    }
                    AttachTrayItem("Camera", Color(0xFF4F8CFF), onClick = { cameraLauncher.launch(null) }) {
                        CameraTinyIcon(color = Color.White, size = 20.dp)
                    }
                    AttachTrayItem("File", Color(0xFFAB47BC), onClick = { filePickerLauncher.launch(arrayOf("*/*")) }) {
                        FileTinyIcon(color = Color.White, size = 20.dp)
                    }
                    AttachTrayItem("Voice", Color(0xFFE37400), onClick = {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (granted) startVoiceRecording() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }) {
                        MicTinyIcon(color = Color.White, size = 20.dp)
                    }
                    if (thread is MessengerThreadItem.SmsThread) {
                        AttachTrayItem(
                            label = if (encryptSms) "ZK1 On" else "ZK1",
                            bg = if (encryptSms) OneUiColors.CallOutgoingGreen else Color(0xFF3A3C42),
                            onClick = { attachTrayOpen = false; showEncryptionDialog = true }
                        ) {
                            LockTinyIcon(color = Color.White, size = 18.dp)
                        }
                    }
                }
            }
        }

        // Pending attachment preview strip
        AnimatedVisibility(visible = pendingAttachment != null && !isRecording) {
            pendingAttachment?.let { att ->
                Surface(
                    color = Color(0xFF15161A),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (att.type == "image" && !att.previewBase64.isNullOrBlank()) {
                            val bmp = remember(att.previewBase64) { decodeBase64Bitmap(att.previewBase64) }
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = att.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = att.label,
                                color = OneUiColors.TextPrimary,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (att.type == "image") "Ready to send photo" else "Attached ${att.type}",
                                color = OneUiColors.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF282A30))
                                .clickable { pendingAttachment = null },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("✕", color = OneUiColors.TextPrimary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Google Messages bottom composer (switches smoothly to Voice Recording bar when recording)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OneUiColors.OledBlack)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isRecording) {
                // Live Voice Recorder pill
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF2B1818))
                        .border(1.dp, OneUiColors.CallMissedRed.copy(alpha = 0.4f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(OneUiColors.CallMissedRed)
                        )
                        Text(
                            text = "Recording  ${formatClock(recordSeconds)}",
                            color = OneUiColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Text(
                        text = "Cancel",
                        color = Color(0xFFFF8A82),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                isRecording = false
                                recorderHelper.stopAndCancel()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                // Send recorded voice note button
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(OutgoingBlue)
                        .clickable {
                            val result = recorderHelper.stopRecording()
                            isRecording = false
                            if (result != null) {
                                val (file, sec) = result
                                sendCurrentMessage(
                                    PendingChatAttachment(
                                        type = "voice",
                                        localPath = file.absolutePath,
                                        label = "Voice message",
                                        durationSec = sec
                                    )
                                )
                            } else {
                                onReportError("Voice recording was too short.")
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    SendArrowIcon(color = Color.White, size = 20.dp)
                }
            } else {
                // "+" attach button
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (attachTrayOpen) Color(0xFF2B3A55) else ComposerBg)
                        .clickable { attachTrayOpen = !attachTrayOpen },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (attachTrayOpen) "×" else "+",
                        color = OneUiColors.TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Normal
                    )
                }

                // Main pill composer input with inline photo button
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(ComposerBg)
                        .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f).padding(vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "Text message",
                                color = OneUiColors.TextSecondary,
                                fontSize = 15.sp
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            maxLines = 5,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 15.sp),
                            cursorBrush = SolidColor(Color(0xFF8AB4F8)),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    // Direct photo picker icon inside pill bar (like Google Messages)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable { photoPickerLauncher.launch("image/*") },
                        contentAlignment = Alignment.Center
                    ) {
                        GalleryTinyIcon(color = OneUiColors.TextSecondary, size = 19.dp)
                    }
                }

                // Dynamic right button: Send arrow when text/attachment ready, Mic otherwise
                val hasPayload = draft.isNotBlank() || pendingAttachment != null
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (hasPayload) OutgoingBlue else Color(0xFF004A77))
                        .clickable {
                            if (hasPayload) {
                                if (!aiThinking) sendCurrentMessage()
                            } else {
                                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (granted) startVoiceRecording() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (hasPayload) {
                        SendArrowIcon(color = Color.White, size = 19.dp)
                    } else {
                        MicTinyIcon(color = Color(0xFFC2E7FF), size = 19.dp)
                    }
                }
            }
        }
    }

    if (showEncryptionDialog) {
        AlertDialog(
            onDismissRequest = { showEncryptionDialog = false },
            containerColor = OneUiColors.CardSurface,
            title = { Text("ZK1 SMS encryption", color = OneUiColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = encryptSms, onCheckedChange = { encryptSms = it })
                        Text("Encrypt outgoing SMS ([ZK1])", color = OneUiColors.TextPrimary, fontSize = 13.5.sp)
                    }
                    if (encryptSms) {
                        OutlinedTextField(
                            value = peerSecret,
                            onValueChange = { peerSecret = it },
                            label = { Text("Shared secret passphrase") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showEncryptionDialog = false }) { Text("Done") }
            }
        )
    }
}

@Composable
private fun GoogleMessageBubble(
    text: String,
    isMine: Boolean,
    timestampMs: Long,
    showTimestamp: Boolean,
    prevSame: Boolean,
    nextSame: Boolean,
    encrypted: Boolean,
    attachmentType: String?,
    attachmentPath: String?,
    attachmentLabel: String?,
    attachmentDurationSec: Int,
    attachmentPreviewBase64: String?,
    playingPath: String?,
    onToggleVoice: (String) -> Unit
) {
    val shape = if (isMine) {
        RoundedCornerShape(
            topStart = 20.dp,
            bottomStart = 20.dp,
            topEnd = if (prevSame) 6.dp else 20.dp,
            bottomEnd = if (nextSame) 6.dp else 20.dp
        )
    } else {
        RoundedCornerShape(
            topStart = if (prevSame) 6.dp else 20.dp,
            bottomStart = if (nextSame) 6.dp else 20.dp,
            topEnd = 20.dp,
            bottomEnd = 20.dp
        )
    }

    val bubbleColor = if (isMine) OutgoingBlue else IncomingSurface

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start
    ) {
        Surface(
            color = bubbleColor,
            shape = shape,
            modifier = Modifier.padding(
                start = if (isMine) 56.dp else 0.dp,
                end = if (isMine) 0.dp else 56.dp
            )
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                // Inline Photo preview
                if (attachmentType == "image") {
                    val bmp = remember(attachmentPreviewBase64, attachmentPath) {
                        decodeBase64Bitmap(attachmentPreviewBase64)
                            ?: attachmentPath?.takeIf { File(it).exists() }?.let { BitmapFactory.decodeFile(it) }
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = attachmentLabel ?: "Photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                                .clip(RoundedCornerShape(14.dp))
                        )
                        if (text.isNotBlank()) Spacer(Modifier.height(6.dp))
                    } else {
                        Text(
                            text = "Photo: ${attachmentLabel ?: "image"}",
                            color = Color.White,
                            fontSize = 13.5.sp
                        )
                    }
                }

                // Inline Voice message player
                if (attachmentType == "voice") {
                    val isPlaying = playingPath != null && playingPath == attachmentPath
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.2f))
                                .clickable {
                                    attachmentPath?.let(onToggleVoice)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isPlaying) "❚❚" else "▶",
                                color = Color.White,
                                fontSize = 12.sp
                            )
                        }
                        // Minimal waveform bars
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(10, 18, 13, 22, 16, 24, 12, 20, 14, 18, 9, 15).forEachIndexed { idx, h ->
                                val lit = isPlaying && idx < 6
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(h.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(if (lit) Color.White else Color.White.copy(alpha = 0.45f))
                                )
                            }
                        }
                        Text(
                            text = formatClock(attachmentDurationSec),
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = 12.sp
                        )
                    }
                    if (text.isNotBlank()) Spacer(Modifier.height(6.dp))
                }

                // File attachment pill
                if (attachmentType == "file") {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.22f))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FileTinyIcon(color = Color.White, size = 16.dp)
                        Text(
                            text = attachmentLabel ?: "File",
                            color = Color.White,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (text.isNotBlank()) Spacer(Modifier.height(6.dp))
                }

                if (text.isNotBlank()) {
                    Text(
                        text = text,
                        color = if (isMine) Color.White else OneUiColors.TextPrimary,
                        fontSize = 15.sp,
                        lineHeight = 20.sp
                    )
                }
            }
        }

        if (showTimestamp && timestampMs > 0L) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (encrypted) {
                    LockTinyIcon(color = OneUiColors.CallOutgoingGreen, size = 10.dp)
                }
                Text(
                    text = formatMessageTime(timestampMs),
                    color = OneUiColors.TextSecondary,
                    fontSize = 10.5.sp
                )
            }
        }
    }
}

@Composable
private fun TypingDotsBubble() {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(360L)
            tick = (tick + 1) % 3
        }
    }
    Surface(
        color = IncomingSurface,
        shape = RoundedCornerShape(20.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(3) { i ->
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            if (i == tick) Color(0xFF8AB4F8) else Color(0xFF55575E)
                        )
                )
            }
        }
    }
}

@Composable
private fun AttachTrayItem(
    label: String,
    bg: Color,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
        Spacer(Modifier.height(5.dp))
        Text(label, color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
    }
}

private fun decodeBase64Bitmap(base64: String?): Bitmap? {
    if (base64.isNullOrBlank()) return null
    return try {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Exception) {
        null
    }
}

// --- Pure Compose Vector Canvas Icons (0 external dependencies, 0 trackers) ---

@Composable
private fun SearchIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(color, radius = s * 0.31f, center = Offset(s * 0.42f, s * 0.42f), style = stroke)
        drawLine(color, Offset(s * 0.65f, s * 0.65f), Offset(s * 0.88f, s * 0.88f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}

@Composable
private fun MoreDotsIcon(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val cx = size.width / 2f
        val r = 1.7.dp.toPx()
        drawCircle(color, r, Offset(cx, size.height * 0.22f))
        drawCircle(color, r, Offset(cx, size.height * 0.50f))
        drawCircle(color, r, Offset(cx, size.height * 0.78f))
    }
}

@Composable
private fun BackArrowIcon(color: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val w = size.width; val h = size.height
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(w * 0.56f, h * 0.20f)
            lineTo(w * 0.24f, h * 0.50f)
            lineTo(w * 0.56f, h * 0.80f)
        }
        drawPath(p, color, style = stroke)
        drawLine(color, Offset(w * 0.26f, h * 0.50f), Offset(w * 0.82f, h * 0.50f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}

@Composable
private fun ChatBubbleIcon(color: Color, size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.14f, h * 0.18f)
            lineTo(w * 0.86f, h * 0.18f)
            lineTo(w * 0.86f, h * 0.70f)
            lineTo(w * 0.42f, h * 0.70f)
            lineTo(w * 0.18f, h * 0.88f)
            lineTo(w * 0.22f, h * 0.70f)
            lineTo(w * 0.14f, h * 0.70f)
            close()
        }
        drawPath(p, color, style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun GalleryTinyIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.12f, h * 0.16f),
            size = Size(w * 0.76f, h * 0.68f),
            cornerRadius = CornerRadius(3.dp.toPx()),
            style = Stroke(width = 1.7.dp.toPx())
        )
        drawCircle(color, radius = w * 0.08f, center = Offset(w * 0.34f, h * 0.38f))
        val m = Path().apply {
            moveTo(w * 0.18f, h * 0.74f)
            lineTo(w * 0.44f, h * 0.50f)
            lineTo(w * 0.62f, h * 0.66f)
            lineTo(w * 0.74f, h * 0.54f)
            lineTo(w * 0.84f, h * 0.74f)
        }
        drawPath(m, color, style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun CameraTinyIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(color, Offset(w * 0.10f, h * 0.28f), Size(w * 0.80f, h * 0.54f), CornerRadius(3.dp.toPx()), style = stroke)
        drawLine(color, Offset(w * 0.34f, h * 0.28f), Offset(w * 0.42f, h * 0.16f), 1.7.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(w * 0.42f, h * 0.16f), Offset(w * 0.58f, h * 0.16f), 1.7.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(w * 0.58f, h * 0.16f), Offset(w * 0.66f, h * 0.28f), 1.7.dp.toPx(), StrokeCap.Round)
        drawCircle(color, radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.55f), style = stroke)
    }
}

@Composable
private fun FileTinyIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.22f, h * 0.12f)
            lineTo(w * 0.62f, h * 0.12f)
            lineTo(w * 0.80f, h * 0.30f)
            lineTo(w * 0.80f, h * 0.88f)
            lineTo(w * 0.22f, h * 0.88f)
            close()
        }
        drawPath(p, color, style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun MicTinyIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round)
        drawRoundRect(color, Offset(w * 0.35f, h * 0.12f), Size(w * 0.30f, h * 0.48f), CornerRadius(6.dp.toPx()), style = stroke)
        val arc = Path().apply {
            moveTo(w * 0.22f, h * 0.46f)
            cubicTo(w * 0.22f, h * 0.74f, w * 0.78f, h * 0.74f, w * 0.78f, h * 0.46f)
        }
        drawPath(arc, color, style = stroke)
        drawLine(color, Offset(w * 0.50f, h * 0.70f), Offset(w * 0.50f, h * 0.88f), 1.7.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(w * 0.36f, h * 0.88f), Offset(w * 0.64f, h * 0.88f), 1.7.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun SendArrowIcon(color: Color, size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.14f, h * 0.16f)
            lineTo(w * 0.90f, h * 0.50f)
            lineTo(w * 0.14f, h * 0.84f)
            lineTo(w * 0.28f, h * 0.50f)
            close()
        }
        drawPath(p, color)
    }
}

@Composable
private fun LockTinyIcon(color: Color, size: Dp = 12.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        drawRoundRect(color, Offset(w * 0.20f, h * 0.46f), Size(w * 0.60f, h * 0.44f), CornerRadius(2.dp.toPx()))
        val shackle = Path().apply {
            moveTo(w * 0.32f, h * 0.46f)
            lineTo(w * 0.32f, h * 0.30f)
            cubicTo(w * 0.32f, h * 0.10f, w * 0.68f, h * 0.10f, w * 0.68f, h * 0.30f)
            lineTo(w * 0.68f, h * 0.46f)
        }
        drawPath(shackle, color, style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun PhoneTinyIcon(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width; val h = size.height
        val p = Path().apply {
            moveTo(w * 0.24f, h * 0.18f)
            lineTo(w * 0.42f, h * 0.18f)
            lineTo(w * 0.47f, h * 0.38f)
            lineTo(w * 0.36f, h * 0.47f)
            cubicTo(w * 0.42f, h * 0.60f, w * 0.50f, h * 0.66f, w * 0.60f, h * 0.70f)
            lineTo(w * 0.69f, h * 0.59f)
            lineTo(w * 0.85f, h * 0.65f)
            lineTo(w * 0.85f, h * 0.82f)
            cubicTo(w * 0.85f, h * 0.88f, w * 0.72f, h * 0.90f, w * 0.55f, h * 0.83f)
            cubicTo(w * 0.34f, h * 0.73f, w * 0.18f, h * 0.45f, w * 0.18f, h * 0.26f)
            close()
        }
        drawPath(p, color, style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
