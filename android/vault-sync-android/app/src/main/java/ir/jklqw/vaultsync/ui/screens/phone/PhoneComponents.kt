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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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

@Composable
fun OneUiCircleAction(
    label: String,
    bgColor: Color,
    contentColor: Color = Color.White,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(bgColor),
            contentAlignment = Alignment.Center
        ) {
            icon(contentColor)
        }
        Text(label, color = OneUiColors.TextSecondary, fontSize = 10.5.sp, maxLines = 1)
    }
}

/**
 * Samsung One UI Contact / Caller Detail Sheet.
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
        recentCalls.filter { PhoneFossifyLogic.normalizePhoneKey(it.number) in keys }.take(6)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(30.dp),
            color = OneUiColors.CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .border(1.dp, OneUiColors.IslandBorder, RoundedCornerShape(30.dp))
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // One UI Centered Hero Avatar & Name
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .clip(CircleShape)
                        .background(avatarColor.copy(alpha = 0.24f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(initial, color = avatarColor, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        target.displayName,
                        color = OneUiColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (primaryPhone.isNotBlank()) {
                        Text(
                            PhoneFossifyLogic.formatDialNumberDisplay(primaryPhone),
                            color = OneUiColors.TextSecondary,
                            fontSize = 13.5.sp
                        )
                    }
                }

                // Samsung One UI 4-button circular action strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    if (primaryPhone.isNotBlank()) {
                        OneUiCircleAction("Call", OneUiColors.CallOutgoingGreen, Color.White, onClick = {
                            onDismiss()
                            onPlaceCall(primaryPhone)
                        }) { PhoneCallSmallIcon(it, 18.dp) }

                        OneUiCircleAction("Message", OneUiColors.SimBlue, Color.White, onClick = {
                            onDismiss()
                            onMessageNumber(primaryPhone)
                        }) { PhoneMsgTinyIcon(it, 18.dp) }

                        OneUiCircleAction("Copy", OneUiColors.CardElevated, OneUiColors.TextPrimary, onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Phone", primaryPhone))
                            onCopied("Copied $primaryPhone")
                        }) { Text("⧉", color = it, fontSize = 16.sp) }
                    }
                    if (target.contactId != null && onToggleFavorite != null) {
                        OneUiCircleAction(
                            label = if (isFavorite) "Starred" else "Favorite",
                            bgColor = if (isFavorite) Color(0xFFF59E0B).copy(alpha = 0.24f) else OneUiColors.CardElevated,
                            contentColor = if (isFavorite) Color(0xFFF59E0B) else OneUiColors.TextPrimary,
                            onClick = { onToggleFavorite(target.contactId) }
                        ) { Text(if (isFavorite) "★" else "☆", color = it, fontSize = 18.sp) }
                    }
                }

                // Numbers & Emails Card
                if (target.phones.isNotEmpty() || target.emails.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = OneUiColors.CardElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            target.phones.forEach { num ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onDismiss(); onPlaceCall(num) },
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Mobile", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                                    Text(num, color = OneUiColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                            target.emails.forEach { em ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Email", color = OneUiColors.TextSecondary, fontSize = 12.sp)
                                    Text(em, color = OneUiColors.SimBlue, fontSize = 12.5.sp)
                                }
                            }
                        }
                    }
                }

                // Call History Card
                if (matchingCalls.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = OneUiColors.CardElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("History", color = OneUiColors.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            matchingCalls.forEachIndexed { idx, call ->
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
                                if (idx < matchingCalls.lastIndex) {
                                    HorizontalDivider(color = OneUiColors.Hairline)
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Close")
                }
            }
        }
    }
}

@Composable
fun AddEncryptedContactDialog(
    initialPhone: String,
    onDismiss: () -> Unit,
    onSave: (name: String, phone: String, email: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var phone by remember(initialPhone) { mutableStateOf(initialPhone) }
    var email by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OneUiColors.CardSurface,
        title = { Text("Add to Encrypted Contacts", color = OneUiColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone number") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Email (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (phone.isNotBlank() || name.isNotBlank()) {
                        onSave(name, phone, email)
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = OneUiColors.CallOutgoingGreen),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Save", color = Color.White) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun SpeedDialAssignDialog(
    digit: String,
    currentNumber: String?,
    onDismiss: () -> Unit,
    onSave: (digit: String, number: String) -> Unit
) {
    var num by remember(digit, currentNumber) { mutableStateOf(currentNumber.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OneUiColors.CardSurface,
        title = { Text("Speed Dial #$digit", color = OneUiColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Long-press key $digit on the Keypad to instantly dial this number.",
                    color = OneUiColors.TextSecondary,
                    fontSize = 12.5.sp
                )
                OutlinedTextField(
                    value = num,
                    onValueChange = { num = it },
                    label = { Text("Phone number (leave blank to clear)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(digit, num); onDismiss() }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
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

@Composable
internal fun PhoneMsgTinyIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.14f, h * 0.20f)
            lineTo(w * 0.86f, h * 0.20f)
            lineTo(w * 0.86f, h * 0.68f)
            lineTo(w * 0.44f, h * 0.68f)
            lineTo(w * 0.20f, h * 0.86f)
            lineTo(w * 0.24f, h * 0.68f)
            lineTo(w * 0.14f, h * 0.68f)
            close()
        }
        drawPath(p, color, style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun PhoneInfoCircleIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val cx = this.size.width / 2f; val cy = this.size.height / 2f
        val r = this.size.minDimension * 0.42f
        drawCircle(color, radius = r, center = Offset(cx, cy), style = Stroke(1.8.dp.toPx()))
        drawCircle(color, radius = 1.3.dp.toPx(), center = Offset(cx, cy - r * 0.42f))
        drawLine(color, Offset(cx, cy - r * 0.12f), Offset(cx, cy + r * 0.48f), 1.9.dp.toPx(), StrokeCap.Round)
    }
}
