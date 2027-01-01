package ir.jklqw.vaultsync.ui.screens.messages

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

internal val MsgAvatarPalette = listOf(
    Color(0xFF4F8CFF),
    Color(0xFF34A853),
    Color(0xFFE37400),
    Color(0xFFAB47BC),
    Color(0xFF00ACC1),
    Color(0xFFEC407A),
    Color(0xFF5C6BC0),
    Color(0xFF26A69A)
)

internal val MsgOutgoingBlue = Color(0xFF0B57D0)
internal val MsgIncomingSurface = Color(0xFF1E1F22)
internal val MsgSearchBarBg = Color(0xFF1C1D20)
internal val MsgComposerBg = Color(0xFF1E1F23)

internal fun msgAvatarColorFor(name: String): Color =
    MsgAvatarPalette[abs(name.hashCode()) % MsgAvatarPalette.size]

internal fun formatMsgTime(tsMs: Long): String {
    if (tsMs <= 0L) return ""
    val zdt = Instant.ofEpochMilli(tsMs).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    return when {
        zdt.toLocalDate() == today -> DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH).format(zdt)
        zdt.toLocalDate() == today.minusDays(1) -> "Yesterday"
        zdt.year == today.year -> DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH).format(zdt)
        else -> DateTimeFormatter.ofPattern("MM/dd/yy", Locale.ENGLISH).format(zdt)
    }
}

internal fun formatMsgClock(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return "$m:${s.toString().padStart(2, '0')}"
}

internal fun decodeMsgBase64Bitmap(base64: String?): Bitmap? {
    if (base64.isNullOrBlank()) return null
    return try {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Exception) {
        null
    }
}

@Composable
internal fun MsgSearchIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(color, radius = s * 0.31f, center = Offset(s * 0.42f, s * 0.42f), style = stroke)
        drawLine(color, Offset(s * 0.65f, s * 0.65f), Offset(s * 0.88f, s * 0.88f), 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
internal fun MsgMoreDotsIcon(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val cx = size.width / 2f
        val r = 1.7.dp.toPx()
        drawCircle(color, r, Offset(cx, size.height * 0.22f))
        drawCircle(color, r, Offset(cx, size.height * 0.50f))
        drawCircle(color, r, Offset(cx, size.height * 0.78f))
    }
}

@Composable
internal fun MsgBackArrowIcon(color: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val w = size.width; val h = size.height
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val p = Path().apply {
            moveTo(w * 0.56f, h * 0.20f)
            lineTo(w * 0.24f, h * 0.50f)
            lineTo(w * 0.56f, h * 0.80f)
        }
        drawPath(p, color, style = stroke)
        drawLine(color, Offset(w * 0.26f, h * 0.50f), Offset(w * 0.82f, h * 0.50f), 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
internal fun MsgChatBubbleIcon(color: Color, size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.14f, h * 0.18f)
            lineTo(w * 0.86f, h * 0.18f)
            lineTo(w * 0.86f, h * 0.70f)
            lineTo(w * 0.42f, h * 0.70f)
            lineTo(w * 0.18f, h * 0.88f)
            lineTo(w * 0.22f, h * 0.70f)
            lineTo(w * 0.14f, h * 0.70f)
            close()
        }
        drawPath(p, color, style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun MsgGalleryIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        drawRoundRect(color, Offset(w * 0.12f, h * 0.16f), Size(w * 0.76f, h * 0.68f), CornerRadius(3.dp.toPx()), style = Stroke(1.7.dp.toPx()))
        drawCircle(color, radius = w * 0.08f, center = Offset(w * 0.34f, h * 0.38f))
        val m = Path().apply {
            moveTo(w * 0.18f, h * 0.74f)
            lineTo(w * 0.44f, h * 0.50f)
            lineTo(w * 0.62f, h * 0.66f)
            lineTo(w * 0.74f, h * 0.54f)
            lineTo(w * 0.84f, h * 0.74f)
        }
        drawPath(m, color, style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun MsgCameraIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(color, Offset(w * 0.10f, h * 0.28f), Size(w * 0.80f, h * 0.54f), CornerRadius(3.dp.toPx()), style = stroke)
        drawLine(color, Offset(w * 0.34f, h * 0.28f), Offset(w * 0.42f, h * 0.16f), 1.7.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(w * 0.42f, h * 0.16f), Offset(w * 0.58f, h * 0.16f), 1.7.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(w * 0.58f, h * 0.16f), Offset(w * 0.66f, h * 0.28f), 1.7.dp.toPx(), StrokeCap.Round)
        drawCircle(color, radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.55f), style = stroke)
    }
}

@Composable
internal fun MsgFileIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.22f, h * 0.12f)
            lineTo(w * 0.62f, h * 0.12f)
            lineTo(w * 0.80f, h * 0.30f)
            lineTo(w * 0.80f, h * 0.88f)
            lineTo(w * 0.22f, h * 0.88f)
            close()
        }
        drawPath(p, color, style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun MsgMicIcon(color: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round)
        drawRoundRect(color, Offset(w * 0.35f, h * 0.12f), Size(w * 0.30f, h * 0.48f), CornerRadius(6.dp.toPx()), style = stroke)
        val arc = Path().apply {
            moveTo(w * 0.22f, h * 0.46f)
            cubicTo(w * 0.22f, h * 0.74f, w * 0.78f, h * 0.74f, w * 0.78f, h * 0.46f)
        }
        drawPath(arc, color, style = stroke)
        drawLine(color, Offset(w * 0.50f, h * 0.70f), Offset(w * 0.50f, h * 0.88f), 1.7.dp.toPx(), StrokeCap.Round)
        drawLine(color, Offset(w * 0.36f, h * 0.88f), Offset(w * 0.64f, h * 0.88f), 1.7.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
internal fun MsgSendArrowIcon(color: Color, size: Dp = 20.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.14f, h * 0.16f)
            lineTo(w * 0.90f, h * 0.50f)
            lineTo(w * 0.14f, h * 0.84f)
            lineTo(w * 0.28f, h * 0.50f)
            close()
        }
        drawPath(p, color)
    }
}

@Composable
internal fun MsgLockIcon(color: Color, size: Dp = 12.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        drawRoundRect(color, Offset(w * 0.20f, h * 0.46f), Size(w * 0.60f, h * 0.44f), CornerRadius(2.dp.toPx()))
        val shackle = Path().apply {
            moveTo(w * 0.32f, h * 0.46f)
            lineTo(w * 0.32f, h * 0.30f)
            cubicTo(w * 0.32f, h * 0.10f, w * 0.68f, h * 0.10f, w * 0.68f, h * 0.30f)
            lineTo(w * 0.68f, h * 0.46f)
        }
        drawPath(shackle, color, style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
internal fun MsgPhoneIcon(color: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val w = size.width; val h = size.height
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
        drawPath(p, color, style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
