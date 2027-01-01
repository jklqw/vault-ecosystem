package ir.jklqw.vaultsync.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import ir.jklqw.vaultsync.core.launcher.LauncherAppEntry
import ir.jklqw.vaultsync.core.launcher.LauncherIconShape
import ir.jklqw.vaultsync.core.launcher.VaultDockMode
import ir.jklqw.vaultsync.ui.screens.launcher.appFallbackColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.ui.navigation.DriveSubTab
import ir.jklqw.vaultsync.ui.navigation.MessagesSubTab
import ir.jklqw.vaultsync.ui.navigation.NotesSubTab
import ir.jklqw.vaultsync.ui.navigation.PhoneSubTab
import ir.jklqw.vaultsync.ui.navigation.PrimarySection
import ir.jklqw.vaultsync.ui.navigation.VaultNavState
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Bottom Morphing Floating Island Bar:
 * - On Overview (`activeSection == null`): shows Phone | Messages | Notes | Drive
 * - When a primary button is tapped: primary buttons animate downward and the section's
 *   sub-tab buttons spring up in their place, accompanied by a compact Overview Home button.
 * - Swiping down on the capsule returns to Overview.
 * - Automatically collapses when the soft keyboard (IME) is open.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FloatingIslandBar(
    navState: VaultNavState,
    hidden: Boolean = false,
    onSelectPrimary: (PrimarySection) -> Unit,
    onReturnToOverview: () -> Unit,
    onSelectPhoneTab: (PhoneSubTab) -> Unit,
    onSelectMessagesTab: (MessagesSubTab) -> Unit,
    onSelectNotesTab: (NotesSubTab) -> Unit,
    onSelectDriveTab: (DriveSubTab) -> Unit,
    onOpenAppDrawer: () -> Unit = {},
    isVaultLocked: Boolean = false,
    dockMode: VaultDockMode = VaultDockMode.VAULT_ISLAND,
    dockApps: List<LauncherAppEntry> = emptyList(),
    iconShape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
    loadAppIcon: (LauncherAppEntry) -> ImageBitmap? = { null },
    onLaunchDockApp: (LauncherAppEntry) -> Unit = {},
    onUnpinDockApp: (packageName: String) -> Unit = {},
    dockVersionNonce: Int = 0,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val imeOpen = WindowInsets.ime.getBottom(density) > 0
    val visible = !hidden && !imeOpen

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium)
        ) { it } + fadeIn(tween(180)),
        exit = slideOutVertically(animationSpec = tween(180)) { it } + fadeOut(tween(140)),
        modifier = modifier
    ) {
        var dragAccum by remember { mutableFloatStateOf(0f) }
        var horizDragAccum by remember { mutableFloatStateOf(0f) }
        var showVaultTabsOverride by remember(dockMode, dockVersionNonce) { mutableStateOf(false) }
        val showingHybridApps = navState.activeSection == null && dockMode == VaultDockMode.HYBRID_DOCK && dockApps.isNotEmpty() && !showVaultTabsOverride

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .shadow(elevation = 16.dp, shape = RoundedCornerShape(28.dp))
                    .clip(RoundedCornerShape(28.dp))
                    .background(OneUiColors.IslandSurface.copy(alpha = 0.96f))
                    .border(1.dp, OneUiColors.glassBorderBrush(), RoundedCornerShape(28.dp))
                    .pointerInput(navState.activeSection) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                if (dragAccum > 36f && navState.activeSection != null) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onReturnToOverview()
                                } else if (dragAccum < -36f && navState.activeSection == null) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onOpenAppDrawer()
                                }
                                dragAccum = 0f
                            },
                            onDragCancel = { dragAccum = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                dragAccum += dragAmount
                            }
                        )
                    }
                    .pointerInput(navState.activeSection, dockMode) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (kotlin.math.abs(horizDragAccum) > 48f && navState.activeSection == null && dockMode == VaultDockMode.HYBRID_DOCK) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showVaultTabsOverride = !showVaultTabsOverride
                                }
                                horizDragAccum = 0f
                            },
                            onDragCancel = { horizDragAccum = 0f },
                            onHorizontalDrag = { _, dx -> horizDragAccum += dx }
                        )
                    }
                    .padding(horizontal = 6.dp, vertical = 5.dp)
            ) {
                AnimatedContent(
                    targetState = navState.activeSection to showingHybridApps,
                    transitionSpec = {
                        val enter = slideInVertically(
                            animationSpec = spring(
                                dampingRatio = 0.78f,
                                stiffness = 420f
                            )
                        ) { fullHeight -> fullHeight } + fadeIn(tween(180, delayMillis = 50))
                        val exit = slideOutVertically(
                            animationSpec = tween(170)
                        ) { fullHeight -> fullHeight } + fadeOut(tween(120))
                        (enter togetherWith exit).using(SizeTransform(clip = true))
                    },
                    label = "morphingIslandContent"
                ) { (section, hybridActive) ->
                    if (section == null && hybridActive) {
                        val shape = remember(iconShape) { iconShape.toComposeShape() }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Vault Switch Pill (switches dock to Phone|Messages|Notes|Drive)
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF4F46E5).copy(alpha = 0.28f))
                                    .border(1.dp, Color(0xFF818CF8).copy(alpha = 0.6f), CircleShape)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showVaultTabsOverride = true
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("VS", color = Color(0xFFC7D2FE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }

                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(22.dp)
                                    .background(OneUiColors.Hairline)
                            )

                            dockApps.take(4).forEach { app ->
                                val bmp by produceState<ImageBitmap?>(null, app.componentKey) {
                                    value = withContext(Dispatchers.IO) { loadAppIcon(app) }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(shape)
                                        .background(appFallbackColor(app.label).copy(alpha = 0.24f))
                                        .combinedClickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onLaunchDockApp(app)
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onUnpinDockApp(app.packageName)
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp!!,
                                            contentDescription = app.label,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(36.dp).clip(shape)
                                        )
                                    } else {
                                        Text(
                                            text = app.label.take(1).uppercase(),
                                            color = OneUiColors.TextPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(22.dp)
                                    .background(OneUiColors.Hairline)
                            )

                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(OneUiColors.CardElevated)
                                    .border(1.dp, OneUiColors.Hairline, CircleShape)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenAppDrawer()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                AppDrawerDotsIcon(tint = OneUiColors.TextPrimary)
                            }
                        }
                    } else if (section == null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (dockMode == VaultDockMode.HYBRID_DOCK && dockApps.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(OneUiColors.CardElevated)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            showVaultTabsOverride = false
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("⇄", color = OneUiColors.SimBlue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            PrimarySection.entries.forEach { primary ->
                                IslandPillButton(
                                    label = primary.label,
                                    active = false,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectPrimary(primary)
                                    }
                                ) { tint ->
                                    PrimarySectionIcon(section = primary, tint = if (isVaultLocked) tint.copy(alpha = 0.65f) else tint)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 2.dp)
                                    .width(1.dp)
                                    .height(22.dp)
                                    .background(OneUiColors.Hairline)
                            )
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(OneUiColors.CardElevated)
                                    .border(1.dp, OneUiColors.Hairline, CircleShape)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenAppDrawer()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                AppDrawerDotsIcon(tint = OneUiColors.TextPrimary)
                            }
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Compact Overview Home button on the left
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(OneUiColors.CardElevated)
                                    .border(1.dp, OneUiColors.Hairline, CircleShape)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onReturnToOverview()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                OverviewGridIcon(tint = OneUiColors.TextPrimary)
                            }

                            // Subtle hairline divider between Home button and Sub-Tabs
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 2.dp)
                                    .width(1.dp)
                                    .height(22.dp)
                                    .background(OneUiColors.Hairline)
                            )

                            when (section) {
                                PrimarySection.PHONE -> {
                                    PhoneSubTab.entries.forEach { tab ->
                                        IslandPillButton(
                                            label = tab.label,
                                            active = navState.phoneTab == tab,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectPhoneTab(tab)
                                            }
                                        ) { tint ->
                                            PhoneSubTabIcon(tab = tab, tint = tint)
                                        }
                                    }
                                }
                                PrimarySection.MESSAGES -> {
                                    MessagesSubTab.entries.forEach { tab ->
                                        IslandPillButton(
                                            label = tab.label,
                                            active = navState.messagesTab == tab,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectMessagesTab(tab)
                                            }
                                        ) { tint ->
                                            MessagesSubTabIcon(tab = tab, tint = tint)
                                        }
                                    }
                                }
                                PrimarySection.NOTES -> {
                                    NotesSubTab.entries.forEach { tab ->
                                        IslandPillButton(
                                            label = tab.label,
                                            active = navState.notesTab == tab,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectNotesTab(tab)
                                            }
                                        ) { tint ->
                                            NotesSubTabIcon(tab = tab, tint = tint)
                                        }
                                    }
                                }
                                PrimarySection.DRIVE -> {
                                    DriveSubTab.entries.forEach { tab ->
                                        IslandPillButton(
                                            label = tab.label,
                                            active = navState.driveTab == tab,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectDriveTab(tab)
                                            }
                                        ) { tint ->
                                            DriveSubTabIcon(tab = tab, tint = tint)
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
}

@Composable
private fun IslandPillButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    val contentColor = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(if (active) OneUiColors.IslandActivePill else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 13.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            icon(contentColor)
            Text(
                text = label,
                color = contentColor,
                fontSize = 10.sp,
                lineHeight = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
        }
    }
}

