package ir.jklqw.vaultsync.ui.screens.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.jklqw.vaultsync.core.model.CallVaultEntry
import ir.jklqw.vaultsync.core.model.PhoneFossifyLogic
import ir.jklqw.vaultsync.ui.theme.OneUiColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val PhoneAvatarPalette = listOf(
    Color(0xFF4F8CFF),
    Color(0xFF34C759),
    Color(0xFFE37400),
    Color(0xFFA855F7),
    Color(0xFF00ACC1),
    Color(0xFFEC407A),
    Color(0xFF5C6BC0)
)

internal fun phoneAvatarColor(name: String): Color =
    PhoneAvatarPalette[abs(name.hashCode()) % PhoneAvatarPalette.size]

data class PhoneDetailTarget(
    val contactId: String?,
    val displayName: String,
    val phones: List<String>,
    val emails: List<String>
)

/**
 * Fossify Phone-inspired Contact / Caller Detail Sheet with:
 * - Direct Call, Jump to Encrypted SMS, Toggle Favorite, Copy Number
 * - Per-contact recent call history
 */
@Composable
fun PhoneContactDetailDialog(
    target: PhoneDetailTarget,
    isFavorite: Boolean,
    recentCalls: List<CallVaultEntry>,
    onDismiss: () -> Unit,
    onPlaceCall: (String) -> Unit,
    onMessageNumber: (String) -> Unit,
    onToggleFavorite: ((String) -> Unit)?,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val avatarColor = remember(target.displayName) { phoneAvatarColor(target.displayName) }
    val initial = remember(target.displayName) { target.displayName.trim().firstOrNull()?.uppercase() ?: "#" }
    val primaryPhone = target.phones.firstOrNull().orEmpty()
    val fmt = remember { DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.ENGLISH) }

    val matchingCalls = remember(target.phones, recentCalls) {
        val keys = target.phones.map { PhoneFossifyLogic.normalizePhoneKey(it) }.toSet()
        recentCalls.filter { PhoneFossifyLogic.normalizePhoneKey(it.number) in keys }.take(5)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF141519),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(28.dp))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(avatarColor.copy(alpha = 0.24f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(initial, color = avatarColor, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                target.displayName,
                                color = OneUiColors.TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                primaryPhone.ifBlank { "No phone number" },
                                color = OneUiColors.TextSecondary,
                                fontSize = 13.sp
                            )
                        }
                    }

                    if (target.contactId != null && onToggleFavorite != null) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (isFavorite) Color(0xFFF59E0B).copy(alpha = 0.22f) else OneUiColors.CardElevated)
                                .clickable { onToggleFavorite(target.contactId) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isFavorite) "★" else "☆",
                                color = if (isFavorite) Color(0xFFF59E0B) else OneUiColors.TextSecondary,
                                fontSize = 18.sp
                            )
                        }
                    }
                }

                // Quick Actions: Call | Message | Copy
                if (primaryPhone.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onDismiss()
                                onPlaceCall(primaryPhone)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = OneUiColors.CallOutgoingGreen),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Call", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            onClick = {
                                onDismiss()
                                onMessageNumber(primaryPhone)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = OneUiColors.SimBlue),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Message", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Phone", primaryPhone))
                                onCopied("Copied $primaryPhone")
                            },
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text("Copy", fontSize = 12.5.sp)
                        }
                    }
                }

                if (target.phones.size > 1 || target.emails.isNotEmpty()) {
                    HorizontalDivider(color = OneUiColors.Hairline)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        target.phones.forEach { num ->
                            Text("TEL: $num", color = OneUiColors.TextPrimary, fontSize = 12.5.sp)
                        }
                        target.emails.forEach { em ->
                            Text("MAIL: $em", color = OneUiColors.SimBlue, fontSize = 12.5.sp)
                        }
                    }
                }

                if (matchingCalls.isNotEmpty()) {
                    HorizontalDivider(color = OneUiColors.Hairline)
                    Text("Recent Call History", color = OneUiColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        matchingCalls.forEach { call ->
                            val dur = PhoneFossifyLogic.formatCallDuration(call.durationSec)
                            val whenStr = if (call.timestampMs > 0L) {
                                fmt.format(Instant.ofEpochMilli(call.timestampMs).atZone(ZoneId.systemDefault()))
                            } else ""
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${call.callType.lowercase().replaceFirstChar { it.uppercase() }}${if (dur.isNotBlank()) " • $dur" else ""}",
                                    color = if (call.callType == "MISSED") OneUiColors.CallMissedRed else OneUiColors.TextPrimary,
                                    fontSize = 12.5.sp
                                )
                                Text(whenStr, color = OneUiColors.TextSecondary, fontSize = 11.5.sp)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Close")
                }
            }
        }
    }
}

@Composable
internal fun PhoneSearchIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(color, radius = s * 0.31f, center = Offset(s * 0.42f, s * 0.42f), style = stroke)
        drawLine(color, Offset(s * 0.65f, s * 0.65f), Offset(s * 0.88f, s * 0.88f), 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
internal fun PhoneCallSmallIcon(color: Color, size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.24f, h * 0.18f)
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
        drawPath(p, color = color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
