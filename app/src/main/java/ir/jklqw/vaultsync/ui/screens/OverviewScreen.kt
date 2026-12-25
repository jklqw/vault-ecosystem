package ir.jklqw.vaultsync.ui.screens

import android.app.ActivityManager
import android.content.Context
import android.graphics.BitmapFactory
import android.os.StatFs
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.crypto.ZeroKnowledgeCrypto
import ir.jklqw.vaultsync.core.model.DashboardGadgetConfig
import ir.jklqw.vaultsync.core.model.GadgetSize
import ir.jklqw.vaultsync.core.model.GadgetType
import ir.jklqw.vaultsync.core.model.MessengerThreadItem
import ir.jklqw.vaultsync.core.model.OverviewDashboardConfig
import ir.jklqw.vaultsync.core.model.SyncModule
import ir.jklqw.vaultsync.core.network.TrafficAuditLog
import ir.jklqw.vaultsync.ui.VaultUiState
import ir.jklqw.vaultsync.ui.components.OverviewTopAccountBar
import ir.jklqw.vaultsync.ui.navigation.DriveSubTab
import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import ir.jklqw.vaultsync.ui.navigation.NotesSubTab
import ir.jklqw.vaultsync.ui.navigation.PhoneSubTab
import ir.jklqw.vaultsync.ui.navigation.PrimarySection
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private data class DeviceResourceSnapshot(
    val ramUsedMb: Long,
    val ramTotalMb: Long,
    val storageUsedGb: Float,
    val storageTotalGb: Float
) {
    val ramRatio: Float
        get() = if (ramTotalMb > 0L) (ramUsedMb.toFloat() / ramTotalMb.toFloat()).coerceIn(0f, 1f) else 0f
    val storageRatio: Float
        get() = if (storageTotalGb > 0f) (storageUsedGb / storageTotalGb).coerceIn(0f, 1f) else 0f
}

private fun readDeviceResources(context: Context): DeviceResourceSnapshot {
    return try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val totalRamMb = mi.totalMem / (1024L * 1024L)
        val usedRamMb = ((mi.totalMem - mi.availMem).coerceAtLeast(0L)) / (1024L * 1024L)

        val stat = StatFs(context.filesDir.absolutePath)
        val totalBytes = stat.totalBytes.toDouble()
        val availBytes = stat.availableBytes.toDouble()
        val gb = 1024.0 * 1024.0 * 1024.0
        DeviceResourceSnapshot(
            ramUsedMb = usedRamMb,
            ramTotalMb = totalRamMb,
            storageUsedGb = ((totalBytes - availBytes).coerceAtLeast(0.0) / gb).toFloat(),
            storageTotalGb = (totalBytes / gb).toFloat()
        )
    } catch (_: Exception) {
        DeviceResourceSnapshot(0L, 0L, 0f, 0f)
    }
}

/**
 * Editable Overview Dashboard (Phase 3):
 * - Top Google-style Account Bar + Privacy Blur toggle + Edit Mode toggle
 * - 2-column Bento Grid supporting 1×1, 2×1, and 2×2 real-data gadgets
 * - Persistent reordering, resizing, adding, removing, and reset via Gadget Catalog
 */