// ============================================================================
// Pure Compose Canvas Icons (0 external icon dependencies, 0 trackers)
// ============================================================================

@Composable
private fun OverviewGridIcon(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width; val h = size.height
        val r = CornerRadius(2.2.dp.toPx())
        val stroke = Stroke(width = 1.6.dp.toPx())
        drawRoundRect(tint, Offset(w * 0.10f, h * 0.10f), Size(w * 0.34f, h * 0.34f), r, style = stroke)
        drawRoundRect(tint, Offset(w * 0.56f, h * 0.10f), Size(w * 0.34f, h * 0.34f), r, style = stroke)
        drawRoundRect(tint, Offset(w * 0.10f, h * 0.56f), Size(w * 0.34f, h * 0.34f), r, style = stroke)
        drawRoundRect(tint, Offset(w * 0.56f, h * 0.56f), Size(w * 0.34f, h * 0.34f), r, style = stroke)
    }
}

@Composable
private fun PrimarySectionIcon(section: PrimarySection, tint: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = Stroke(width = 1.85.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width; val h = size.height
        when (section) {
            PrimarySection.PHONE -> {
                val p = Path().apply {
                    moveTo(w * 0.25f, h * 0.18f)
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
                drawPath(p, color = tint, style = stroke)
            }
            PrimarySection.MESSAGES -> {
                val p = Path().apply {
                    moveTo(w * 0.15f, h * 0.22f)
                    lineTo(w * 0.85f, h * 0.22f)
                    lineTo(w * 0.85f, h * 0.70f)
                    lineTo(w * 0.44f, h * 0.70f)
                    lineTo(w * 0.22f, h * 0.86f)
                    lineTo(w * 0.25f, h * 0.70f)
                    lineTo(w * 0.15f, h * 0.70f)
                    close()
                }
                drawPath(p, color = tint, style = stroke)
                drawLine(tint, Offset(w * 0.32f, h * 0.42f), Offset(w * 0.68f, h * 0.42f), 1.5.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.32f, h * 0.54f), Offset(w * 0.56f, h * 0.54f), 1.5.dp.toPx(), StrokeCap.Round)
            }
            PrimarySection.NOTES -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.20f),
                    size = Size(w * 0.72f, h * 0.66f),
                    cornerRadius = CornerRadius(3.5.dp.toPx()),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.16f, h * 0.40f), Offset(w * 0.84f, h * 0.40f), 1.5.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.34f, h * 0.11f), Offset(w * 0.34f, h * 0.26f), 1.7.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.66f, h * 0.11f), Offset(w * 0.66f, h * 0.26f), 1.7.dp.toPx(), StrokeCap.Round)
                drawCircle(tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.36f, h * 0.58f))
                drawCircle(tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.52f, h * 0.58f))
                drawCircle(tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.68f, h * 0.58f))
                drawCircle(tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.36f, h * 0.72f))
                drawCircle(tint, radius = 1.6.dp.toPx(), center = Offset(w * 0.52f, h * 0.72f))
            }
            PrimarySection.DRIVE -> {
                val p = Path().apply {
                    moveTo(w * 0.28f, h * 0.74f)
                    lineTo(w * 0.76f, h * 0.74f)
                    cubicTo(w * 0.90f, h * 0.74f, w * 0.90f, h * 0.50f, w * 0.74f, h * 0.48f)
                    cubicTo(w * 0.71f, h * 0.25f, w * 0.40f, h * 0.22f, w * 0.34f, h * 0.44f)
                    cubicTo(w * 0.14f, h * 0.46f, w * 0.12f, h * 0.74f, w * 0.28f, h * 0.74f)
                    close()
                }
                drawPath(p, color = tint, style = stroke)
            }
        }
    }
}

