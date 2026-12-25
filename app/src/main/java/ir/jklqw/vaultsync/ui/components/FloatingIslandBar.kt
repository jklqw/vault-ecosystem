package ir.jklqw.vaultsync.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.jklqw.vaultsync.ui.theme.OneUiColors

enum class IslandTab(val label: String) {
    PHONE("Phone"),
    MESSENGER("Messenger"),
    NOTES("Notes"),
    DRIVE("Drive")
}

/**
 * Floating pill-shaped Island Bottom Menu inspired by Samsung One UI 7 dark mode:
 * Hovering rounded capsule with active item pill highlight for Phone / Messenger / Notes / Drive.
 */
@Composable
fun FloatingIslandBar(
    selectedTab: IslandTab,
    onSelect: (IslandTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .shadow(elevation = 14.dp, shape = RoundedCornerShape(26.dp))
                .clip(RoundedCornerShape(26.dp))
                .background(OneUiColors.IslandSurface.copy(alpha = 0.96f))
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(26.dp))
                .padding(horizontal = 5.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IslandTab.entries.forEach { tab ->
                val active = tab == selectedTab
                val contentColor = if (active) OneUiColors.TextPrimary else OneUiColors.TextSecondary

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(if (active) OneUiColors.IslandActivePill else Color.Transparent)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(tab) }
                        .padding(horizontal = 15.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        IslandTabIcon(tab = tab, tint = contentColor)
                        Text(
                            text = tab.label,
                            color = contentColor,
                            fontSize = 10.sp,
                            lineHeight = 11.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IslandTabIcon(tab: IslandTab, tint: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height

        when (tab) {
            IslandTab.PHONE -> {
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
            IslandTab.MESSENGER -> {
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
                drawLine(tint, Offset(w * 0.32f, h * 0.42f), Offset(w * 0.68f, h * 0.42f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.32f, h * 0.54f), Offset(w * 0.56f, h * 0.54f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
            }
            IslandTab.NOTES -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.20f, h * 0.12f),
                    size = Size(w * 0.60f, h * 0.76f),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.34f, h * 0.34f), Offset(w * 0.66f, h * 0.34f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.34f, h * 0.50f), Offset(w * 0.66f, h * 0.50f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.34f, h * 0.66f), Offset(w * 0.54f, h * 0.66f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
            }
            IslandTab.DRIVE -> {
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
