package ir.jklqw.vaultsync.ui.screens.overview

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.DashboardGadgetConfig
import ir.jklqw.vaultsync.core.model.GadgetSize
import ir.jklqw.vaultsync.core.model.GadgetType
import ir.jklqw.vaultsync.core.model.MessengerThreadItem
import ir.jklqw.vaultsync.core.model.SyncModule
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalContext
import ir.jklqw.vaultsync.core.launcher.DeviceQuickControls
import ir.jklqw.vaultsync.core.launcher.FocusTimerState
import ir.jklqw.vaultsync.core.launcher.LiveMediaState
import ir.jklqw.vaultsync.core.sensors.DeviceSensorsSnapshot
import ir.jklqw.vaultsync.core.sensors.SystemTelemetryLogic
import ir.jklqw.vaultsync.core.sensors.SystemTelemetrySnapshot
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.navigation.DriveSubTab
import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import ir.jklqw.vaultsync.ui.navigation.NotesSubTab
import ir.jklqw.vaultsync.ui.navigation.PhoneSubTab
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun RenderOverviewGadgetCard(
    gadget: DashboardGadgetConfig,
    state: VaultUiState,
    nowTime: LocalTime,
    nowDate: LocalDate,
    telemetry: SystemTelemetrySnapshot,
    sensors: DeviceSensorsSnapshot,
    firewallRunning: Boolean,
    blockedCount: Int,
    allowedCount: Int,
    privacyBlur: Boolean,
    interactive: Boolean,
    isVaultLocked: Boolean = false,
    onRequestUnlock: () -> Unit = {},
    onOpenPhoneTab: (PhoneSubTab) -> Unit,
    onOpenMessagesTab: (MessagesSubTab) -> Unit,
    onOpenNotesTab: (NotesSubTab) -> Unit,
    onOpenDriveTab: (DriveSubTab) -> Unit,
    onOpenSettings: () -> Unit,
    onSyncNow: () -> Unit,
    onLockVault: () -> Unit,
    onQuickSaveMemoir: (title: String, body: String) -> Unit,
    onQuickAiPrompt: (prompt: String) -> Unit,
    focusTimer: FocusTimerState = FocusTimerState(),
    liveMedia: LiveMediaState = LiveMediaState(),
    torchEnabled: Boolean = false,
    onStartFocusPreset: (minutes: Int, label: String) -> Unit = { _, _ -> },
    onToggleFocusTimer: () -> Unit = {},
    onStopFocusTimer: () -> Unit = {},
    onMediaPrev: () -> Unit = {},
    onMediaPlayPause: () -> Unit = {},
    onMediaNext: () -> Unit = {},
    onToggleTorch: () -> Unit = {},
    onToggleFirewall: () -> Unit = {}
) {
    val isVaultPrivateGadget = gadget.type in setOf(
        GadgetType.VAULT_STORAGE,
        GadgetType.GALLERY_SPOTLIGHT,
        GadgetType.SYNC_STATUS,
        GadgetType.UNREAD_PULSE,
        GadgetType.QUICK_NOTE,
        GadgetType.AI_QUICK_PROMPT,
        GadgetType.PINNED_BOOKMARKS
    )
    if (isVaultLocked && isVaultPrivateGadget) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(enabled = interactive, onClick = onRequestUnlock),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(gadget.type.title, color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Locked Vault", color = OneUiColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Tap to unlock encrypted data", color = OneUiColors.SimBlue, fontSize = 11.sp)
            }
        }
        return
    }

    when (gadget.type) {
        GadgetType.CPU_MONITOR -> CpuMonitorCard(gadget.size, telemetry)
        GadgetType.GPU_RENDER_MONITOR -> GpuRenderCard(gadget.size, telemetry)
        GadgetType.BATTERY_THERMAL -> BatteryThermalCard(gadget.size, telemetry)
        GadgetType.NETWORK_SPEED -> NetworkSpeedCard(gadget.size, telemetry, firewallRunning, blockedCount, interactive, onOpenSettings)
        GadgetType.COMPASS -> CompassGadgetCard(gadget.size, sensors)
        GadgetType.GYROSCOPE_LEVEL -> GyroLevelGadgetCard(gadget.size, sensors)
        GadgetType.SENSOR_SUITE -> SensorSuiteCard(gadget.size, sensors, telemetry)
        GadgetType.FOCUS_TIMER -> FocusTimerGadgetCard(
            size = gadget.size,
            timer = focusTimer,
            interactive = interactive,
            onToggle = onToggleFocusTimer,
            onStop = onStopFocusTimer,
            onStartPreset = onStartFocusPreset
        )
        GadgetType.MEDIA_PLAYER -> MediaPlayerGadgetCard(
            size = gadget.size,
            media = liveMedia,
            interactive = interactive,
            onPrev = onMediaPrev,
            onPlayPause = onMediaPlayPause,
            onNext = onMediaNext
        )
        GadgetType.QUICK_CONTROLS -> QuickControlsGadgetCard(
            torchEnabled = torchEnabled,
            firewallRunning = firewallRunning,
            isVaultLocked = isVaultLocked,
            interactive = interactive,
            onToggleTorch = onToggleTorch,
            onToggleFirewall = onToggleFirewall,
            onLockOrUnlock = if (isVaultLocked) onRequestUnlock else onLockVault
        )

        GadgetType.CLOCK_CALENDAR -> {
            val timeStr = remember(nowTime) {
                DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH).format(nowTime)
            }
            val dateStr = remember(nowDate) {
                DateTimeFormatter.ofPattern("EEE, MMM d", Locale.ENGLISH).format(nowDate)
            }
            val todayKey = nowDate.toString()
            val nextEvent = remember(state.calendarEvents, todayKey) {
                state.calendarEvents
                    .filter { it.dayKey >= todayKey }
                    .minByOrNull { "${it.dayKey} ${it.startTime}" }
                    ?: state.calendarEvents.firstOrNull()
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = interactive) { onOpenNotesTab(NotesSubTab.CALENDAR) },
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = timeStr,
                        color = OneUiColors.TextPrimary,
                        fontSize = if (gadget.size.colSpan == 1) 28.sp else 34.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = dateStr,
                        color = OneUiColors.SimBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (nextEvent != null) {
                    Text(
                        text = if (privacyBlur) "Next event • Hidden (Mask ON)"
                        else "Next: ${nextEvent.title} (${nextEvent.dayKey}${if (nextEvent.startTime.isNotBlank()) " ${nextEvent.startTime}" else ""})",
                        color = OneUiColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = if (gadget.size.rowSpan >= 2) 3 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text("No upcoming calendar events", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                }
            }
        }

        GadgetType.VAULT_STORAGE -> {
            val totalRecords = state.moduleCounts.values.sum()
            val mediaMb = state.galleryAssets.sumOf { it.uploadedSizeBytes } / (1024.0 * 1024.0)
            val galCount = state.moduleCounts[SyncModule.GALLERY] ?: 0
            val msgCount = (state.moduleCounts[SyncModule.SMS] ?: 0) + (state.moduleCounts[SyncModule.AI_CHAT] ?: 0)
            val noteCount = (state.moduleCounts[SyncModule.MEMOIR] ?: 0) + (state.moduleCounts[SyncModule.SYNCBOARD] ?: 0)

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = interactive) { onOpenDriveTab(DriveSubTab.STORAGE) },
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Vault Data", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Column {
                    Text("$totalRecords", color = OneUiColors.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("Media ${"%.1f".format(mediaMb)} MB", color = OneUiColors.SimBlue, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
                val denom = totalRecords.coerceAtLeast(1).toFloat()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(OneUiColors.CardElevated),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (galCount > 0) Box(Modifier.weight((galCount / denom).coerceAtLeast(0.08f)).height(6.dp).background(Color(0xFFF59E0B)))
                    if (msgCount > 0) Box(Modifier.weight((msgCount / denom).coerceAtLeast(0.08f)).height(6.dp).background(OneUiColors.SimBlue))
                    if (noteCount > 0) Box(Modifier.weight((noteCount / denom).coerceAtLeast(0.08f)).height(6.dp).background(OneUiColors.AiAccent))
                    Box(Modifier.weight(0.15f).height(6.dp).background(OneUiColors.CallOutgoingGreen.copy(alpha = 0.7f)))
                }
                if (gadget.size.colSpan >= 2 || gadget.size.rowSpan >= 2) {
                    Text(
                        text = "Gallery $galCount • Chats $msgCount • Notes $noteCount",
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        GadgetType.RESOURCE_FIREWALL -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = interactive, onClick = onOpenSettings),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("RAM & Disk", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (firewallRunning) "VPN ON" else "VPN OFF",
                        color = if (firewallRunning) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                MetricMiniBar("RAM ${telemetry.ramUsedMb}/${telemetry.ramTotalMb}MB", telemetry.ramRatio, OneUiColors.SimBlue)
                MetricMiniBar("Disk ${"%.0f".format(telemetry.storageUsedGb)}/${"%.0f".format(telemetry.storageTotalGb)}GB", telemetry.storageRatio, OneUiColors.AiAccent)
                Text(
                    text = "Blocked $blockedCount • OK $allowedCount",
                    color = OneUiColors.CallOutgoingGreen,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        GadgetType.GALLERY_SPOTLIGHT -> {
            val previewAssets = state.galleryAssets.take(if (gadget.size.colSpan == 1) 2 else 4)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = interactive) { onOpenDriveTab(DriveSubTab.GALLERY) },
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Gallery Spotlight", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("${state.galleryAssets.size} items", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                }
                if (previewAssets.isEmpty()) {
                    Text("Encrypted photos & videos appear here automatically.", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                } else if (privacyBlur) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF1F1C2C), Color(0xFF182030)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Hidden by Privacy Mask", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        previewAssets.forEach { asset ->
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
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(OneUiColors.CardElevated),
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
                                    Text("IMG", color = OneUiColors.TextSecondary, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        GadgetType.SYNC_STATUS -> {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Drive Sync", color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = state.lastSync?.let {
                            "Pushed ${it.pushed} • Verified ${it.hashesVerified} SHA-256"
                        } ?: "Auto-sync ready (SHA-256 verified)",
                        color = OneUiColors.CallOutgoingGreen,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onSyncNow,
                    enabled = interactive && !state.busy,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Text(if (state.busy) "..." else "Sync", fontSize = 11.5.sp)
                }
            }
        }

        GadgetType.UNREAD_PULSE -> {
            val missed = state.callList.count { it.callType == "MISSED" }
            val totalChats = state.messengerThreads.size
            val latest = state.messengerThreads.firstOrNull()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = interactive) { onOpenMessagesTab(MessagesSubTab.ALL) },
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Comms Pulse", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "$missed missed",
                        color = if (missed > 0) OneUiColors.CallMissedRed else OneUiColors.CallOutgoingGreen,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(enabled = interactive) { onOpenPhoneTab(PhoneSubTab.RECENTS) }
                    )
                    Text("• $totalChats chats", color = OneUiColors.TextPrimary, fontSize = 12.sp)
                }
                if (latest != null) {
                    Text(
                        text = if (privacyBlur) "Latest message masked" else "${latest.title}: ${latest.preview}",
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = if (gadget.size.rowSpan >= 2) 3 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        GadgetType.QUICK_NOTE -> {
            var noteText by remember { mutableStateOf("") }
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Quick Note", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "MEMOIR",
                        color = OneUiColors.AiAccent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable(enabled = interactive) { onOpenNotesTab(NotesSubTab.MEMOIR) }
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(OneUiColors.CardElevated)
                        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (noteText.isEmpty()) {
                            Text("Capture thought...", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                        }
                        BasicTextField(
                            value = noteText,
                            onValueChange = { noteText = it },
                            enabled = interactive,
                            singleLine = gadget.size.rowSpan == 1,
                            maxLines = if (gadget.size.rowSpan >= 2) 4 else 1,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 12.5.sp),
                            cursorBrush = SolidColor(OneUiColors.AiAccent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (noteText.isNotBlank()) OneUiColors.AiAccent else OneUiColors.IslandSurface)
                            .clickable(enabled = interactive && noteText.isNotBlank()) {
                                val t = noteText.trim()
                                onQuickSaveMemoir(t.take(36), t)
                                noteText = ""
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text("Save", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        GadgetType.AI_QUICK_PROMPT -> {
            var prompt by remember { mutableStateOf("") }
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Quick Prompt", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = state.serverConfig.aiModelName.ifBlank { "gemini-2.5-flash" },
                        color = OneUiColors.SimBlue,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(OneUiColors.CardElevated)
                        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (prompt.isEmpty()) {
                            Text("Ask your private model...", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                        }
                        BasicTextField(
                            value = prompt,
                            onValueChange = { prompt = it },
                            enabled = interactive,
                            singleLine = true,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 12.5.sp),
                            cursorBrush = SolidColor(OneUiColors.SimBlue),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (prompt.isNotBlank()) OneUiColors.SimBlue else OneUiColors.IslandSurface)
                            .clickable(enabled = interactive && prompt.isNotBlank()) {
                                val p = prompt.trim()
                                prompt = ""
                                onQuickAiPrompt(p)
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text("Ask", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        GadgetType.SECURITY_SHIELD -> {
            val mins = state.serverConfig.autoLockMinutes
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Security", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Column {
                    Text("AES-256-GCM", color = OneUiColors.CallOutgoingGreen, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                    Text(if (mins > 0) "Auto-lock: ${mins}m" else "Auto-lock: Off", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(OneUiColors.CallMissedRed.copy(alpha = 0.18f))
                        .clickable(enabled = interactive, onClick = onLockVault)
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Lock Now", color = Color(0xFFFF8A82), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        GadgetType.PINNED_BOOKMARKS -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = interactive) { onOpenNotesTab(NotesSubTab.LINKS) },
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Bookmarks", color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("${state.bookmarks.size}", color = OneUiColors.TextSecondary, fontSize = 11.sp)
                }
                if (state.bookmarks.isEmpty()) {
                    Text("Save links from Notes → Links.", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                } else {
                    state.bookmarks.take(if (gadget.size.rowSpan >= 2) 4 else 2).forEach { b ->
                        Column {
                            Text(b.title, color = OneUiColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (privacyBlur) "https://••••••" else b.url, color = OneUiColors.SimBlue, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// Phase 9 Dedicated Hardware Telemetry & Sensor Canvas Gadgets
// ============================================================================

@Composable
private fun CpuMonitorCard(size: GadgetSize, t: SystemTelemetrySnapshot) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("CPU", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (t.curAvgFreqMhz > 0) "${t.curAvgFreqMhz} MHz" else "${t.coreCount} cores",
                color = OneUiColors.SimBlue,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = "${t.cpuPercent.roundToInt()}%",
                color = OneUiColors.TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            if (t.maxFreqMhz > 0 && size.colSpan >= 2) {
                Text("Max ${t.maxFreqMhz} MHz • ${t.coreCount} cores", color = OneUiColors.TextSecondary, fontSize = 10.5.sp)
            }
        }

        // Live CPU Sparkline
        SparklineCanvas(
            values = t.cpuHistory,
            strokeColor = OneUiColors.SimBlue,
            modifier = Modifier
                .fillMaxWidth()
                .height(if (size.rowSpan >= 2) 46.dp else 26.dp)
        )

        // Per-core bars when wider or taller
        if (size != GadgetSize.COMPACT && t.coreLoadPercents.isNotEmpty()) {
            val coresToShow = t.coreLoadPercents.take(8)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                coresToShow.forEach { load ->
                    val frac = (load / 100f).coerceIn(0.12f, 1f)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height((22f * frac).dp)
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(
                                if (load > 80f) OneUiColors.CallMissedRed
                                else if (load > 55f) Color(0xFFF59E0B)
                                else OneUiColors.CallOutgoingGreen
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun GpuRenderCard(size: GadgetSize, t: SystemTelemetrySnapshot) {
    val label = if (t.gpuPercent != null) "GPU" else "GPU / Render"
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text("${t.fps} FPS", color = OneUiColors.CallOutgoingGreen, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = "${t.gpuRenderPercent.roundToInt()}%",
                color = OneUiColors.TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "${"%.1f".format(t.frameTimeMs)}ms",
                color = OneUiColors.TextSecondary,
                fontSize = 10.5.sp
            )
        }

        SparklineCanvas(
            values = t.gpuHistory,
            strokeColor = OneUiColors.AiAccent,
            modifier = Modifier
                .fillMaxWidth()
                .height(if (size.rowSpan >= 2) 48.dp else 24.dp)
        )

        Text(
            text = t.gpuName,
            color = OneUiColors.TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BatteryThermalCard(size: GadgetSize, t: SystemTelemetrySnapshot) {
    val barColor = when {
        t.isCharging -> OneUiColors.CallOutgoingGreen
        t.batteryPercent <= 20 -> OneUiColors.CallMissedRed
        else -> OneUiColors.SimBlue
    }
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Battery", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (t.isCharging) "Charging" else "${"%.1f".format(t.batteryTempC)}°C",
                color = if (t.batteryTempC >= 40f) OneUiColors.CallMissedRed else barColor,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Text(
            text = "${t.batteryPercent}%",
            color = OneUiColors.TextPrimary,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(RoundedCornerShape(50))
                .background(OneUiColors.CardElevated)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth((t.batteryPercent / 100f).coerceIn(0.05f, 1f))
                    .height(7.dp)
                    .clip(RoundedCornerShape(50))
                    .background(barColor)
            )
        }

        Text(
            text = "${"%.1f".format(t.batteryTempC)}°C • ${t.batteryVoltageMv}mV${if (size.colSpan >= 2) " • ${t.batteryCurrentMa}mA" else ""}",
            color = OneUiColors.TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun NetworkSpeedCard(
    size: GadgetSize,
    t: SystemTelemetrySnapshot,
    firewallRunning: Boolean,
    blockedCount: Int,
    interactive: Boolean,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clickable(enabled = interactive, onClick = onOpenSettings),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Network", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (firewallRunning) "VPN" else "Direct",
                color = if (firewallRunning) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = "↓ ${SystemTelemetryLogic.formatSpeedBytesPerSec(t.rxBytesPerSec)}",
                color = OneUiColors.CallOutgoingGreen,
                fontSize = if (size.colSpan >= 2) 15.sp else 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = "↑ ${SystemTelemetryLogic.formatSpeedBytesPerSec(t.txBytesPerSec)}",
                color = OneUiColors.SimBlue,
                fontSize = if (size.colSpan >= 2) 14.sp else 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
        Text(
            text = "Firewall blocked: $blockedCount",
            color = OneUiColors.TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CompassGadgetCard(size: GadgetSize, s: DeviceSensorsSnapshot) {
    val headingInt = s.azimuthDeg.roundToInt() % 360
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Compass", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(
                text = "${headingInt}° ${s.cardinal}",
                color = OneUiColors.TextPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
        }

        val dialSize = if (size.rowSpan >= 2) 112.dp else 66.dp
        Canvas(modifier = Modifier.size(dialSize)) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val r = this.size.minDimension * 0.45f
            drawCircle(
                color = Color(0xFF32343D),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 2.dp.toPx())
            )
            // Tick marks at N/E/S/W
            for (angle in 0 until 360 step 45) {
                rotate(degrees = angle.toFloat(), pivot = Offset(cx, cy)) {
                    val isCardinal = angle % 90 == 0
                    drawLine(
                        color = if (angle == 0) OneUiColors.CallMissedRed else Color(0xFF707582),
                        start = Offset(cx, cy - r + 2.dp.toPx()),
                        end = Offset(cx, cy - r + (if (isCardinal) 8.dp.toPx() else 4.dp.toPx())),
                        strokeWidth = if (isCardinal) 2.dp.toPx() else 1.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
            // Rotating compass needle (points North)
            rotate(degrees = -s.azimuthDeg, pivot = Offset(cx, cy)) {
                val northNeedle = Path().apply {
                    moveTo(cx, cy - r * 0.72f)
                    lineTo(cx - 4.5.dp.toPx(), cy)
                    lineTo(cx + 4.5.dp.toPx(), cy)
                    close()
                }
                val southNeedle = Path().apply {
                    moveTo(cx, cy + r * 0.72f)
                    lineTo(cx - 4.5.dp.toPx(), cy)
                    lineTo(cx + 4.5.dp.toPx(), cy)
                    close()
                }
                drawPath(northNeedle, color = OneUiColors.CallMissedRed)
                drawPath(southNeedle, color = Color(0xFF9EA4B3))
            }
            drawCircle(color = OneUiColors.TextPrimary, radius = 3.dp.toPx(), center = Offset(cx, cy))
        }

        Text(
            text = if (s.hasCompass) "${"%.0f".format(s.magneticFieldUt)} µT" else "No magnetometer",
            color = OneUiColors.TextSecondary,
            fontSize = 10.sp
        )
    }
}

@Composable
private fun GyroLevelGadgetCard(size: GadgetSize, s: DeviceSensorsSnapshot) {
    val isLevel = abs(s.pitchDeg) <= 2.5f && abs(s.rollDeg) <= 2.5f
    val bubbleColor = if (isLevel) OneUiColors.CallOutgoingGreen else OneUiColors.SimBlue

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Gyro & Level", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (isLevel) "LEVEL" else "${s.rollDeg.roundToInt()}°/${s.pitchDeg.roundToInt()}°",
                color = bubbleColor,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold
            )
        }

        val levelSize = if (size.rowSpan >= 2) 104.dp else 62.dp
        Canvas(modifier = Modifier.size(levelSize)) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val r = this.size.minDimension * 0.46f
            drawCircle(Color(0xFF2B2D36), radius = r, center = Offset(cx, cy), style = Stroke(1.8.dp.toPx()))
            drawCircle(Color(0xFF3E424F), radius = r * 0.34f, center = Offset(cx, cy), style = Stroke(1.2.dp.toPx()))
            drawLine(Color(0xFF3A3D49), Offset(cx - r, cy), Offset(cx + r, cy), 1.dp.toPx())
            drawLine(Color(0xFF3A3D49), Offset(cx, cy - r), Offset(cx, cy + r), 1.dp.toPx())

            val maxShift = r * 0.72f
            val bx = cx + (s.rollDeg / 45f).coerceIn(-1f, 1f) * maxShift
            val by = cy + (s.pitchDeg / 45f).coerceIn(-1f, 1f) * maxShift
            drawCircle(bubbleColor.copy(alpha = 0.28f), radius = 10.dp.toPx(), center = Offset(bx, by))
            drawCircle(bubbleColor, radius = 6.dp.toPx(), center = Offset(bx, by))
        }

        Text(
            text = if (s.hasGyro) {
                "G ${"%.1f".format(s.gyroX)} ${"%.1f".format(s.gyroY)} ${"%.1f".format(s.gyroZ)}"
            } else {
                "Tilt ${"%.2f".format(s.gForce)}G"
            },
            color = OneUiColors.TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SensorSuiteCard(size: GadgetSize, s: DeviceSensorsSnapshot, t: SystemTelemetrySnapshot) {
    val lightStr = s.lightLux?.let { "${it.roundToInt()} lx" } ?: "—"
    val baroStr = s.pressureHpa?.let { "${it.roundToInt()} hPa" } ?: "—"
    val proxStr = s.proximityCm?.let { if (it < 1f) "Near" else "${"%.0f".format(it)}cm" } ?: "—"
    val magStr = if (s.hasCompass) "${"%.0f".format(s.magneticFieldUt)} µT" else "—"
    val tempStr = "${"%.1f".format(t.batteryTempC)}°C"
    val gStr = "${"%.2f".format(s.gForce)}G"

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(OneUiColors.AccentPrimary)
                )
                Text("Micro Sensors", color = OneUiColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(
                text = s.altitudeMeters?.let { "~${it.roundToInt()}m • ${s.availableSensorCount} HW" } ?: "${s.availableSensorCount} HW",
                color = OneUiColors.AccentPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (size.colSpan >= 2) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SensorMiniTile("LIGHT", lightStr, Color(0xFFF59E0B), Modifier.weight(1f))
                    SensorMiniTile("BARO", baroStr, OneUiColors.AiAccent, Modifier.weight(1f))
                    SensorMiniTile("ACCEL", gStr, OneUiColors.CallOutgoingGreen, Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SensorMiniTile("PROX", proxStr, OneUiColors.SimBlue, Modifier.weight(1f))
                    SensorMiniTile("MAG", magStr, Color(0xFF06B6D4), Modifier.weight(1f))
                    SensorMiniTile("TEMP", tempStr, if (t.batteryTempC >= 40f) OneUiColors.CallMissedRed else Color(0xFFFB7185), Modifier.weight(1f))
                }
            }
        } else {
            // Ultra-compact 2×2 micro sensor matrix for 1×1 size
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    SensorMiniTile("LUX", lightStr, Color(0xFFF59E0B), Modifier.weight(1f))
                    SensorMiniTile("G", gStr, OneUiColors.CallOutgoingGreen, Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    SensorMiniTile("BARO", baroStr, OneUiColors.AiAccent, Modifier.weight(1f))
                    SensorMiniTile("°C", tempStr, Color(0xFFFB7185), Modifier.weight(1f))
                }
            }
        }

        if (size.rowSpan >= 2) {
            Text(
                text = "XYZ ${"%.1f".format(s.accelX)}, ${"%.1f".format(s.accelY)}, ${"%.1f".format(s.accelZ)} m/s² • ${s.cardinal} ${s.azimuthDeg.roundToInt()}°",
                color = OneUiColors.TextSecondary,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SensorMiniTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(color.copy(alpha = 0.11f))
            .border(0.8.dp, color.copy(alpha = 0.32f), RoundedCornerShape(11.dp))
            .padding(horizontal = 7.dp, vertical = 5.dp)
    ) {
        Text(label, color = OneUiColors.TextSecondary, fontSize = 8.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(value, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SparklineCanvas(
    values: List<Float>,
    strokeColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val pts = if (values.size >= 2) values else listOf(10f, 12f, 11f)
        val w = this.size.width
        val h = this.size.height
        val stepX = w / (pts.size - 1).coerceAtLeast(1)
        val path = Path()
        pts.forEachIndexed { idx, v ->
            val x = idx * stepX
            val y = h - (v.coerceIn(0f, 100f) / 100f) * (h * 0.88f) - h * 0.06f
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = strokeColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
private fun MetricMiniBar(
    label: String,
    progress: Float,
    color: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = OneUiColors.TextPrimary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(50))
                .background(OneUiColors.CardElevated)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0.04f, 1f))
                    .height(5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(color)
            )
        }
    }
}

@Composable
private fun FocusTimerGadgetCard(
    size: GadgetSize,
    timer: FocusTimerState,
    interactive: Boolean,
    onToggle: () -> Unit,
    onStop: () -> Unit,
    onStartPreset: (minutes: Int, label: String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(timer.modeLabel, color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (timer.completedSessions > 0) "${timer.completedSessions} done" else "Pomodoro",
                color = OneUiColors.AccentPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Text(
            text = timer.formattedRemaining,
            color = OneUiColors.TextPrimary,
            fontSize = if (size.colSpan >= 2) 30.sp else 24.sp,
            fontWeight = FontWeight.Bold
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(50))
                .background(OneUiColors.CardElevated)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(timer.progress.coerceIn(0.03f, 1f))
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(OneUiColors.AccentPrimary)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(OneUiColors.AccentPrimary.copy(alpha = 0.22f))
                    .clickable(enabled = interactive, onClick = onToggle)
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (timer.isRunning) "Pause" else if (timer.isActive) "Resume" else "Start",
                    color = OneUiColors.AccentPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (timer.isActive) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(OneUiColors.CallMissedRed.copy(alpha = 0.18f))
                        .clickable(enabled = interactive, onClick = onStop)
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Reset", color = OneUiColors.CallMissedRed, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                }
            } else if (size.colSpan >= 2) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(OneUiColors.CardElevated)
                        .clickable(enabled = interactive) { onStartPreset(5, "Break") }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("5m Break", color = OneUiColors.TextSecondary, fontSize = 10.5.sp)
                }
            }
        }
    }
}

@Composable
private fun MediaPlayerGadgetCard(
    size: GadgetSize,
    media: LiveMediaState,
    interactive: Boolean,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Media", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (media.isPlaying) "Playing" else if (media.hasActiveSession) "Paused" else "Ready",
                color = if (media.isPlaying) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Column {
            Text(
                text = media.title.ifBlank { "No active media session" },
                color = OneUiColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = media.artist.ifBlank { "Controls work with any music/podcast app" },
                color = OneUiColors.TextSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MediaMiniBtn("⏮", OneUiColors.CardElevated, OneUiColors.TextPrimary, interactive, onPrev)
            MediaMiniBtn(
                if (media.isPlaying) "❚❚" else "▶",
                OneUiColors.AccentPrimary,
                Color.White,
                interactive,
                onPlayPause
            )
            MediaMiniBtn("⏭", OneUiColors.CardElevated, OneUiColors.TextPrimary, interactive, onNext)
        }
    }
}

@Composable
private fun MediaMiniBtn(
    symbol: String,
    bg: Color,
    fg: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun QuickControlsGadgetCard(
    torchEnabled: Boolean,
    firewallRunning: Boolean,
    isVaultLocked: Boolean,
    interactive: Boolean,
    onToggleTorch: () -> Unit,
    onToggleFirewall: () -> Unit,
    onLockOrUnlock: () -> Unit
) {
    val context = LocalContext.current
    var ringerLabel by remember { mutableStateOf(DeviceQuickControls.getRingerModeLabel(context)) }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Quick Controls", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ControlToggleTile(
                title = "Torch",
                subtitle = if (torchEnabled) "ON" else "OFF",
                active = torchEnabled,
                accent = Color(0xFFF59E0B),
                enabled = interactive,
                onClick = onToggleTorch,
                modifier = Modifier.weight(1f)
            )
            ControlToggleTile(
                title = "Audio",
                subtitle = ringerLabel,
                active = ringerLabel == "Sound",
                accent = OneUiColors.SimBlue,
                enabled = interactive,
                onClick = { ringerLabel = DeviceQuickControls.cycleRingerMode(context) },
                modifier = Modifier.weight(1f)
            )
            ControlToggleTile(
                title = "VPN",
                subtitle = if (firewallRunning) "ON" else "OFF",
                active = firewallRunning,
                accent = OneUiColors.CallOutgoingGreen,
                enabled = interactive,
                onClick = onToggleFirewall,
                modifier = Modifier.weight(1f)
            )
            ControlToggleTile(
                title = "Vault",
                subtitle = if (isVaultLocked) "Locked" else "Open",
                active = !isVaultLocked,
                accent = OneUiColors.AccentPrimary,
                enabled = interactive,
                onClick = onLockOrUnlock,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ControlToggleTile(
    title: String,
    subtitle: String,
    active: Boolean,
    accent: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) accent.copy(alpha = 0.22f) else OneUiColors.CardElevated)
            .border(1.dp, if (active) accent.copy(alpha = 0.55f) else OneUiColors.Hairline, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(title, color = OneUiColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(subtitle, color = if (active) accent else OneUiColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