@Composable
private fun PhoneSubTabIcon(tab: PhoneSubTab, tint: Color) {
    Canvas(modifier = Modifier.size(17.dp)) {
        val stroke = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width; val h = size.height
        when (tab) {
            PhoneSubTab.RECENTS -> {
                drawCircle(tint, radius = w * 0.38f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.28f), Offset(w * 0.50f, h * 0.50f), 1.7.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.50f), Offset(w * 0.67f, h * 0.58f), 1.7.dp.toPx(), StrokeCap.Round)
            }
            PhoneSubTab.CONTACTS -> {
                drawCircle(tint, radius = w * 0.18f, center = Offset(w * 0.50f, h * 0.32f), style = stroke)
                val arc = Path().apply {
                    moveTo(w * 0.20f, h * 0.84f)
                    cubicTo(w * 0.20f, h * 0.58f, w * 0.80f, h * 0.58f, w * 0.80f, h * 0.84f)
                }
                drawPath(arc, tint, style = stroke)
            }
            PhoneSubTab.KEYPAD -> {
                val r = 1.5.dp.toPx()
                listOf(0.24f, 0.50f, 0.76f).forEach { x ->
                    listOf(0.22f, 0.48f, 0.74f).forEach { y ->
                        drawCircle(tint, radius = r, center = Offset(w * x, h * y))
                    }
                }
            }
        }
    }
}

