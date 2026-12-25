package ir.jklqw.vaultsync.ui.screens.messages

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.telephony.SubscriptionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import ir.jklqw.vaultsync.core.model.MessagesFossifyLogic
import ir.jklqw.vaultsync.core.model.MessengerThreadItem
import ir.jklqw.vaultsync.core.model.PendingChatAttachment
import ir.jklqw.vaultsync.modules.media.VoiceAudioPlayer
import ir.jklqw.vaultsync.modules.media.VoiceRecorderHelper
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.delay
import java.io.File

private data class SimSlotOption(
    val subscriptionId: Int?,
    val label: String
)

@SuppressLint("MissingPermission")
private fun readAvailableSims(context: Context): List<SimSlotOption> {
    val fallback = listOf(SimSlotOption(null, "SIM 1"))
    val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
    if (!hasPerm) return fallback
    return try {
        val sm = context.getSystemService(SubscriptionManager::class.java)
        val list = sm?.activeSubscriptionInfoList.orEmpty()
        if (list.isEmpty()) fallback
        else list.mapIndexed { idx, info ->
            val carrier = info.displayName?.toString()?.take(8)?.ifBlank { "SIM ${idx + 1}" } ?: "SIM ${idx + 1}"
            SimSlotOption(info.subscriptionId, "SIM ${idx + 1} ($carrier)")
        }
    } catch (_: Exception) {
        fallback
    }
}

/**
 * FossifyOrg/Messages-inspired Conversation View:
 * - In-thread message search bar
 * - Dual-SIM selector pill for SMS
 * - Schedule Send dialog (+15m / +1h / Tomorrow)
 * - One-tap Copy OTP pill inside incoming SMS bubbles
 * - Photo, Camera, File, Voice note recording & playback, and [ZK1] E2EE dialog
 */
