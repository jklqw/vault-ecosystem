package ir.jklqw.vaultsync.ui.screens.launcher

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import ir.jklqw.vaultsync.core.launcher.HostedAndroidWidgetInfo
import ir.jklqw.vaultsync.ui.theme.OneUiColors

/**
 * Renders third-party Android `AppWidgetHostView` widgets inside the VaultSync Launcher Home,
 * supporting live height resizing and removal in Edit mode.
 */
@Composable
fun AndroidWidgetsHostSection(
    widgets: List<HostedAndroidWidgetInfo>,
    isEditing: Boolean,
    createHostView: (Context, HostedAndroidWidgetInfo) -> AppWidgetHostView?,
    onCycleHeight: (appWidgetId: Int) -> Unit,
    onRemoveWidget: (appWidgetId: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (widgets.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        widgets.forEach { info ->
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = OneUiColors.CardSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = if (isEditing) 1.5.dp else 1.dp,
                        color = if (isEditing) Color(0xFF818CF8) else OneUiColors.Hairline,
                        shape = RoundedCornerShape(24.dp)
                    )
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (isEditing) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(OneUiColors.CardElevated.copy(alpha = 0.7f))
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = info.label,
                                color = OneUiColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "${info.heightDp}dp ↕",
                                    color = OneUiColors.SimBlue,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onCycleHeight(info.appWidgetId) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                                Text(
                                    text = "Remove",
                                    color = OneUiColors.CallMissedRed,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onRemoveWidget(info.appWidgetId) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(info.heightDp.dp)
                            .padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                FrameLayout(ctx).apply {
                                    val hostView = createHostView(ctx, info)
                                    if (hostView != null) {
                                        addView(
                                            hostView,
                                            FrameLayout.LayoutParams(
                                                FrameLayout.LayoutParams.MATCH_PARENT,
                                                FrameLayout.LayoutParams.MATCH_PARENT
                                            )
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(info.heightDp.dp)
                        )
                    }
                }
            }
        }
    }
}