@Composable
private fun MessagesSubTabIcon(tab: MessagesSubTab, tint: Color) {
    Canvas(modifier = Modifier.size(17.dp)) {
        val stroke = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width; val h = size.height
        when (tab) {
            MessagesSubTab.ALL -> {
                val p = Path().apply {
                    moveTo(w * 0.14f, h * 0.20f)
                    lineTo(w * 0.86f, h * 0.20f)
                    lineTo(w * 0.86f, h * 0.68f)
                    lineTo(w * 0.42f, h * 0.68f)
                    lineTo(w * 0.20f, h * 0.85f)
                    lineTo(w * 0.24f, h * 0.68f)
                    lineTo(w * 0.14f, h * 0.68f)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }
            MessagesSubTab.UNREAD -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.24f), Size(w * 0.72f, h * 0.52f), CornerRadius(3.dp.toPx()), style = stroke)
                val flap = Path().apply {
                    moveTo(w * 0.18f, h * 0.28f)
                    lineTo(w * 0.50f, h * 0.54f)
                    lineTo(w * 0.82f, h * 0.28f)
                }
                drawPath(flap, tint, style = stroke)
                drawCircle(OneUiColors.SimBlue, radius = 2.6.dp.toPx(), center = Offset(w * 0.82f, h * 0.22f))
            }
            MessagesSubTab.ARCHIVED -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.18f), Size(w * 0.72f, h * 0.18f), CornerRadius(2.dp.toPx()), style = stroke)
                drawRoundRect(tint, Offset(w * 0.20f, h * 0.36f), Size(w * 0.60f, h * 0.48f), CornerRadius(2.5.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.40f, h * 0.56f), Offset(w * 0.60f, h * 0.56f), 1.6.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun NotesSubTabIcon(tab: NotesSubTab, tint: Color) {
    Canvas(modifier = Modifier.size(17.dp)) {
        val stroke = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width; val h = size.height
        when (tab) {
            NotesSubTab.MEMOIR -> {
                drawRoundRect(tint, Offset(w * 0.20f, h * 0.12f), Size(w * 0.62f, h * 0.76f), CornerRadius(3.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.34f, h * 0.12f), Offset(w * 0.34f, h * 0.88f), 1.5.dp.toPx())
            }
            NotesSubTab.BOARD -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.16f), Size(w * 0.72f, h * 0.68f), CornerRadius(3.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.14f, h * 0.42f), Offset(w * 0.86f, h * 0.42f), 1.4.dp.toPx())
                drawLine(tint, Offset(w * 0.46f, h * 0.42f), Offset(w * 0.46f, h * 0.84f), 1.4.dp.toPx())
            }
            NotesSubTab.CALENDAR -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.20f), Size(w * 0.72f, h * 0.66f), CornerRadius(3.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.14f, h * 0.40f), Offset(w * 0.86f, h * 0.40f), 1.4.dp.toPx())
                drawLine(tint, Offset(w * 0.34f, h * 0.12f), Offset(w * 0.34f, h * 0.26f), 1.7.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.66f, h * 0.12f), Offset(w * 0.66f, h * 0.26f), 1.7.dp.toPx(), StrokeCap.Round)
            }
            NotesSubTab.LINKS -> {
                val p = Path().apply {
                    moveTo(w * 0.26f, h * 0.14f)
                    lineTo(w * 0.74f, h * 0.14f)
                    lineTo(w * 0.74f, h * 0.86f)
                    lineTo(w * 0.50f, h * 0.68f)
                    lineTo(w * 0.26f, h * 0.86f)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }
        }
    }
}