@Composable
fun MessagesConversationView(
    thread: MessengerThreadItem,
    aiThinking: Boolean,
    onBack: () -> Unit,
    onSendAiMessage: (threadId: String, text: String, attachment: PendingChatAttachment?) -> Unit,
    onDeleteAiThread: (threadId: String) -> Unit,
    onSendSms: (address: String, body: String, encryptOnWire: Boolean, peerSecret: String, attachment: PendingChatAttachment?, subscriptionId: Int?) -> Unit,
    onScheduleSms: (address: String, body: String, delayMinutes: Long, simLabel: String, subscriptionId: Int?, encryptOnWire: Boolean) -> Unit,
    onCreateAttachmentFromUri: (Uri, String) -> PendingChatAttachment?,
    onCreateBitmapAttachment: (Bitmap) -> PendingChatAttachment?,
    onPlaceCall: (String) -> Unit,
    onNotify: (String) -> Unit,
    onReportError: (String) -> Unit
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var pendingAttachment by remember { mutableStateOf<PendingChatAttachment?>(null) }
    var attachTrayOpen by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showEncryptionDialog by remember { mutableStateOf(false) }
    var showScheduleDialog by remember { mutableStateOf(false) }
    var searchInThread by remember { mutableStateOf(false) }
    var inThreadQuery by remember { mutableStateOf("") }
    var encryptSms by remember { mutableStateOf(false) }
    var peerSecret by remember { mutableStateOf("") }

    val availableSims = remember { readAvailableSims(context) }
    var selectedSimIdx by remember { mutableIntStateOf(0) }
    val activeSim = availableSims.getOrElse(selectedSimIdx) { SimSlotOption(null, "SIM 1") }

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
        else onReportError("Microphone permission is required for voice messages.")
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
            is MessengerThreadItem.SmsThread -> onSendSms(
                thread.address,
                text,
                encryptSms,
                peerSecret,
                att,
                activeSim.subscriptionId
            )
        }
    }

    val listState = rememberLazyListState()
    val isAi = thread is MessengerThreadItem.AiThread
    val avatarColor = remember(thread.title, isAi) {
        if (isAi) OneUiColors.AiAccent else msgAvatarColorFor(thread.title)
    }
    val initial = remember(thread.title) { thread.title.trim().firstOrNull()?.uppercase() ?: "?" }

    val filteredAiMsgs = remember(thread, inThreadQuery) {
        if (thread !is MessengerThreadItem.AiThread) emptyList()
        else if (inThreadQuery.isBlank()) thread.thread.messages
        else thread.thread.messages.filter { it.content.contains(inThreadQuery, ignoreCase = true) }
    }
    val filteredSmsMsgs = remember(thread, inThreadQuery) {
        if (thread !is MessengerThreadItem.SmsThread) emptyList()
        else if (inThreadQuery.isBlank()) thread.messages
        else thread.messages.filter { it.body.contains(inThreadQuery, ignoreCase = true) }
    }

    val totalCount = if (isAi) filteredAiMsgs.size + if (aiThinking) 1 else 0 else filteredSmsMsgs.size
    LaunchedEffect(totalCount) {
        if (totalCount > 0) listState.animateScrollToItem(totalCount - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack)
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Top App Bar
        Surface(color = Color(0xFF0E0F12), modifier = Modifier.fillMaxWidth()) {
            Column {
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
                        MsgBackArrowIcon(color = OneUiColors.TextPrimary)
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

                    Spacer(Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = thread.title,
                            color = OneUiColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = when (thread) {
                            is MessengerThreadItem.SmsThread ->
                                if (encryptSms && peerSecret.isNotBlank()) "End-to-end encrypted (ZK1)" else thread.address
                            is MessengerThreadItem.AiThread -> "AI Model • ${thread.thread.model}"
                        }
                        Text(
                            text = subtitle,
                            color = if (encryptSms && peerSecret.isNotBlank()) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // In-thread Search button
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable {
                                searchInThread = !searchInThread
                                if (!searchInThread) inThreadQuery = ""
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        MsgSearchIcon(
                            color = if (searchInThread) OneUiColors.SimBlue else OneUiColors.TextPrimary,
                            size = 17.dp
                        )
                    }

                    if (thread is MessengerThreadItem.SmsThread) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { onPlaceCall(thread.address) },
                            contentAlignment = Alignment.Center
                        ) {
                            MsgPhoneIcon(color = OneUiColors.TextPrimary)
                        }
                    }

                    Box {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { showMoreMenu = true },
                            contentAlignment = Alignment.Center
                        ) {
                            MsgMoreDotsIcon(color = OneUiColors.TextPrimary)
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                            containerColor = OneUiColors.CardElevated
                        ) {
                            if (thread is MessengerThreadItem.SmsThread) {
                                DropdownMenuItem(
                                    text = { Text("ZK1 E2EE encryption", color = OneUiColors.TextPrimary) },
                                    onClick = { showMoreMenu = false; showEncryptionDialog = true }
                                )
                                DropdownMenuItem(
                                    text = { Text("Schedule SMS", color = OneUiColors.TextPrimary) },
                                    onClick = { showMoreMenu = false; showScheduleDialog = true }
                                )
                            }
                            if (thread is MessengerThreadItem.AiThread) {
                                DropdownMenuItem(
                                    text = { Text("Delete AI conversation", color = OneUiColors.CallMissedRed) },
                                    onClick = { showMoreMenu = false; onDeleteAiThread(thread.thread.id) }
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = searchInThread) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(MsgSearchBarBg)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (inThreadQuery.isEmpty()) {
                                Text("Search in this conversation...", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                            }
                            BasicTextField(
                                value = inThreadQuery,
                                onValueChange = { inThreadQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 13.5.sp),
                                cursorBrush = SolidColor(OneUiColors.SimBlue),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (inThreadQuery.isNotEmpty()) {
                            Text(
                                "✕",
                                color = OneUiColors.TextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clickable { inThreadQuery = "" }
                                    .padding(4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Message Stream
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
                    itemsIndexed(filteredAiMsgs, key = { _, m -> m.id }) { idx, msg ->
                        val isMine = msg.role == "user"
                        val prevSame = idx > 0 && filteredAiMsgs[idx - 1].role == msg.role
                        val nextSame = idx < filteredAiMsgs.lastIndex && filteredAiMsgs[idx + 1].role == msg.role
                        if (!prevSame && idx > 0) Spacer(Modifier.height(6.dp))
                        MessageBubble(
                            text = msg.content,
                            isMine = isMine,
                            isAiBubble = !isMine,
                            timestampMs = msg.timestampMs,
                            showTimestamp = !nextSame,
                            prevSame = prevSame,
                            nextSame = nextSame,
                            encrypted = false,
                            otpCode = null,
                            onCopyOtp = {},
                            attachmentType = msg.attachmentType,
                            attachmentPath = msg.attachmentPath,
                            attachmentLabel = msg.attachmentLabel,
                            attachmentDurationSec = msg.attachmentDurationSec,
                            attachmentPreviewBase64 = msg.attachmentPreviewBase64,
                            playingPath = playingPath,
                            onToggleVoice = { path -> VoiceAudioPlayer.toggle(path) { playingPath = it } }
                        )
                    }
                    if (aiThinking) {
                        item {
                            Spacer(Modifier.height(6.dp))
                            AiTypingBubble()
                        }
                    }
                }

                is MessengerThreadItem.SmsThread -> {
                    itemsIndexed(filteredSmsMsgs, key = { _, m -> m.id }) { idx, sms ->
                        val prevSame = idx > 0 && filteredSmsMsgs[idx - 1].isOutgoing == sms.isOutgoing
                        val nextSame = idx < filteredSmsMsgs.lastIndex && filteredSmsMsgs[idx + 1].isOutgoing == sms.isOutgoing
                        val otp = remember(sms.body, sms.isOutgoing) {
                            if (!sms.isOutgoing) MessagesFossifyLogic.extractOtpCode(sms.body) else null
                        }
                        if (!prevSame && idx > 0) Spacer(Modifier.height(6.dp))
                        MessageBubble(
                            text = sms.body,
                            isMine = sms.isOutgoing,
                            isAiBubble = false,
                            timestampMs = sms.timestampMs,
                            showTimestamp = !nextSame,
                            prevSame = prevSame,
                            nextSame = nextSame,
                            encrypted = sms.isWireEncrypted,
                            otpCode = otp,
                            onCopyOtp = { code ->
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("OTP", code))
                                onNotify("Copied OTP: $code")
                            },
                            attachmentType = sms.attachmentType,
                            attachmentPath = sms.attachmentPath,
                            attachmentLabel = sms.attachmentLabel,
                            attachmentDurationSec = sms.attachmentDurationSec,
                            attachmentPreviewBase64 = sms.attachmentPreviewBase64,
                            playingPath = playingPath,
                            onToggleVoice = { path -> VoiceAudioPlayer.toggle(path) { playingPath = it } }
                        )
                    }
                }
            }
        }

        // Attachment Tray
        AnimatedVisibility(
            visible = attachTrayOpen && !isRecording,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Surface(color = Color(0xFF141519), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    AttachOption("Gallery", Color(0xFF34A853), { photoPickerLauncher.launch("image/*") }) {
                        MsgGalleryIcon(Color.White, 20.dp)
                    }
                    AttachOption("Camera", Color(0xFF4F8CFF), { cameraLauncher.launch(null) }) {
                        MsgCameraIcon(Color.White, 20.dp)
                    }
                    AttachOption("File", Color(0xFFAB47BC), { filePickerLauncher.launch(arrayOf("*/*")) }) {
                        MsgFileIcon(Color.White, 20.dp)
                    }
                    AttachOption("Voice", Color(0xFFE37400), {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (granted) startVoiceRecording() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }) {
                        MsgMicIcon(Color.White, 20.dp)
                    }
                    if (thread is MessengerThreadItem.SmsThread) {
                        AttachOption(
                            label = if (encryptSms) "ZK1 On" else "ZK1",
                            bg = if (encryptSms) OneUiColors.CallOutgoingGreen else Color(0xFF3A3C42),
                            onClick = { attachTrayOpen = false; showEncryptionDialog = true }
                        ) {
                            MsgLockIcon(Color.White, 18.dp)
                        }
                    }
                }
            }
        }

        // Pending Attachment Strip
        AnimatedVisibility(visible = pendingAttachment != null && !isRecording) {
            pendingAttachment?.let { att ->
                Surface(color = Color(0xFF15161A), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (att.type == "image" && !att.previewBase64.isNullOrBlank()) {
                            val bmp = remember(att.previewBase64) { decodeMsgBase64Bitmap(att.previewBase64) }
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = att.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(att.label, color = OneUiColors.TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Attached ${att.type}", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                        }
                        Box(
                            modifier = Modifier
                                .size(28.dp)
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

        // Dual-SIM & Schedule Strip for SMS threads (Fossify Messages pattern)
        if (thread is MessengerThreadItem.SmsThread && !isRecording) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(OneUiColors.OledBlack)
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(OneUiColors.CardSurface)
                            .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(10.dp))
                            .clickable {
                                if (availableSims.size > 1) {
                                    selectedSimIdx = (selectedSimIdx + 1) % availableSims.size
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = activeSim.label,
                            color = OneUiColors.SimBlue,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (encryptSms && peerSecret.isNotBlank()) {
                        Text("ZK1 Active", color = OneUiColors.CallOutgoingGreen, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(
                    text = "Schedule ⏱",
                    color = OneUiColors.TextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showScheduleDialog = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        // Bottom Composer Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OneUiColors.OledBlack)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isRecording) {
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
                        Box(Modifier.size(10.dp).clip(CircleShape).background(OneUiColors.CallMissedRed))
                        Text("Recording  ${formatMsgClock(recordSeconds)}", color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(
                        "Cancel",
                        color = Color(0xFFFF8A82),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clickable {
                                isRecording = false
                                recorderHelper.stopAndCancel()
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(MsgOutgoingBlue)
                        .clickable {
                            val result = recorderHelper.stopRecording()
                            isRecording = false
                            if (result != null) {
                                val (file, sec) = result
                                sendCurrentMessage(
                                    PendingChatAttachment("voice", file.absolutePath, "Voice message", sec)
                                )
                            } else {
                                onReportError("Voice recording was too short.")
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    MsgSendArrowIcon(Color.White, 20.dp)
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (attachTrayOpen) Color(0xFF2B3A55) else MsgComposerBg)
                        .clickable { attachTrayOpen = !attachTrayOpen },
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (attachTrayOpen) "×" else "+", color = OneUiColors.TextPrimary, fontSize = 22.sp)
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MsgComposerBg)
                        .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f).padding(vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
                        if (draft.isEmpty()) {
                            Text(
                                text = if (isAi) "Ask AI..." else "Text message",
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
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable { photoPickerLauncher.launch("image/*") },
                        contentAlignment = Alignment.Center
                    ) {
                        MsgGalleryIcon(OneUiColors.TextSecondary, 19.dp)
                    }
                }

                val hasPayload = draft.isNotBlank() || pendingAttachment != null
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (hasPayload) MsgOutgoingBlue else Color(0xFF004A77))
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
                    if (hasPayload) MsgSendArrowIcon(Color.White, 19.dp)
                    else MsgMicIcon(Color(0xFFC2E7FF), 19.dp)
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

    if (showScheduleDialog && thread is MessengerThreadItem.SmsThread) {
        AlertDialog(
            onDismissRequest = { showScheduleDialog = false },
            containerColor = OneUiColors.CardSurface,
            title = { Text("Schedule SMS", color = OneUiColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (draft.isBlank()) "Type a message in the composer first, then choose a delay:"
                        else "Send \"${draft.take(60)}\" via ${activeSim.label}:",
                        color = OneUiColors.TextSecondary,
                        fontSize = 12.5.sp
                    )
                    listOf(15L to "In 15 minutes", 60L to "In 1 hour", 720L to "In 12 hours").forEach { (mins, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(OneUiColors.CardElevated)
                                .clickable(enabled = draft.isNotBlank()) {
                                    val body = draft.trim()
                                    draft = ""
                                    showScheduleDialog = false
                                    onScheduleSms(
                                        thread.address,
                                        body,
                                        mins,
                                        activeSim.label,
                                        activeSim.subscriptionId,
                                        encryptSms
                                    )
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(label, color = if (draft.isNotBlank()) OneUiColors.TextPrimary else OneUiColors.TextSecondary, fontSize = 13.5.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showScheduleDialog = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun MessageBubble(
    text: String,
    isMine: Boolean,
    isAiBubble: Boolean,
    timestampMs: Long,
    showTimestamp: Boolean,
    prevSame: Boolean,
    nextSame: Boolean,
    encrypted: Boolean,
    otpCode: String?,
    onCopyOtp: (String) -> Unit,
    attachmentType: String?,
    attachmentPath: String?,
    attachmentLabel: String?,
    attachmentDurationSec: Int,
    attachmentPreviewBase64: String?,
    playingPath: String?,
    onToggleVoice: (String) -> Unit
) {
    val shape = if (isMine) {
        RoundedCornerShape(20.dp, if (prevSame) 6.dp else 20.dp, if (nextSame) 6.dp else 20.dp, 20.dp)
    } else {
        RoundedCornerShape(if (prevSame) 6.dp else 20.dp, 20.dp, 20.dp, if (nextSame) 6.dp else 20.dp)
    }

    val bubbleColor = when {
        isMine -> MsgOutgoingBlue
        isAiBubble -> OneUiColors.AiBubbleBg
        else -> MsgIncomingSurface
    }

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
                if (attachmentType == "image") {
                    val bmp = remember(attachmentPreviewBase64, attachmentPath) {
                        decodeMsgBase64Bitmap(attachmentPreviewBase64)
                            ?: attachmentPath?.takeIf { File(it).exists() }?.let { BitmapFactory.decodeFile(it) }
                    }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = attachmentLabel ?: "Photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().height(185.dp).clip(RoundedCornerShape(14.dp))
                        )
                        if (text.isNotBlank()) Spacer(Modifier.height(6.dp))
                    }
                }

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
                                .clickable { attachmentPath?.let(onToggleVoice) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(if (isPlaying) "❚❚" else "▶", color = Color.White, fontSize = 12.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf(10, 18, 13, 22, 16, 24, 12, 20, 14, 18, 9, 15).forEachIndexed { idx, h ->
                                val lit = isPlaying && idx < 6
                                Box(
                                    Modifier.width(3.dp).height(h.dp).clip(RoundedCornerShape(50))
                                        .background(if (lit) Color.White else Color.White.copy(alpha = 0.45f))
                                )
                            }
                        }
                        Text(formatMsgClock(attachmentDurationSec), color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
                    }
                    if (text.isNotBlank()) Spacer(Modifier.height(6.dp))
                }

                if (attachmentType == "file") {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.22f))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MsgFileIcon(Color.White, 16.dp)
                        Text(attachmentLabel ?: "File", color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

                if (otpCode != null) {
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(OneUiColors.CallOutgoingGreen.copy(alpha = 0.22f))
                            .clickable { onCopyOtp(otpCode) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "Copy OTP: $otpCode",
                            color = OneUiColors.CallOutgoingGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        if (showTimestamp && timestampMs > 0L) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (encrypted) MsgLockIcon(OneUiColors.CallOutgoingGreen, 10.dp)
                Text(formatMsgTime(timestampMs), color = OneUiColors.TextSecondary, fontSize = 10.5.sp)
            }
        }
    }
}

@Composable
private fun AiTypingBubble() {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(360L)
            tick = (tick + 1) % 3
        }
    }
    Surface(color = OneUiColors.AiBubbleBg, shape = RoundedCornerShape(20.dp)) {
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
                        .background(if (i == tick) OneUiColors.AiAccent else Color(0xFF55575E))
                )
            }
        }
    }
}

@Composable
private fun AttachOption(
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
            modifier = Modifier.size(46.dp).clip(CircleShape).background(bg),
            contentAlignment = Alignment.Center
        ) { icon() }
        Spacer(Modifier.height(4.dp))
        Text(label, color = OneUiColors.TextSecondary, fontSize = 11.sp)
    }
}