@Composable
fun OverviewScreen(
    state: VaultUiState,
    firewallRunning: Boolean,
    onOpenSection: (PrimarySection) -> Unit,
    onOpenPhoneTab: (PhoneSubTab) -> Unit,
    onOpenMessagesTab: (MessagesSubTab) -> Unit,
    onOpenNotesTab: (NotesSubTab) -> Unit,
    onOpenDriveTab: (DriveSubTab) -> Unit,
    onOpenAccountMenu: () -> Unit,
    onOpenSettings: () -> Unit,
    onSyncNow: () -> Unit,
    onLockVault: () -> Unit,
    onQuickSaveMemoir: (title: String, body: String) -> Unit,
    onQuickAiPrompt: (prompt: String) -> Unit,
    onAddGadget: (GadgetType) -> Unit,
    onRemoveGadget: (GadgetType) -> Unit,
    onCycleGadgetSize: (GadgetType) -> Unit,
    onMoveGadgetUp: (GadgetType) -> Unit,
    onMoveGadgetDown: (GadgetType) -> Unit,
    onTogglePrivacyBlur: () -> Unit,
    onResetDashboard: () -> Unit
) {
    val context = LocalContext.current
    var isEditing by remember { mutableStateOf(false) }
    var showCatalog by remember { mutableStateOf(false) }
    var nowTime by remember { mutableStateOf(LocalTime.now()) }
    var nowDate by remember { mutableStateOf(LocalDate.now()) }
    var resources by remember { mutableStateOf(readDeviceResources(context)) }

    val blocked by TrafficAuditLog.blockedCount.collectAsState()
    val allowed by TrafficAuditLog.allowedCount.collectAsState()

    // Live clock & resource monitor ticker
    LaunchedEffect(Unit) {
        while (true) {
            nowTime = LocalTime.now()
            nowDate = LocalDate.now()
            resources = readDeviceResources(context)
            delay(5_000L)
        }
    }

    val dashboard = state.dashboardConfig
    val activeProfile = state.accountProfiles.firstOrNull { it.isActive }
        ?: state.accountProfiles.firstOrNull()
    val rows = remember(dashboard.gadgets) {
        OverviewDashboardConfig.packIntoRows(dashboard.gadgets)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OneUiColors.OledBlack),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Top Account Bar with Privacy Blur & Edit buttons
        item {
            OverviewTopAccountBar(
                profile = activeProfile,
                firewallRunning = firewallRunning,
                busy = state.busy,
                onOpenAccountMenu = onOpenAccountMenu,
                extraActions = {
                    // Privacy Blur quick toggle
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (dashboard.privacyBlurEnabled) OneUiColors.AiAccent.copy(alpha = 0.24f)
                                else OneUiColors.CardSurface
                            )
                            .border(
                                1.dp,
                                if (dashboard.privacyBlurEnabled) OneUiColors.AiAccent.copy(alpha = 0.6f)
                                else OneUiColors.Hairline,
                                RoundedCornerShape(14.dp)
                            )
                            .clickable(onClick = onTogglePrivacyBlur)
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (dashboard.privacyBlurEnabled) "Masked" else "Mask",
                            color = if (dashboard.privacyBlurEnabled) OneUiColors.AiAccent else OneUiColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Edit Dashboard toggle
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isEditing) Color(0xFF6366F1) else OneUiColors.CardSurface)
                            .border(
                                1.dp,
                                if (isEditing) Color(0xFF6366F1) else OneUiColors.Hairline,
                                RoundedCornerShape(14.dp)
                            )
                            .clickable { isEditing = !isEditing }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (isEditing) "Done" else "Edit",
                            color = if (isEditing) Color.White else OneUiColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            )
        }

        // Edit mode banner with + Add Gadget & Reset
        item {
            AnimatedVisibility(visible = isEditing) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF171A2B),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFF3A4170), RoundedCornerShape(20.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Customize Overview",
                                color = OneUiColors.TextPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "Reorder, resize (1×1 / 2×1 / 2×2), or add gadgets",
                                color = OneUiColors.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = onResetDashboard) {
                                Text("Reset", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                            }
                            Button(
                                onClick = { showCatalog = true },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("+ Gadget", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        // Empty state if user removed all gadgets
        if (rows.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = OneUiColors.CardSurface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Your Overview is empty",
                            color = OneUiColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Add gadgets like Clock, Gallery Spotlight, Resource Monitor, or AI Quick Prompt.",
                            color = OneUiColors.TextSecondary,
                            fontSize = 12.5.sp
                        )
                        Button(
                            onClick = { showCatalog = true },
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text("+ Add Gadgets")
                        }
                    }
                }
            }
        }

        // Bento 2-Column Gadget Rows
        rows.forEach { rowItems ->
            item(key = rowItems.joinToString("_") { "${it.type.name}_${it.size.name}" }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { gadget ->
                        GadgetCardContainer(
                            gadget = gadget,
                            isEditing = isEditing,
                            canMoveUp = dashboard.gadgets.firstOrNull()?.type != gadget.type,
                            canMoveDown = dashboard.gadgets.lastOrNull()?.type != gadget.type,
                            onMoveUp = { onMoveGadgetUp(gadget.type) },
                            onMoveDown = { onMoveGadgetDown(gadget.type) },
                            onCycleSize = { onCycleGadgetSize(gadget.type) },
                            onRemove = { onRemoveGadget(gadget.type) },
                            modifier = Modifier.weight(1f)
                        ) {
                            RenderGadgetBody(
                                gadget = gadget,
                                state = state,
                                nowTime = nowTime,
                                nowDate = nowDate,
                                resources = resources,
                                firewallRunning = firewallRunning,
                                blockedCount = blocked,
                                allowedCount = allowed,
                                privacyBlur = dashboard.privacyBlurEnabled,
                                onOpenPhoneTab = onOpenPhoneTab,
                                onOpenMessagesTab = onOpenMessagesTab,
                                onOpenNotesTab = onOpenNotesTab,
                                onOpenDriveTab = onOpenDriveTab,
                                onOpenSettings = onOpenSettings,
                                onSyncNow = onSyncNow,
                                onLockVault = onLockVault,
                                onQuickSaveMemoir = onQuickSaveMemoir,
                                onQuickAiPrompt = onQuickAiPrompt
                            )
                        }
                    }
                    // Keep 1×1 single item half-width if it's alone on a row
                    if (rowItems.size == 1 && rowItems[0].size.span == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // Subtle bottom Add Gadget CTA when in normal mode if more gadgets are available
        if (!isEditing && dashboard.availableToAdd().isNotEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    TextButton(onClick = { showCatalog = true }) {
                        Text(
                            text = "+ Add more gadgets (${dashboard.availableToAdd().size} available)",
                            color = OneUiColors.TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }

    if (showCatalog) {
        GadgetCatalogDialog(
            available = dashboard.availableToAdd(),
            onDismiss = { showCatalog = false },
            onAdd = { type ->
                onAddGadget(type)
            },
            onResetDefault = {
                onResetDashboard()
                showCatalog = false
            }
        )
    }
}

@Composable
private fun GadgetCardContainer(
    gadget: DashboardGadgetConfig,
    isEditing: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onCycleSize: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = OneUiColors.CardSurface,
        modifier = modifier
            .border(
                width = if (isEditing) 1.5.dp else 1.dp,
                color = if (isEditing) Color(0xFF6366F1).copy(alpha = 0.75f) else OneUiColors.Hairline,
                shape = RoundedCornerShape(24.dp)
            )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            if (isEditing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        EditTinyChip("↑", enabled = canMoveUp, onClick = onMoveUp)
                        EditTinyChip("↓", enabled = canMoveDown, onClick = onMoveDown)
                        EditTinyChip(gadget.size.label, enabled = true, onClick = onCycleSize)
                    }
                    EditTinyChip(
                        text = "✕",
                        enabled = true,
                        tint = OneUiColors.CallMissedRed,
                        onClick = onRemove
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun EditTinyChip(
    text: String,
    enabled: Boolean,
    tint: Color = OneUiColors.TextPrimary,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) OneUiColors.CardElevated else Color(0xFF141418))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (enabled) tint else OneUiColors.TextSecondary.copy(alpha = 0.35f),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun RenderGadgetBody(
    gadget: DashboardGadgetConfig,
    state: VaultUiState,
    nowTime: LocalTime,
    nowDate: LocalDate,
    resources: DeviceResourceSnapshot,
    firewallRunning: Boolean,
    blockedCount: Int,
    allowedCount: Int,
    privacyBlur: Boolean,
    onOpenPhoneTab: (PhoneSubTab) -> Unit,
    onOpenMessagesTab: (MessagesSubTab) -> Unit,
    onOpenNotesTab: (NotesSubTab) -> Unit,
    onOpenDriveTab: (DriveSubTab) -> Unit,
    onOpenSettings: () -> Unit,
    onSyncNow: () -> Unit,
    onLockVault: () -> Unit,
    onQuickSaveMemoir: (title: String, body: String) -> Unit,
    onQuickAiPrompt: (prompt: String) -> Unit
) {
    when (gadget.type) {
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
                    .fillMaxWidth()
                    .clickable { onOpenNotesTab(NotesSubTab.CALENDAR) },
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = timeStr,
                        color = OneUiColors.TextPrimary,
                        fontSize = if (gadget.size == GadgetSize.COMPACT) 28.sp else 34.sp,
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
                        maxLines = if (gadget.size == GadgetSize.LARGE) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = "No upcoming calendar events",
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.5.sp
                    )
                }
            }
        }

        GadgetType.VAULT_STORAGE -> {
            val totalRecords = state.moduleCounts.values.sum()
            val mediaBytes = state.galleryAssets.sumOf { it.uploadedSizeBytes }
            val mediaMb = mediaBytes / (1024.0 * 1024.0)
            val galCount = state.moduleCounts[SyncModule.GALLERY] ?: 0
            val msgCount = (state.moduleCounts[SyncModule.SMS] ?: 0) + (state.moduleCounts[SyncModule.AI_CHAT] ?: 0)
            val noteCount = (state.moduleCounts[SyncModule.MEMOIR] ?: 0) + (state.moduleCounts[SyncModule.SYNCBOARD] ?: 0)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenDriveTab(DriveSubTab.STORAGE) },
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Vault Data", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = "$totalRecords",
                    color = OneUiColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Media ${"%.1f".format(mediaMb)} MB",
                    color = OneUiColors.SimBlue,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
                // Mini segmented vault usage bar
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
                if (gadget.size != GadgetSize.COMPACT) {
                    Text(
                        text = "Gallery $galCount • Messages $msgCount • Notes $noteCount",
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
                    .fillMaxWidth()
                    .clickable(onClick = onOpenSettings),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Monitor", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (firewallRunning) "VPN ON" else "VPN OFF",
                        color = if (firewallRunning) OneUiColors.CallOutgoingGreen else OneUiColors.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                MetricMiniBar(
                    label = "RAM ${resources.ramUsedMb}/${resources.ramTotalMb}MB",
                    progress = resources.ramRatio,
                    color = OneUiColors.SimBlue
                )
                MetricMiniBar(
                    label = "Disk ${"%.0f".format(resources.storageUsedGb)}/${"%.0f".format(resources.storageTotalGb)}GB",
                    progress = resources.storageRatio,
                    color = OneUiColors.AiAccent
                )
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
            val previewAssets = state.galleryAssets.take(if (gadget.size == GadgetSize.COMPACT) 2 else 4)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenDriveTab(DriveSubTab.GALLERY) },
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Gallery Spotlight", color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${state.galleryAssets.size} items",
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.sp
                    )
                }

                if (previewAssets.isEmpty()) {
                    Text(
                        text = "Encrypted photos & videos will appear here automatically.",
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.5.sp
                    )
                } else if (privacyBlur) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (gadget.size == GadgetSize.LARGE) 110.dp else 64.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF1F1C2C), Color(0xFF182030))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Hidden by Privacy Mask • Tap to open Gallery",
                            color = OneUiColors.TextSecondary,
                            fontSize = 11.5.sp
                        )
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
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = onSyncNow,
                        enabled = !state.busy,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(if (state.busy) "..." else "Sync", fontSize = 11.5.sp)
                    }
                }
            }
        }

        GadgetType.UNREAD_PULSE -> {
            val missed = state.callList.count { it.callType == "MISSED" }
            val smsCount = state.messengerThreads.count { it is MessengerThreadItem.SmsThread }
            val aiCount = state.messengerThreads.count { it is MessengerThreadItem.AiThread }
            val latest = state.messengerThreads.firstOrNull()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenMessagesTab(MessagesSubTab.ALL) },
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("Comms Pulse", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "$missed missed",
                        color = if (missed > 0) OneUiColors.CallMissedRed else OneUiColors.CallOutgoingGreen,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onOpenPhoneTab(PhoneSubTab.RECENTS) }
                    )
                    Text(
                        text = "• $smsCount SMS • $aiCount AI",
                        color = OneUiColors.TextPrimary,
                        fontSize = 12.sp
                    )
                }
                if (latest != null) {
                    Text(
                        text = if (privacyBlur) "Latest message masked" else "${latest.title}: ${latest.preview}",
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        GadgetType.QUICK_NOTE -> {
            var noteText by remember { mutableStateOf("") }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Quick Encrypted Note", color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "MEMOIR",
                        color = OneUiColors.AiAccent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onOpenNotesTab(NotesSubTab.MEMOIR) }
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(OneUiColors.CardElevated)
                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (noteText.isEmpty()) {
                            Text("Capture a quick thought...", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                        }
                        BasicTextField(
                            value = noteText,
                            onValueChange = { noteText = it },
                            singleLine = gadget.size != GadgetSize.LARGE,
                            maxLines = if (gadget.size == GadgetSize.LARGE) 4 else 1,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 13.sp),
                            cursorBrush = SolidColor(OneUiColors.AiAccent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (noteText.isNotBlank()) OneUiColors.AiAccent else OneUiColors.IslandSurface)
                            .clickable(enabled = noteText.isNotBlank()) {
                                val t = noteText.trim()
                                onQuickSaveMemoir(t.take(36), t)
                                noteText = ""
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Save", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        GadgetType.AI_QUICK_PROMPT -> {
            var prompt by remember { mutableStateOf("") }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("AI Quick Prompt", color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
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
                        .clip(RoundedCornerShape(16.dp))
                        .background(OneUiColors.CardElevated)
                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (prompt.isEmpty()) {
                            Text("Ask your private AI gateway...", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                        }
                        BasicTextField(
                            value = prompt,
                            onValueChange = { prompt = it },
                            singleLine = true,
                            textStyle = TextStyle(color = OneUiColors.TextPrimary, fontSize = 13.sp),
                            cursorBrush = SolidColor(OneUiColors.SimBlue),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (prompt.isNotBlank()) OneUiColors.SimBlue else OneUiColors.IslandSurface)
                            .clickable(enabled = prompt.isNotBlank()) {
                                val p = prompt.trim()
                                prompt = ""
                                onQuickAiPrompt(p)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Ask", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        GadgetType.SECURITY_SHIELD -> {
            val mins = state.serverConfig.autoLockMinutes
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Security", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = "AES-256-GCM",
                    color = OneUiColors.CallOutgoingGreen,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (mins > 0) "Auto-lock: ${mins}m" else "Auto-lock: Off",
                    color = OneUiColors.TextSecondary,
                    fontSize = 11.sp
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(OneUiColors.CallMissedRed.copy(alpha = 0.18f))
                        .clickable(onClick = onLockVault)
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Lock Now",
                        color = Color(0xFFFF8A82),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        GadgetType.PINNED_BOOKMARKS -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenNotesTab(NotesSubTab.LINKS) },
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Pinned Bookmarks", color = OneUiColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text("${state.bookmarks.size}", color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                }
                if (state.bookmarks.isEmpty()) {
                    Text(
                        "Share links from your browser or add them in Notes → Links.",
                        color = OneUiColors.TextSecondary,
                        fontSize = 11.5.sp
                    )
                } else {
                    state.bookmarks.take(if (gadget.size == GadgetSize.LARGE) 4 else 2).forEach { b ->
                        Column {
                            Text(
                                text = b.title,
                                color = OneUiColors.TextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (privacyBlur) "https://••••••" else b.url,
                                color = OneUiColors.SimBlue,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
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
private fun GadgetCatalogDialog(
    available: List<GadgetType>,
    onDismiss: () -> Unit,
    onAdd: (GadgetType) -> Unit,
    onResetDefault: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF15161A),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(28.dp))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Add Overview Gadgets",
                        color = OneUiColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(OneUiColors.CardElevated)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✕", color = OneUiColors.TextSecondary, fontSize = 13.sp)
                    }
                }

                if (available.isEmpty()) {
                    Text(
                        text = "All available gadgets are already on your Overview dashboard.",
                        color = OneUiColors.TextSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    available.forEachIndexed { idx, type ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(OneUiColors.CardSurface)
                                .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(18.dp))
                                .clickable { onAdd(type) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(
                                    text = type.title,
                                    color = OneUiColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = type.subtitle,
                                    color = OneUiColors.TextSecondary,
                                    fontSize = 11.5.sp
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF6366F1))
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("+ Add", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (idx < available.lastIndex) {
                            Spacer(Modifier.height(2.dp))
                        }
                    }
                }

                HorizontalDivider(color = OneUiColors.Hairline)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onResetDefault) {
                        Text("Reset Default Layout", color = OneUiColors.TextSecondary, fontSize = 12.5.sp)
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = OneUiColors.CardElevated)
                    ) {
                        Text("Done", color = OneUiColors.TextPrimary)
                    }
                }
            }
        }
    }
}
