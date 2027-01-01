package ir.jklqw.vaultsync.ui.screens.overview

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import ir.jklqw.vaultsync.core.model.BentoPlacementEngine
import ir.jklqw.vaultsync.core.model.DashboardGadgetConfig
import ir.jklqw.vaultsync.core.model.GadgetSize
import ir.jklqw.vaultsync.core.model.GadgetType
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import kotlin.math.roundToInt

/**
 * Interactive 2-column Bento Grid supporting:
 * - Long-press anywhere on a widget (even outside Edit mode) to lift and move by hand
 * - Immediate drag from the top grip bar in Edit mode with live spring reordering
 * - Direct finger drag on the bottom-right corner handle to resize smoothly between 1×1, 2×1, 1×2, and 2×2
 *   with a live ghost snap preview outline
 */
@Composable
fun DraggableBentoGrid(
    gadgets: List<DashboardGadgetConfig>,
    isEditing: Boolean,
    onEnterEditMode: () -> Unit,
    onReorder: (fromType: GadgetType, toType: GadgetType) -> Unit,
    onResize: (type: GadgetType, newSize: GadgetSize) -> Unit,
    onRemove: (type: GadgetType) -> Unit,
    modifier: Modifier = Modifier,
    itemContent: @Composable (DashboardGadgetConfig) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val gapDp = 10.dp
    val cellHeightDp = 148.dp

    val placements = remember(gadgets) { BentoPlacementEngine.computePlacements(gadgets) }
    val latestPlacements by rememberUpdatedState(placements)
    val latestIsEditing by rememberUpdatedState(isEditing)
    val totalRows = remember(placements) { BentoPlacementEngine.totalRows(placements).coerceAtLeast(1) }

    var draggingType by remember { mutableStateOf<GadgetType?>(null) }
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    var resizingType by remember { mutableStateOf<GadgetType?>(null) }
    var resizeStartSize by remember { mutableStateOf(GadgetSize.COMPACT) }
    var resizeDx by remember { mutableFloatStateOf(0f) }
    var resizeDy by remember { mutableFloatStateOf(0f) }
    var projectedResizeSize by remember { mutableStateOf<GadgetSize?>(null) }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gridMaxWidthDp = maxWidth
        val gridMaxWidthPx = with(density) { gridMaxWidthDp.toPx() }
        val cellWidthDp = (gridMaxWidthDp - gapDp) / 2f
        val cellWidthPx = with(density) { cellWidthDp.toPx() }
        val cellHeightPx = with(density) { cellHeightDp.toPx() }
        val gapPx = with(density) { gapDp.toPx() }
        val stepXPx = cellWidthPx + gapPx
        val stepYPx = cellHeightPx + gapPx

        val extraResizeRow = if (resizingType != null) 1 else 0
        val totalHeightDp = cellHeightDp * (totalRows + extraResizeRow) + gapDp * (totalRows + extraResizeRow - 1).coerceAtLeast(0)

        fun trySwapDraggedWidget(type: GadgetType) {
            val current = latestPlacements.firstOrNull { it.gadget.type == type } ?: return
            val baseX = current.col * stepXPx
            val baseY = current.row * stepYPx
            val curW = current.colSpan * cellWidthPx + (current.colSpan - 1) * gapPx
            val curH = current.rowSpan * cellHeightPx + (current.rowSpan - 1) * gapPx
            val centerX = baseX + dragOffsetX + curW / 2f
            val centerY = baseY + dragOffsetY + curH / 2f

            val target = latestPlacements.firstOrNull { other ->
                if (other.gadget.type == type) return@firstOrNull false
                val ox = other.col * stepXPx
                val oy = other.row * stepYPx
                val ow = other.colSpan * cellWidthPx + (other.colSpan - 1) * gapPx
                val oh = other.rowSpan * cellHeightPx + (other.rowSpan - 1) * gapPx
                centerX in ox..(ox + ow) && centerY in oy..(oy + oh)
            }
            if (target != null) {
                val targetBaseX = target.col * stepXPx
                val targetBaseY = target.row * stepYPx
                // Compensate offset so the card stays glued under the user's finger after swap
                dragOffsetX -= (targetBaseX - baseX)
                dragOffsetY -= (targetBaseY - baseY)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onReorder(type, target.gadget.type)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(totalHeightDp)
        ) {
            // Live ghost snap preview outline while finger-dragging the resize handle
            val activeResizeType = resizingType
            val previewSize = projectedResizeSize
            if (activeResizeType != null && previewSize != null) {
                val p = placements.firstOrNull { it.gadget.type == activeResizeType }
                if (p != null) {
                    val ghostCol = if (previewSize.colSpan >= 2) 0 else p.col
                    val ghostX by animateDpAsState(
                        targetValue = (cellWidthDp + gapDp) * ghostCol,
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
                        label = "ghostX"
                    )
                    val ghostY = (cellHeightDp + gapDp) * p.row
                    val ghostW by animateDpAsState(
                        targetValue = cellWidthDp * previewSize.colSpan + gapDp * (previewSize.colSpan - 1),
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
                        label = "ghostW"
                    )
                    val ghostH by animateDpAsState(
                        targetValue = cellHeightDp * previewSize.rowSpan + gapDp * (previewSize.rowSpan - 1),
                        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
                        label = "ghostH"
                    )
                    Box(
                        modifier = Modifier
                            .zIndex(15f)
                            .offset(x = ghostX, y = ghostY)
                            .width(ghostW)
                            .height(ghostH)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0x286366F1))
                            .border(2.dp, Color(0xFF818CF8), RoundedCornerShape(24.dp))
                            .padding(10.dp),
                        contentAlignment = Alignment.BottomStart
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF4F46E5))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "Snap: ${previewSize.label}",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            placements.forEach { placement ->
                val g = placement.gadget
                key(g.type.name) {
                    val isDragging = draggingType == g.type
                    val isResizing = resizingType == g.type

                    val targetX = (cellWidthDp + gapDp) * placement.col
                    val targetY = (cellHeightDp + gapDp) * placement.row
                    val targetW = cellWidthDp * placement.colSpan + gapDp * (placement.colSpan - 1)
                    val targetH = cellHeightDp * placement.rowSpan + gapDp * (placement.rowSpan - 1)

                    val animX by animateDpAsState(
                        targetValue = targetX,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                        label = "x_${g.type.name}"
                    )
                    val animY by animateDpAsState(
                        targetValue = targetY,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                        label = "y_${g.type.name}"
                    )
                    val animW by animateDpAsState(
                        targetValue = targetW,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                        label = "w_${g.type.name}"
                    )
                    val animH by animateDpAsState(
                        targetValue = targetH,
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                        label = "h_${g.type.name}"
                    )
                    val scale by animateFloatAsState(
                        targetValue = if (isDragging) 1.035f else 1f,
                        animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
                        label = "s_${g.type.name}"
                    )

                    val finalW = if (isResizing) {
                        val rawPx = (with(density) { targetW.toPx() } + resizeDx).coerceIn(cellWidthPx * 0.75f, gridMaxWidthPx)
                        with(density) { rawPx.toDp() }
                    } else animW

                    val finalH = if (isResizing) {
                        val rawPx = (with(density) { targetH.toPx() } + resizeDy).coerceIn(cellHeightPx * 0.75f, cellHeightPx * 2.3f)
                        with(density) { rawPx.toDp() }
                    } else animH

                    Box(
                        modifier = Modifier
                            .zIndex(if (isDragging || isResizing) 25f else 1f)
                            .offset(x = animX, y = animY)
                            .offset {
                                if (isDragging) IntOffset(dragOffsetX.roundToInt(), dragOffsetY.roundToInt())
                                else IntOffset.Zero
                            }
                            .width(finalW)
                            .height(finalH)
                            .scale(scale)
                            .pointerInput(g.type) {
                                // Long-press anywhere on a widget (even outside Edit mode) to lift & move by hand!
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        if (!latestIsEditing) onEnterEditMode()
                                        draggingType = g.type
                                        dragOffsetX = 0f
                                        dragOffsetY = 0f
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDragEnd = {
                                        draggingType = null
                                        dragOffsetX = 0f
                                        dragOffsetY = 0f
                                    },
                                    onDragCancel = {
                                        draggingType = null
                                        dragOffsetX = 0f
                                        dragOffsetY = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragOffsetX += dragAmount.x
                                        dragOffsetY += dragAmount.y
                                        trySwapDraggedWidget(g.type)
                                    }
                                )
                            }
                    ) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = OneUiColors.CardSurface,
                            modifier = Modifier
                                .fillMaxSize()
                                .shadow(
                                    elevation = if (isDragging) 18.dp else 0.dp,
                                    shape = RoundedCornerShape(24.dp)
                                )
                                .border(
                                    width = if (isDragging || isResizing) 2.dp else if (isEditing) 1.4.dp else 1.dp,
                                    color = when {
                                        isDragging || isResizing -> Color(0xFF818CF8)
                                        isEditing -> Color(0xFF6366F1).copy(alpha = 0.65f)
                                        else -> OneUiColors.Hairline
                                    },
                                    shape = RoundedCornerShape(24.dp)
                                )
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(
                                            start = 13.dp,
                                            end = 13.dp,
                                            top = if (isEditing) 30.dp else 13.dp,
                                            bottom = if (isEditing) 22.dp else 13.dp
                                        )
                                ) {
                                    itemContent(g)
                                }

                                // Edit Mode Direct Touch Controls:
                                // Top bar = Immediate finger drag-to-move grip + Remove button + Size badge
                                if (isEditing) {
                                    Row(
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .fillMaxWidth()
                                            .height(30.dp)
                                            .padding(horizontal = 8.dp)
                                            .pointerInput(g.type, "directDrag") {
                                                detectDragGestures(
                                                    onDragStart = {
                                                        draggingType = g.type
                                                        dragOffsetX = 0f
                                                        dragOffsetY = 0f
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    },
                                                    onDragEnd = {
                                                        draggingType = null
                                                        dragOffsetX = 0f
                                                        dragOffsetY = 0f
                                                    },
                                                    onDragCancel = {
                                                        draggingType = null
                                                        dragOffsetX = 0f
                                                        dragOffsetY = 0f
                                                    },
                                                    onDrag = { change, dragAmount ->
                                                        change.consume()
                                                        dragOffsetX += dragAmount.x
                                                        dragOffsetY += dragAmount.y
                                                        trySwapDraggedWidget(g.type)
                                                    }
                                                )
                                            },
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // Remove ("−") button
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(OneUiColors.CallMissedRed.copy(alpha = 0.22f))
                                                .clickable {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onRemove(g.type)
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text("−", color = OneUiColors.CallMissedRed, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        }

                                        // Center visual drag handle pill
                                        Box(
                                            modifier = Modifier
                                                .width(30.dp)
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(50))
                                                .background(Color(0xFF6366F1).copy(alpha = 0.7f))
                                        )

                                        // Tap size badge to quickly cycle size too
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(OneUiColors.CardElevated)
                                                .clickable {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onResize(g.type, g.size.next())
                                                }
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(g.size.label, color = OneUiColors.TextSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }

                                    // Bottom-Right Direct Finger Resize Handle
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .size(34.dp)
                                            .pointerInput(g.type, g.size) {
                                                detectDragGestures(
                                                    onDragStart = {
                                                        resizingType = g.type
                                                        resizeStartSize = g.size
                                                        resizeDx = 0f
                                                        resizeDy = 0f
                                                        projectedResizeSize = g.size
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    },
                                                    onDragEnd = {
                                                        val snapped = projectedResizeSize
                                                        if (snapped != null && snapped != resizeStartSize) {
                                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            onResize(g.type, snapped)
                                                        }
                                                        resizingType = null
                                                        resizeDx = 0f
                                                        resizeDy = 0f
                                                        projectedResizeSize = null
                                                    },
                                                    onDragCancel = {
                                                        resizingType = null
                                                        resizeDx = 0f
                                                        resizeDy = 0f
                                                        projectedResizeSize = null
                                                    },
                                                    onDrag = { change, dragAmount ->
                                                        change.consume()
                                                        resizeDx += dragAmount.x
                                                        resizeDy += dragAmount.y
                                                        val snapped = BentoPlacementEngine.snapResizeDrag(
                                                            startSize = resizeStartSize,
                                                            dragDxPx = resizeDx,
                                                            dragDyPx = resizeDy,
                                                            cellWidthPx = cellWidthPx,
                                                            cellHeightPx = cellHeightPx
                                                        )
                                                        if (snapped != projectedResizeSize) {
                                                            projectedResizeSize = snapped
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        }
                                                    }
                                                )
                                            },
                                        contentAlignment = Alignment.BottomEnd
                                    ) {
                                        Canvas(
                                            modifier = Modifier
                                                .padding(6.dp)
                                                .size(16.dp)
                                        ) {
                                            val w = this.size.width
                                            val h = this.size.height
                                            val c = Color(0xFF818CF8)
                                            val sw = 2.dp.toPx()
                                            // Corner resize grip lines
                                            drawLine(c, Offset(w * 0.25f, h * 0.92f), Offset(w * 0.92f, h * 0.92f), sw, StrokeCap.Round)
                                            drawLine(c, Offset(w * 0.92f, h * 0.25f), Offset(w * 0.92f, h * 0.92f), sw, StrokeCap.Round)
                                            drawLine(c.copy(alpha = 0.65f), Offset(w * 0.35f, h * 0.65f), Offset(w * 0.65f, h * 0.35f), 1.6.dp.toPx(), StrokeCap.Round)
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
