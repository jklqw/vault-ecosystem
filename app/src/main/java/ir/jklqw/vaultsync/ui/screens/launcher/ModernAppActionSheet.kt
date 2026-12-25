package ir.jklqw.vaultsync.ui.screens.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.launcher.HomeItem
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.LauncherShortcutEntry
import ir.jklqw.vaultsync.core.launcher.PackageNotificationBadge
import ir.jklqw.vaultsync.core.launcher.SmartAppOrganizer
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Ultra-Modern Glassmorphic App Action Sheet (replaces old text dialog on both App Drawer & Home Pages):
 * - Ambient accent glow header with squircle icon, brand/category pill, & live notification preview
 * - Horizontal Android App Shortcuts pill strip
 * - 4-column glassmorphic icon action grid with crisp custom Canvas vector glyphs
 */
@Composable
fun ModernAppActionSheet(
    app: LauncherAppEntry,
    iconShape: LauncherIconShape,
    isPinnedToHome: Boolean,
    isInHybridDock: Boolean,
    isHidden: Boolean,
    isAppLocked: Boolean,
    isVaultLocked: Boolean,
    isBypassedFirewall: Boolean,
    notificationBadge: PackageNotificationBadge? = null,
    availableFolders: List<HomeItem.AppFolder> = emptyList(),
    showOrganizeAction: Boolean = false,
    showUnpinInsteadOfUninstall: Boolean = false,
    loadIcon: (LauncherAppEntry) -> ImageBitmap?,
    loadShortcuts: (LauncherAppEntry) -> List<LauncherShortcutEntry> = { emptyList() },
    onDismiss: () -> Unit,
    onLaunch: () -> Unit,
    onLaunchShortcut: (LauncherShortcutEntry) -> Unit = {},
    onPinToHome: (() -> Unit)? = null,
    onToggleDock: () -> Unit,
    onToggleHide: (() -> Unit)? = null,
    onToggleLock: (() -> Unit)? = null,
    onToggleFirewall: () -> Unit,
    onStartOrganize: (() -> Unit)? = null,
    onMoveToFolder: ((folderId: String) -> Unit)? = null,
    onAppInfo: () -> Unit,
    onPrimaryRemove: () -> Unit
) {
    val shape = remember(iconShape) { iconShape.toComposeShape() }
    val brand = remember(app.packageName) { SmartAppOrganizer.detectBrandLabel(app.packageName) }
    val accent = remember(app.label) { appFallbackColor(app.label) }
    val iconBitmap by produceState<ImageBitmap?>(null, app.componentKey) {
        value = withContext(Dispatchers.IO) { loadIcon(app) }
    }
    var shortcuts by remember(app.componentKey) { mutableStateOf<List<LauncherShortcutEntry>>(emptyList()) }
    LaunchedEffect(app.componentKey) {
        shortcuts = withContext(Dispatchers.IO) { loadShortcuts(app) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = Color(0xF513151C),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .border(1.dp, OneUiColors.glassBorderBrush(), RoundedCornerShape(32.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                accent.copy(alpha = 0.16f),
                                Color.Transparent,
                                Color.Transparent
                            )
                        )
                    )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Drag pill handle
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(width = 38.dp, height = 4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.22f))
                    )

                    // Hero App Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(onClick = onLaunch),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(shape)
                                .background(accent.copy(alpha = 0.24f))
                                .border(1.dp, accent.copy(alpha = 0.5f), shape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (iconBitmap != null) {
                                Image(
                                    bitmap = iconBitmap!!,
                                    contentDescription = app.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(54.dp).clip(shape)
                                )
                            } else {
                                Text(app.label.take(1).uppercase(), color = accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = app.label,
                                color = OneUiColors.TextPrimary,
                                fontSize = 17.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (brand.isNotBlank()) {
                                    SheetTagPill(brand, accent)
                                }
                                SheetTagPill(app.category.label, OneUiColors.TextSecondary)
                                if (app.launchCount > 0) {
                                    SheetTagPill("${app.launchCount}×", OneUiColors.CallOutgoingGreen)
                                }
                            }
                        }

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

                    // Live Notification Preview (when active)
                    if (notificationBadge != null && notificationBadge.count > 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(OneUiColors.SimBlue.copy(alpha = 0.14f))
                                .border(1.dp, OneUiColors.SimBlue.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                                .clickable(onClick = onLaunch)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(OneUiColors.SimBlue)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text("${notificationBadge.count}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                text = notificationBadge.latestTitle.ifBlank { "${notificationBadge.count} active notifications" },
                                color = OneUiColors.TextPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Horizontal App Shortcuts strip
                    if (shortcuts.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            shortcuts.forEach { sc ->
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(OneUiColors.CardElevated)
                                        .border(1.dp, OneUiColors.Hairline, RoundedCornerShape(14.dp))
                                        .clickable { onLaunchShortcut(sc) }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(OneUiColors.AccentPrimary))
                                    Text(sc.shortLabel, color = OneUiColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }

                    // Move into existing Home Folder quick strip (on Home Pages)
                    if (availableFolders.isNotEmpty() && onMoveToFolder != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Move to Folder", color = OneUiColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                availableFolders.forEach { fld ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(OneUiColors.AiAccent.copy(alpha = 0.16f))
                                            .border(1.dp, OneUiColors.AiAccent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                            .clickable { onMoveToFolder(fld.id) }
                                            .padding(horizontal = 12.dp, vertical = 7.dp)
                                    ) {
                                        Text("→ ${fld.title}", color = OneUiColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = OneUiColors.Hairline)

                    // Row 1 of Modern 4-Column Glass Action Tiles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onPinToHome != null) {
                            GlassActionTile(
                                label = if (isPinnedToHome) "Pin +" else "Home",
                                accent = OneUiColors.CallOutgoingGreen,
                                active = isPinnedToHome,
                                onClick = onPinToHome,
                                modifier = Modifier.weight(1f)
                            ) { SheetGlyph(ActionGlyph.PIN_HOME, it) }
                        } else if (showOrganizeAction && onStartOrganize != null) {
                            GlassActionTile(
                                label = "Drag",
                                accent = OneUiColors.AiAccent,
                                active = false,
                                onClick = onStartOrganize,
                                modifier = Modifier.weight(1f)
                            ) { SheetGlyph(ActionGlyph.ORGANIZE, it) }
                        }

                        GlassActionTile(
                            label = if (isInHybridDock) "In Dock" else "Dock",
                            accent = OneUiColors.SimBlue,
                            active = isInHybridDock,
                            onClick = onToggleDock,
                            modifier = Modifier.weight(1f)
                        ) { SheetGlyph(ActionGlyph.DOCK, it) }

                        GlassActionTile(
                            label = if (isBypassedFirewall) "Net ON" else "Net Blk",
                            accent = if (isBypassedFirewall) OneUiColors.CallOutgoingGreen else Color(0xFFF59E0B),
                            active = isBypassedFirewall,
                            onClick = onToggleFirewall,
                            modifier = Modifier.weight(1f)
                        ) { SheetGlyph(ActionGlyph.FIREWALL, it) }

                        GlassActionTile(
                            label = "Info",
                            accent = OneUiColors.TextPrimary,
                            active = false,
                            onClick = onAppInfo,
                            modifier = Modifier.weight(1f)
                        ) { SheetGlyph(ActionGlyph.INFO, it) }
                    }

                    // Row 2: Privacy & Remove controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!isVaultLocked && onToggleHide != null) {
                            GlassActionTile(
                                label = if (isHidden) "Unhide" else "Hide",
                                accent = OneUiColors.AiAccent,
                                active = isHidden,
                                onClick = onToggleHide,
                                modifier = Modifier.weight(1f)
                            ) { SheetGlyph(ActionGlyph.HIDE, it) }
                        }
                        if (!isVaultLocked && onToggleLock != null) {
                            GlassActionTile(
                                label = if (isAppLocked) "Locked" else "Lock",
                                accent = Color(0xFF818CF8),
                                active = isAppLocked,
                                onClick = onToggleLock,
                                modifier = Modifier.weight(1f)
                            ) { SheetGlyph(ActionGlyph.LOCK, it) }
                        }
                        GlassActionTile(
                            label = "Open",
                            accent = OneUiColors.AccentPrimary,
                            active = false,
                            onClick = onLaunch,
                            modifier = Modifier.weight(1f)
                        ) { SheetGlyph(ActionGlyph.OPEN, it) }

                        GlassActionTile(
                            label = if (showUnpinInsteadOfUninstall) "Unpin" else "Remove",
                            accent = OneUiColors.CallMissedRed,
                            active = false,
                            onClick = onPrimaryRemove,
                            modifier = Modifier.weight(1f)
                        ) { SheetGlyph(ActionGlyph.TRASH, it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetTagPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun GlassActionTile(
    label: String,
    accent: Color,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f))
            .border(
                width = 1.dp,
                color = if (active) accent.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        icon(if (active) accent else accent.copy(alpha = 0.9f))
        Text(
            text = label,
            color = if (active) accent else OneUiColors.TextPrimary,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private enum class ActionGlyph { PIN_HOME, DOCK, FIREWALL, INFO, HIDE, LOCK, OPEN, TRASH, ORGANIZE }

@Composable
private fun SheetGlyph(glyph: ActionGlyph, tint: Color) {
    Canvas(modifier = Modifier.size(19.dp)) {
        val w = size.width; val h = size.height
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (glyph) {
            ActionGlyph.PIN_HOME -> {
                val p = Path().apply {
                    moveTo(w * 0.14f, h * 0.48f)
                    lineTo(w * 0.50f, h * 0.16f)
                    lineTo(w * 0.86f, h * 0.48f)
                    moveTo(w * 0.24f, h * 0.44f)
                    lineTo(w * 0.24f, h * 0.84f)
                    lineTo(w * 0.76f, h * 0.84f)
                    lineTo(w * 0.76f, h * 0.44f)
                }
                drawPath(p, tint, style = stroke)
            }
            ActionGlyph.DOCK -> {
                drawRoundRect(tint, Offset(w * 0.12f, h * 0.56f), Size(w * 0.76f, h * 0.30f), CornerRadius(6.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.16f), Offset(w * 0.50f, h * 0.44f), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.34f), Offset(w * 0.50f, h * 0.46f), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.62f, h * 0.34f), Offset(w * 0.50f, h * 0.46f), 1.8.dp.toPx(), StrokeCap.Round)
            }
            ActionGlyph.FIREWALL -> {
                val shield = Path().apply {
                    moveTo(w * 0.50f, h * 0.12f)
                    lineTo(w * 0.84f, h * 0.26f)
                    lineTo(w * 0.84f, h * 0.52f)
                    cubicTo(w * 0.84f, h * 0.74f, w * 0.66f, h * 0.86f, w * 0.50f, h * 0.90f)
                    cubicTo(w * 0.34f, h * 0.86f, w * 0.16f, h * 0.74f, w * 0.16f, h * 0.52f)
                    lineTo(w * 0.16f, h * 0.26f)
                    close()
                }
                drawPath(shield, tint, style = stroke)
            }
            ActionGlyph.INFO -> {
                drawCircle(tint, radius = w * 0.38f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawCircle(tint, radius = 1.2.dp.toPx(), center = Offset(w * 0.50f, h * 0.34f))
                drawLine(tint, Offset(w * 0.50f, h * 0.46f), Offset(w * 0.50f, h * 0.68f), 1.8.dp.toPx(), StrokeCap.Round)
            }
            ActionGlyph.HIDE -> {
                val eye = Path().apply {
                    moveTo(w * 0.12f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.18f, w * 0.88f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.82f, w * 0.12f, h * 0.50f)
                }
                drawPath(eye, tint, style = stroke)
                drawLine(tint, Offset(w * 0.20f, h * 0.80f), Offset(w * 0.80f, h * 0.20f), 1.8.dp.toPx(), StrokeCap.Round)
            }
            ActionGlyph.LOCK -> {
                drawRoundRect(tint, Offset(w * 0.22f, h * 0.46f), Size(w * 0.56f, h * 0.40f), CornerRadius(3.dp.toPx()), style = stroke)
                val shackle = Path().apply {
                    moveTo(w * 0.34f, h * 0.46f)
                    lineTo(w * 0.34f, h * 0.30f)
                    cubicTo(w * 0.34f, h * 0.14f, w * 0.66f, h * 0.14f, w * 0.66f, h * 0.30f)
                    lineTo(w * 0.66f, h * 0.46f)
                }
                drawPath(shackle, tint, style = stroke)
            }
            ActionGlyph.OPEN -> {
                drawRoundRect(tint, Offset(w * 0.18f, h * 0.24f), Size(w * 0.58f, h * 0.58f), CornerRadius(3.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.48f, h * 0.52f), Offset(w * 0.84f, h * 0.16f), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.60f, h * 0.16f), Offset(w * 0.84f, h * 0.16f), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.84f, h * 0.16f), Offset(w * 0.84f, h * 0.40f), 1.8.dp.toPx(), StrokeCap.Round)
            }
            ActionGlyph.TRASH -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.26f), Offset(w * 0.82f, h * 0.26f), 1.8.dp.toPx(), StrokeCap.Round)
                drawRoundRect(tint, Offset(w * 0.26f, h * 0.26f), Size(w * 0.48f, h * 0.58f), CornerRadius(2.5.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.38f, h * 0.14f), Offset(w * 0.62f, h * 0.14f), 1.8.dp.toPx(), StrokeCap.Round)
            }
            ActionGlyph.ORGANIZE -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.14f), Size(w * 0.30f, h * 0.30f), CornerRadius(2.dp.toPx()), style = stroke)
                drawRoundRect(tint, Offset(w * 0.56f, h * 0.14f), Size(w * 0.30f, h * 0.30f), CornerRadius(2.dp.toPx()), style = stroke)
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.56f), Size(w * 0.30f, h * 0.30f), CornerRadius(2.dp.toPx()), style = stroke)
                drawRoundRect(tint, Offset(w * 0.56f, h * 0.56f), Size(w * 0.30f, h * 0.30f), CornerRadius(2.dp.toPx()), style = stroke)
            }
        }
    }
}
