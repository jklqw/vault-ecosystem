package ir.jklqw.vaultsync.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.core.launcher.DeviceQuickControls
import ir.jklqw.vaultsync.core.launcher.FocusTimerState
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.ui.screens.launcher.appFallbackColor
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Samsung One UI-inspired Edge Quick Panel:
 * - Subtle right-edge translucent handle (pull inward or tap to open)
 * - Glassmorphic slide-in panel with Quick Apps, Hardware Controls (Torch, Volume, Audio Mode, VPN, Focus),
 *   and Volatile RAM-only Clipboard History (0 disk persistence)
 */
@Composable
fun EdgeQuickPanelOverlay(
    enabled: Boolean,
    quickApps: List<LauncherAppEntry>,
    iconShape: LauncherIconShape,
    isVaultLocked: Boolean,
    firewallRunning: Boolean,
    torchEnabled: Boolean,
    focusTimer: FocusTimerState,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    onLaunchApp: (LauncherAppEntry) -> Unit,
    onToggleTorch: () -> Unit,
    onToggleFirewall: () -> Unit,
    onToggleFocus: () -> Unit,
    onOpenSpotlight: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onActivateStealthFocus: () -> Unit = {},
    onLockOrUnlock: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!enabled) return

    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var panelOpen by remember { mutableStateOf(false) }
    var handleDragX by remember { mutableFloatStateOf(0f) }

    val clips by DeviceQuickControls.ramClipboard.collectAsState()
    var mediaVol by remember(panelOpen) { mutableFloatStateOf(DeviceQuickControls.getMediaVolumeRatio(context)) }
    var ringerLabel by remember(panelOpen) { mutableStateOf(DeviceQuickControls.getRingerModeLabel(context)) }

    Box(modifier = modifier.fillMaxSize()) {
        // Subtle One UI right-edge pull handle
        if (!panelOpen) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp)
                    .width(20.dp)
                    .height(104.dp)
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (handleDragX < -24f) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    panelOpen = true
                                }
                                handleDragX = 0f
                            },
                            onDragCancel = { handleDragX = 0f },
                            onHorizontalDrag = { _, dx -> handleDragX += dx }
                        )
                    }
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        panelOpen = true
                    },
                contentAlignment = Alignment.CenterEnd
            ) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(64.dp)
                        .clip(RoundedCornerShape(50))
                        .background(OneUiColors.AccentPrimary.copy(alpha = 0.65f))
                )
            }
        }

        // Scrim backdrop when panel is open
        AnimatedVisibility(
            visible = panelOpen,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.48f))
                    .clickable { panelOpen = false }
            )
        }

        // Glassmorphic Slide-in Edge Panel
        AnimatedVisibility(
            visible = panelOpen,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            val shape = remember(iconShape) { iconShape.toComposeShape() }
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp),
                color = OneUiColors.IslandSurface.copy(alpha = 0.96f),
                modifier = Modifier
                    .width(268.dp)
                    .fillMaxHeight()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(vertical = 24.dp)
                    .border(
                        width = 1.dp,
                        brush = OneUiColors.glassBorderBrush(),
                        shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Edge Panel", color = OneUiColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("Tools • Apps • RAM Clips", color = OneUiColors.TextSecondary, fontSize = 10.5.sp)
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(OneUiColors.CardElevated)
                                .clickable { panelOpen = false },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("✕", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                        }
                    }

                    // Quick Apps Strip
                    if (quickApps.isNotEmpty()) {
                        Text("Quick Apps", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            quickApps.take(8).chunked(4).forEach { rowApps ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    rowApps.forEach { app ->
                                        val bmp by produceState<ImageBitmap?>(null, app.componentKey) {
                                            value = withContext(Dispatchers.IO) { loadIcon(app) }
                                        }
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable {
                                                    panelOpen = false
                                                    onLaunchApp(app)
                                                }
                                                .padding(vertical = 3.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(42.dp)
                                                    .clip(shape)
                                                    .background(appFallbackColor(app.label).copy(alpha = 0.25f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (bmp != null) {
                                                    Image(
                                                        bitmap = bmp!!,
                                                        contentDescription = app.label,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    Text(app.label.take(1).uppercase(), color = OneUiColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                            Spacer(Modifier.height(3.dp))
                                            Text(app.label, color = OneUiColors.TextSecondary, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    repeat(4 - rowApps.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = OneUiColors.Hairline)

                    // Hardware & Vault Quick Controls
                    Text("Quick Tools", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EdgeToolPill("Torch", if (torchEnabled) "ON" else "OFF", torchEnabled, Color(0xFFF59E0B), Modifier.weight(1f), onToggleTorch)
                        EdgeToolPill("VPN", if (firewallRunning) "ON" else "OFF", firewallRunning, OneUiColors.CallOutgoingGreen, Modifier.weight(1f), onToggleFirewall)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EdgeToolPill("Focus", if (focusTimer.isActive) focusTimer.formattedRemaining else "25m", focusTimer.isRunning, OneUiColors.AccentPrimary, Modifier.weight(1f), onToggleFocus)
                        EdgeToolPill("Audio", ringerLabel, ringerLabel == "Sound", OneUiColors.SimBlue, Modifier.weight(1f)) {
                            ringerLabel = DeviceQuickControls.cycleRingerMode(context)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EdgeToolPill("Search", "Spotlight", false, OneUiColors.SimBlue, Modifier.weight(1f)) {
                            panelOpen = false
                            onOpenSpotlight()
                        }
                        EdgeToolPill("Settings", "Vault", false, OneUiColors.AccentPrimary, Modifier.weight(1f)) {
                            panelOpen = false
                            onOpenSettings()
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EdgeToolPill("Stealth", "Mask+25m", false, OneUiColors.AiAccent, Modifier.weight(1f)) {
                            panelOpen = false
                            onActivateStealthFocus()
                        }
                        EdgeToolPill(
                            title = if (isVaultLocked) "Unlock" else "Lock",
                            subtitle = "Vault",
                            active = !isVaultLocked,
                            accent = OneUiColors.CallMissedRed,
                            modifier = Modifier.weight(1f)
                        ) {
                            panelOpen = false
                            onLockOrUnlock()
                        }
                    }

                    // Media Volume Slider
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Media Volume: ${(mediaVol * 100).toInt()}%",
                            color = OneUiColors.TextSecondary,
                            fontSize = 11.sp
                        )
                        Slider(
                            value = mediaVol,
                            onValueChange = {
                                mediaVol = it
                                DeviceQuickControls.setMediaVolumeRatio(context, it)
                            },
                            valueRange = 0f..1f
                        )
                    }

                    HorizontalDivider(color = OneUiColors.Hairline)

                    // Volatile RAM-Only Clipboard History
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("RAM Clipboard (${clips.size})", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Row {
                            TextButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val currentClip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                if (currentClip.isNotBlank()) {
                                    DeviceQuickControls.recordVolatileClip(currentClip)
                                    onNotify("Saved clip to volatile RAM")
                                }
                            }) { Text("+ Grab", fontSize = 11.sp) }
                            if (clips.isNotEmpty()) {
                                TextButton(onClick = { DeviceQuickControls.clearVolatileClipboard() }) {
                                    Text("Wipe", color = OneUiColors.CallMissedRed, fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    if (clips.isEmpty()) {
                        Text(
                            text = "Zero disk writes. Tap + Grab to hold snippets in RAM until locked.",
                            color = OneUiColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            clips.forEach { snippet ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(OneUiColors.CardElevated)
                                        .clickable {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            cm?.setPrimaryClip(ClipData.newPlainText("Clip", snippet))
                                            onNotify("Copied from RAM clipboard")
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = snippet,
                                        color = OneUiColors.TextPrimary,
                                        fontSize = 11.5.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EdgeToolPill(
    title: String,
    subtitle: String,
    active: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) accent.copy(alpha = 0.22f) else OneUiColors.CardElevated)
            .border(1.dp, if (active) accent.copy(alpha = 0.55f) else OneUiColors.Hairline, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, color = OneUiColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(subtitle, color = if (active) accent else OneUiColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
