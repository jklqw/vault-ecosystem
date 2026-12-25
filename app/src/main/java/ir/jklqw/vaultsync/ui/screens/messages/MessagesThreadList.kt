package ir.jklqw.vaultsync.ui.screens.messages

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.model.MessagesFossifyLogic
import ir.jklqw.vaultsync.core.model.MessengerThreadItem
import ir.jklqw.vaultsync.modules.ai.ModelDirectory
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * FossifyOrg/Messages-inspired Inbox View:
 * - Pin / Archive / Mark Unread / Delete via long-press selection bar or horizontal swipe
 * - One-tap OTP verification code copy chip directly on SMS rows
 * - Clean separation of AI Chat hub (with quick model launcher chips) vs SMS inbox vs Archived
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessagesThreadList(
    state: VaultUiState,
    selectedSubTab: MessagesSubTab,
    onSelectThread: (String) -> Unit,
    onOpenSmsConversation: (String) -> Unit,
    onStartModelConversation: (String) -> Unit,
    onOpenNewChat: () -> Unit,
    onRequestSmsRole: () -> Unit,
    onTogglePin: (String) -> Unit,
    onToggleArchive: (String) -> Unit,
    onToggleUnread: (String) -> Unit,
    onDeleteAiThread: (String) -> Unit,
    onCancelScheduledSms: (String) -> Unit,
    onNotify: (String) -> Unit,
    topBarTrailing: @Composable (() -> Unit)? = null
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var showMenu by remember { mutableStateOf(false) }
    var selectedThreadKey by remember { mutableStateOf<String?>(null) }

    val meta = state.messagesMeta
    val matchingThreads = remember(state.messengerThreads, meta, selectedSubTab, searchQuery) {
        MessagesFossifyLogic.filterAndSortThreads(state.messengerThreads, meta, selectedSubTab, searchQuery)
    }

    val quickContacts = remember(state.contacts, searchQuery, selectedSubTab) {
        if (searchQuery.isBlank() || selectedSubTab == MessagesSubTab.AI_CHAT) emptyList()
        else state.contacts.filter {
            it.displayName.contains(searchQuery, ignoreCase = true) ||
                it.phones.any { p -> p.contains(searchQuery, ignoreCase = true) }
        }.take(4)
    }

    val quickModels = remember(searchQuery, state.serverConfig.aiModelName, selectedSubTab) {
        if (searchQuery.isBlank() || selectedSubTab == MessagesSubTab.SMS) emptyList()
        else ModelDirectory.search(searchQuery, state.serverConfig.aiModelName).take(5)
    }

    val selectedThread = matchingThreads.firstOrNull { it.threadKey == selectedThreadKey }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 152.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Top Search Pill + Avatar
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(MsgSearchBarBg)
                        .padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MsgSearchIcon(color = OneUiColors.TextSecondary, size = 18.dp)
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = when (selectedSubTab) {
                                    MessagesSubTab.AI_CHAT -> "Search AI threads or models"
                                    MessagesSubTab.ARCHIVED -> "Search archived conversations"
                                    MessagesSubTab.SMS -> "Search SMS or contacts"
                                    MessagesSubTab.ALL -> "Search messages, contacts, or AI"
                                },
                                color = OneUiColors.TextSecondary,
                                fontSize = 14.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 14.5.sp),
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
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable { showMenu = true },
                                contentAlignment = Alignment.Center
                            ) {
                                MsgMoreDotsIcon(color = OneUiColors.TextSecondary)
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
                Spacer(Modifier.height(8.dp))
            }

            // Fossify-style Contextual Thread Action Bar on Long-Press
            item {
                AnimatedVisibility(visible = selectedThread != null) {
                    selectedThread?.let { th ->
                        val isPinned = th.threadKey in meta.pinnedKeys
                        val isArchived = th.threadKey in meta.archivedKeys
                        val isUnread = th.threadKey in meta.unreadKeys
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xFF172036),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                                .border(1.dp, OneUiColors.SimBlue.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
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
                                        th.title,
                                        color = OneUiColors.TextPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = { selectedThreadKey = null }) {
                                        Text("Done", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    ThreadActionPill(if (isPinned) "Unpin" else "Pin", OneUiColors.SimBlue, Modifier.weight(1f)) {
                                        onTogglePin(th.threadKey)
                                        selectedThreadKey = null
                                    }
                                    ThreadActionPill(if (isArchived) "Unarchive" else "Archive", Color(0xFFF59E0B), Modifier.weight(1f)) {
                                        onToggleArchive(th.threadKey)
                                        selectedThreadKey = null
                                    }
                                    ThreadActionPill(if (isUnread) "Read" else "Unread", OneUiColors.TextPrimary, Modifier.weight(1f)) {
                                        onToggleUnread(th.threadKey)
                                        selectedThreadKey = null
                                    }
                                    if (th is MessengerThreadItem.AiThread) {
                                        ThreadActionPill("Delete", OneUiColors.CallMissedRed, Modifier.weight(1f)) {
                                            onDeleteAiThread(th.thread.id)
                                            selectedThreadKey = null
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Dedicated AI Quick Model Launcher Strip when on AI tab
            if (selectedSubTab == MessagesSubTab.AI_CHAT && searchQuery.isBlank()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Quick Start AI Model",
                            color = OneUiColors.AiAccent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf("gemini-2.5-flash", "gemini-2.5-pro", "claude-sonnet-4", "qwen-2.5-72b", "deepseek-r1").forEach { modelId ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(OneUiColors.AiBubbleBg)
                                        .border(1.dp, OneUiColors.AiAccent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                                        .clickable { onStartModelConversation(modelId) }
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Text(modelId, color = OneUiColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }

            // Scheduled SMS Queue Banner (Fossify Messages style)
            if (meta.scheduledSms.isNotEmpty() && selectedSubTab != MessagesSubTab.AI_CHAT) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xFF191D26),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "Scheduled SMS (${meta.scheduledSms.size})",
                                color = Color(0xFFF59E0B),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            meta.scheduledSms.take(3).forEach { sc ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "${sc.address} (${sc.simSlotLabel}) • ${formatMsgTime(sc.scheduledAtMs)}",
                                            color = OneUiColors.TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            sc.body,
                                            color = OneUiColors.TextSecondary,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    TextButton(onClick = { onCancelScheduledSms(sc.id) }) {
                                        Text("Cancel", color = OneUiColors.CallMissedRed, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Default SMS Role Prompt
            if (!state.setupReadiness.isDefaultSms && searchQuery.isBlank() && selectedSubTab != MessagesSubTab.AI_CHAT) {
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFF141E2E),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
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
                                    "Encrypt incoming SMS, copy OTP codes in one tap, and sync privately.",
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

            // Live Search Matches (Phone number, Contacts, AI Models)
            if (searchQuery.isNotBlank() && (quickContacts.isNotEmpty() || quickModels.isNotEmpty() || ModelDirectory.isLikelyPhoneNumber(searchQuery))) {
                if (ModelDirectory.isLikelyPhoneNumber(searchQuery)) {
                    item {
                        MsgRecipientRow(
                            title = "Send SMS to ${searchQuery.trim()}",
                            subtitle = "Start a new conversation",
                            avatarLabel = "#",
                            avatarColor = MsgOutgoingBlue,
                            onClick = { onOpenSmsConversation(searchQuery.trim()) }
                        )
                    }
                }
                items(quickContacts, key = { "qc_${it.id}" }) { contact ->
                    val phone = contact.phones.firstOrNull().orEmpty()
                    if (phone.isNotBlank()) {
                        MsgRecipientRow(
                            title = contact.displayName,
                            subtitle = phone,
                            avatarLabel = contact.displayName.take(1).uppercase(),
                            avatarColor = msgAvatarColorFor(contact.displayName),
                            onClick = { onOpenSmsConversation(phone) }
                        )
                    }
                }
                items(quickModels, key = { "qm_${it.id}" }) { model ->
                    MsgRecipientRow(
                        title = model.displayName,
                        subtitle = model.description,
                        avatarLabel = model.displayName.take(1).uppercase(),
                        avatarColor = OneUiColors.AiAccent,
                        onClick = { onStartModelConversation(model.id) }
                    )
                }
                if (matchingThreads.isNotEmpty()) {
                    item { HorizontalDivider(color = OneUiColors.Hairline, modifier = Modifier.padding(vertical = 6.dp)) }
                }
            }

            // Conversation List
            if (matchingThreads.isEmpty() && searchQuery.isBlank()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 68.dp, horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1A2233)),
                            contentAlignment = Alignment.Center
                        ) {
                            MsgChatBubbleIcon(color = Color(0xFF8AB4F8), size = 26.dp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = when (selectedSubTab) {
                                MessagesSubTab.ARCHIVED -> "No archived conversations"
                                MessagesSubTab.AI_CHAT -> "No AI chats yet"
                                else -> "No conversations yet"
                            },
                            color = OneUiColors.TextPrimary,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when (selectedSubTab) {
                                MessagesSubTab.ARCHIVED -> "Long-press or swipe right on any chat to archive it."
                                MessagesSubTab.AI_CHAT -> "Tap any model chip above or Start chat to begin an encrypted AI session."
                                else -> "Long-press a thread to Pin, Archive, or Mark Unread."
                            },
                            color = OneUiColors.TextSecondary,
                            fontSize = 12.5.sp
                        )
                    }
                }
            } else {
                items(matchingThreads, key = { it.threadKey }) { item ->
                    val isPinned = item.threadKey in meta.pinnedKeys
                    val isUnread = item.threadKey in meta.unreadKeys
                    val isSelected = item.threadKey == selectedThreadKey
                    val otpCode = remember(item.preview, item is MessengerThreadItem.SmsThread) {
                        if (item is MessengerThreadItem.SmsThread) MessagesFossifyLogic.extractOtpCode(item.preview) else null
                    }
                    var swipeX by remember { mutableFloatStateOf(0f) }

                    FossifyThreadRow(
                        item = item,
                        isPinned = isPinned,
                        isUnread = isUnread,
                        isSelected = isSelected,
                        otpCode = otpCode,
                        onCopyOtp = { code ->
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("OTP", code))
                            onNotify("Copied OTP code: $code")
                        },
                        onClick = {
                            if (selectedThreadKey != null) {
                                selectedThreadKey = if (isSelected) null else item.threadKey
                            } else {
                                onSelectThread(item.threadKey)
                            }
                        },
                        onLongClick = { selectedThreadKey = item.threadKey },
                        modifier = Modifier.pointerInput(item.threadKey) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (swipeX > 110f) {
                                        onToggleArchive(item.threadKey)
                                    } else if (swipeX < -110f) {
                                        onTogglePin(item.threadKey)
                                    }
                                    swipeX = 0f
                                },
                                onDragCancel = { swipeX = 0f },
                                onHorizontalDrag = { _, dragAmount ->
                                    swipeX += dragAmount
                                }
                            )
                        }
                    )
                }
            }
        }

        // Start Chat FAB
        Surface(
            onClick = onOpenNewChat,
            shape = RoundedCornerShape(18.dp),
            color = if (selectedSubTab == MessagesSubTab.AI_CHAT) Color(0xFF4C1D95) else Color(0xFF004A77),
            shadowElevation = 6.dp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 84.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MsgChatBubbleIcon(
                    color = if (selectedSubTab == MessagesSubTab.AI_CHAT) Color(0xFFE9D5FF) else Color(0xFFC2E7FF),
                    size = 18.dp
                )
                Text(
                    text = if (selectedSubTab == MessagesSubTab.AI_CHAT) "New AI chat" else "Start chat",
                    color = if (selectedSubTab == MessagesSubTab.AI_CHAT) Color(0xFFE9D5FF) else Color(0xFFC2E7FF),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FossifyThreadRow(
    item: MessengerThreadItem,
    isPinned: Boolean,
    isUnread: Boolean,
    isSelected: Boolean,
    otpCode: String?,
    onCopyOtp: (String) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isAi = item is MessengerThreadItem.AiThread
    val avatarColor = remember(item.title, isAi) {
        if (isAi) OneUiColors.AiAccent else msgAvatarColorFor(item.title)
    }
    val initial = remember(item.title) { item.title.trim().firstOrNull()?.uppercase() ?: "?" }
    val isEncryptedSms = item is MessengerThreadItem.SmsThread && item.hasWireEncrypted
    val timeStr = remember(item.lastTimestampMs) { formatMsgTime(item.lastTimestampMs) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (isSelected) Color(0xFF1D2842) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(avatarColor.copy(alpha = 0.24f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initial,
                    color = avatarColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.title,
                            color = OneUiColors.TextPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isAi) {
                            Text(
                                text = "AI",
                                color = OneUiColors.AiAccent,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(OneUiColors.AiAccent.copy(alpha = 0.18f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                        if (isPinned) {
                            Text(
                                text = "PIN",
                                color = OneUiColors.SimBlue,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(OneUiColors.SimBlue.copy(alpha = 0.16f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isUnread) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(OneUiColors.SimBlue)
                            )
                        }
                        Text(
                            text = timeStr,
                            color = if (isUnread) OneUiColors.SimBlue else OneUiColors.TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (isEncryptedSms) {
                        MsgLockIcon(color = OneUiColors.CallOutgoingGreen, size = 12.dp)
                    }
                    Text(
                        text = item.preview.ifBlank { "No messages" },
                        color = if (isUnread) OneUiColors.TextPrimary else OneUiColors.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = if (isUnread) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Fossify-style One-Tap OTP Copy Pill directly in inbox
        if (otpCode != null) {
            Row(
                modifier = Modifier
                    .padding(start = 58.dp, top = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(OneUiColors.CallOutgoingGreen.copy(alpha = 0.16f))
                    .border(1.dp, OneUiColors.CallOutgoingGreen.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                    .clickable { onCopyOtp(otpCode) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Copy OTP: $otpCode",
                    color = OneUiColors.CallOutgoingGreen,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ThreadActionPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(color.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = color, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
