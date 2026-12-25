package ir.jklqw.vaultsync.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import ir.jklqw.vaultsync.core.model.MessengerThreadItem
import ir.jklqw.vaultsync.core.model.PendingChatAttachment
import ir.jklqw.vaultsync.modules.media.VoiceAudioPlayer
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import ir.jklqw.vaultsync.ui.screens.messages.MessagesConversationView
import ir.jklqw.vaultsync.ui.screens.messages.MessagesNewChatScreen
import ir.jklqw.vaultsync.ui.screens.messages.MessagesThreadList

/**
 * Modular Messenger Screen coordinator (FossifyOrg/Messages patterns + clean AI Chat separation).
 * Delegates UI responsibilities to `ui/screens/messages/`:
 * - `MessagesThreadList` (Pin / Archive / Unread / Swipe / One-Tap OTP Copy / AI quick strip)
 * - `MessagesConversationView` (Dual-SIM selector, Schedule SMS, In-thread search, Voice/Media/ZK1)
 * - `MessagesNewChatScreen` (Contacts + AI Model picker)
 */
@Composable
fun MessengerScreen(
    state: VaultUiState,
    selectedSubTab: MessagesSubTab,
    onSelectThread: (String?) -> Unit,
    onOpenSmsConversation: (address: String) -> Unit,
    onStartModelConversation: (modelId: String) -> Unit,
    onSendAiMessage: (threadId: String, text: String, attachment: PendingChatAttachment?) -> Unit,
    onDeleteAiThread: (threadId: String) -> Unit,
    onSendSms: (address: String, body: String, encryptOnWire: Boolean, peerSecret: String, attachment: PendingChatAttachment?, subscriptionId: Int?) -> Unit,
    onScheduleSms: (address: String, body: String, delayMinutes: Long, simLabel: String, subscriptionId: Int?, encryptOnWire: Boolean) -> Unit,
    onCancelScheduledSms: (id: String) -> Unit,
    onTogglePinThread: (threadKey: String) -> Unit,
    onToggleArchiveThread: (threadKey: String) -> Unit,
    onToggleUnreadThread: (threadKey: String) -> Unit,
    onCreateAttachmentFromUri: (Uri, String) -> PendingChatAttachment?,
    onCreateBitmapAttachment: (Bitmap) -> PendingChatAttachment?,
    onPlaceCall: (String) -> Unit,
    onRequestSmsRole: () -> Unit,
    onNotify: (String) -> Unit,
    onReportError: (String) -> Unit,
    onComposingStateChange: (Boolean) -> Unit = {},
    topBarTrailing: @Composable (() -> Unit)? = null
) {
    var showNewChat by remember { mutableStateOf(false) }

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
        MessagesConversationView(
            thread = activeThread,
            aiThinking = state.aiThinking,
            onBack = {
                VoiceAudioPlayer.stop()
                onSelectThread(null)
            },
            onSendAiMessage = onSendAiMessage,
            onDeleteAiThread = onDeleteAiThread,
            onSendSms = onSendSms,
            onScheduleSms = onScheduleSms,
            onCreateAttachmentFromUri = onCreateAttachmentFromUri,
            onCreateBitmapAttachment = onCreateBitmapAttachment,
            onPlaceCall = onPlaceCall,
            onNotify = onNotify,
            onReportError = onReportError
        )
        return
    }

    if (showNewChat) {
        MessagesNewChatScreen(
            contacts = state.contacts,
            defaultModel = state.serverConfig.aiModelName,
            startInAiMode = selectedSubTab == MessagesSubTab.AI_CHAT,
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

    MessagesThreadList(
        state = state,
        selectedSubTab = selectedSubTab,
        onSelectThread = { onSelectThread(it) },
        onOpenSmsConversation = onOpenSmsConversation,
        onStartModelConversation = onStartModelConversation,
        onOpenNewChat = { showNewChat = true },
        onRequestSmsRole = onRequestSmsRole,
        onTogglePin = onTogglePinThread,
        onToggleArchive = onToggleArchiveThread,
        onToggleUnread = onToggleUnreadThread,
        onDeleteAiThread = onDeleteAiThread,
        onCancelScheduledSms = onCancelScheduledSms,
        onNotify = onNotify,
        topBarTrailing = topBarTrailing
    )
}