@Composable
private fun DriveSubTabIcon(tab: DriveSubTab, tint: Color) {
    Canvas(modifier = Modifier.size(17.dp)) {
        val stroke = Stroke(width = 1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width; val h = size.height
        when (tab) {
            DriveSubTab.FILES -> {
                val folder = Path().apply {
                    moveTo(w * 0.12f, h * 0.26f)
                    lineTo(w * 0.42f, h * 0.26f)
                    lineTo(w * 0.52f, h * 0.36f)
                    lineTo(w * 0.88f, h * 0.36f)
                    lineTo(w * 0.88f, h * 0.80f)
                    lineTo(w * 0.12f, h * 0.80f)
                    close()
                }
                drawPath(folder, tint, style = stroke)
            }
            DriveSubTab.GALLERY -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.18f), Size(w * 0.72f, h * 0.64f), CornerRadius(3.dp.toPx()), style = stroke)
                drawCircle(tint, radius = w * 0.08f, center = Offset(w * 0.34f, h * 0.38f))
                val m = Path().apply {
                    moveTo(w * 0.20f, h * 0.72f)
                    lineTo(w * 0.46f, h * 0.48f)
                    lineTo(w * 0.64f, h * 0.64f)
                    lineTo(w * 0.80f, h * 0.52f)
                }
                drawPath(m, tint, style = stroke)
            }
            DriveSubTab.SYNC -> {
                drawCircle(tint, radius = w * 0.34f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawLine(tint, Offset(w * 0.66f, h * 0.18f), Offset(w * 0.82f, h * 0.32f), 1.7.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.68f), Offset(w * 0.34f, h * 0.82f), 1.7.dp.toPx(), StrokeCap.Round)
            }
            DriveSubTab.STORAGE -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.22f), Size(w * 0.68f, h * 0.22f), CornerRadius(3.dp.toPx()), style = stroke)
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.56f), Size(w * 0.68f, h * 0.22f), CornerRadius(3.dp.toPx()), style = stroke)
            }
        }
    }
}

@Composable
private fun AppDrawerDotsIcon(tint: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width; val h = size.height
        val r = 1.4.dp.toPx()
        listOf(0.22f, 0.50f, 0.78f).forEach { x ->
            listOf(0.22f, 0.50f, 0.78f).forEach { y ->
                drawCircle(tint, radius = r, center = Offset(w * x, h * y))
            }
        }
    }
}
