package ir.jklqw.vaultsync.ui.components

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
import ir.jklqw.vaultsync.core.drive.LocalFileKind
import ir.jklqw.vaultsync.core.model.SyncBoardDocType

/**
 * Minimalist geometric 24×24 stroke vector icon set inspired by `icons.d2studio.dev/icons`.
 * Rendered natively via Compose Canvas with uniform rounded stroke geometry (0 external deps, 0 network).
 */
enum class D2IconGlyph {
    FOLDER,
    FOLDER_PLUS,
    IMAGE,
    VIDEO,
    AUDIO,
    DOCUMENT,
    SPREADSHEET,
    MARKDOWN,
    ARCHIVE,
    APK_PACKAGE,
    FILE_GENERIC,
    DOWNLOAD,
    VAULT_SHIELD,
    SMARTPHONE,
    CLOUD_LOCK,
    LOCK,
    REFRESH,
    EYE,
    EYE_OFF,
    SEARCH,
    TRASH,
    EXTERNAL_OPEN,
    GALLERY,
    UPLOAD,
    ARROW_LEFT,
    CHEVRON_RIGHT;

    companion object {
        fun forLocalKind(kind: LocalFileKind): D2IconGlyph = when (kind) {
            LocalFileKind.FOLDER -> FOLDER
            LocalFileKind.IMAGE -> IMAGE
            LocalFileKind.VIDEO -> VIDEO
            LocalFileKind.AUDIO -> AUDIO
            LocalFileKind.DOCUMENT -> DOCUMENT
            LocalFileKind.ARCHIVE -> ARCHIVE
            LocalFileKind.APK -> APK_PACKAGE
            LocalFileKind.OTHER -> FILE_GENERIC
        }

        fun forSyncBoardType(type: SyncBoardDocType): D2IconGlyph = when (type) {
            SyncBoardDocType.MARKDOWN -> MARKDOWN
            SyncBoardDocType.SHEET -> SPREADSHEET
            SyncBoardDocType.DOC -> DOCUMENT
            SyncBoardDocType.IMPORTED_FILE -> FILE_GENERIC
        }
    }
}

@Composable
fun D2VectorIcon(
    glyph: D2IconGlyph,
    tint: Color,
    size: Dp = 20.dp,
    strokeWidth: Dp = 1.75.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = strokeWidth.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (glyph) {
            D2IconGlyph.FOLDER -> {
                val p = Path().apply {
                    moveTo(w * 0.12f, h * 0.28f)
                    lineTo(w * 0.12f, h * 0.78f)
                    cubicTo(w * 0.12f, h * 0.84f, w * 0.16f, h * 0.86f, w * 0.22f, h * 0.86f)
                    lineTo(w * 0.78f, h * 0.86f)
                    cubicTo(w * 0.84f, h * 0.86f, w * 0.88f, h * 0.84f, w * 0.88f, h * 0.78f)
                    lineTo(w * 0.88f, h * 0.36f)
                    cubicTo(w * 0.88f, h * 0.30f, w * 0.84f, h * 0.28f, w * 0.78f, h * 0.28f)
                    lineTo(w * 0.48f, h * 0.28f)
                    lineTo(w * 0.40f, h * 0.18f)
                    lineTo(w * 0.22f, h * 0.18f)
                    cubicTo(w * 0.16f, h * 0.18f, w * 0.12f, h * 0.22f, w * 0.12f, h * 0.28f)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }

            D2IconGlyph.FOLDER_PLUS -> {
                val p = Path().apply {
                    moveTo(w * 0.12f, h * 0.28f)
                    lineTo(w * 0.12f, h * 0.78f)
                    cubicTo(w * 0.12f, h * 0.84f, w * 0.16f, h * 0.86f, w * 0.22f, h * 0.86f)
                    lineTo(w * 0.78f, h * 0.86f)
                    cubicTo(w * 0.84f, h * 0.86f, w * 0.88f, h * 0.84f, w * 0.88f, h * 0.78f)
                    lineTo(w * 0.88f, h * 0.36f)
                    cubicTo(w * 0.88f, h * 0.30f, w * 0.84f, h * 0.28f, w * 0.78f, h * 0.28f)
                    lineTo(w * 0.48f, h * 0.28f)
                    lineTo(w * 0.40f, h * 0.18f)
                    lineTo(w * 0.22f, h * 0.18f)
                    cubicTo(w * 0.16f, h * 0.18f, w * 0.12f, h * 0.22f, w * 0.12f, h * 0.28f)
                    close()
                }
                drawPath(p, tint, style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.46f), Offset(w * 0.50f, h * 0.70f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.58f), Offset(w * 0.62f, h * 0.58f), sw, StrokeCap.Round)
            }

            D2IconGlyph.IMAGE, D2IconGlyph.GALLERY -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.16f), Size(w * 0.72f, h * 0.68f), CornerRadius(3.5.dp.toPx()), style = stroke)
                drawCircle(tint, radius = w * 0.08f, center = Offset(w * 0.34f, h * 0.36f))
                val mtn = Path().apply {
                    moveTo(w * 0.16f, h * 0.74f)
                    lineTo(w * 0.42f, h * 0.52f)
                    lineTo(w * 0.58f, h * 0.66f)
                    lineTo(w * 0.70f, h * 0.54f)
                    lineTo(w * 0.85f, h * 0.74f)
                }
                drawPath(mtn, tint, style = stroke)
            }

            D2IconGlyph.VIDEO -> {
                drawRoundRect(tint, Offset(w * 0.12f, h * 0.20f), Size(w * 0.76f, h * 0.60f), CornerRadius(4.dp.toPx()), style = stroke)
                val play = Path().apply {
                    moveTo(w * 0.42f, h * 0.37f)
                    lineTo(w * 0.66f, h * 0.50f)
                    lineTo(w * 0.42f, h * 0.63f)
                    close()
                }
                drawPath(play, tint, style = stroke)
            }

            D2IconGlyph.AUDIO -> {
                drawLine(tint, Offset(w * 0.38f, h * 0.72f), Offset(w * 0.38f, h * 0.24f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.64f), Offset(w * 0.78f, h * 0.18f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.38f, h * 0.24f), Offset(w * 0.78f, h * 0.18f), sw, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.28f, h * 0.74f), style = stroke)
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.68f, h * 0.66f), style = stroke)
            }

            D2IconGlyph.DOCUMENT -> {
                val sheet = Path().apply {
                    moveTo(w * 0.22f, h * 0.12f)
                    lineTo(w * 0.58f, h * 0.12f)
                    lineTo(w * 0.78f, h * 0.32f)
                    lineTo(w * 0.78f, h * 0.88f)
                    lineTo(w * 0.22f, h * 0.88f)
                    close()
                }
                drawPath(sheet, tint, style = stroke)
                drawLine(tint, Offset(w * 0.58f, h * 0.12f), Offset(w * 0.58f, h * 0.32f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.58f, h * 0.32f), Offset(w * 0.78f, h * 0.32f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.34f, h * 0.52f), Offset(w * 0.66f, h * 0.52f), sw * 0.85f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.34f, h * 0.68f), Offset(w * 0.58f, h * 0.68f), sw * 0.85f, StrokeCap.Round)
            }

            D2IconGlyph.SPREADSHEET -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.16f), Size(w * 0.68f, h * 0.68f), CornerRadius(3.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.16f, h * 0.40f), Offset(w * 0.84f, h * 0.40f), sw * 0.85f)
                drawLine(tint, Offset(w * 0.16f, h * 0.62f), Offset(w * 0.84f, h * 0.62f), sw * 0.85f)
                drawLine(tint, Offset(w * 0.46f, h * 0.16f), Offset(w * 0.46f, h * 0.84f), sw * 0.85f)
            }

            D2IconGlyph.MARKDOWN -> {
                drawRoundRect(tint, Offset(w * 0.12f, h * 0.22f), Size(w * 0.76f, h * 0.56f), CornerRadius(3.5.dp.toPx()), style = stroke)
                val m = Path().apply {
                    moveTo(w * 0.26f, h * 0.62f)
                    lineTo(w * 0.26f, h * 0.38f)
                    lineTo(w * 0.38f, h * 0.52f)
                    lineTo(w * 0.50f, h * 0.38f)
                    lineTo(w * 0.50f, h * 0.62f)
                }
                drawPath(m, tint, style = stroke)
                drawLine(tint, Offset(w * 0.70f, h * 0.38f), Offset(w * 0.70f, h * 0.62f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.62f, h * 0.54f), Offset(w * 0.70f, h * 0.62f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.54f), Offset(w * 0.70f, h * 0.62f), sw, StrokeCap.Round)
            }

            D2IconGlyph.ARCHIVE -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.18f), Size(w * 0.68f, h * 0.66f), CornerRadius(3.5.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.16f, h * 0.38f), Offset(w * 0.84f, h * 0.38f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.42f, h * 0.54f), Offset(w * 0.58f, h * 0.54f), sw, StrokeCap.Round)
            }

            D2IconGlyph.APK_PACKAGE -> {
                val hex = Path().apply {
                    moveTo(w * 0.50f, h * 0.12f)
                    lineTo(w * 0.84f, h * 0.30f)
                    lineTo(w * 0.84f, h * 0.70f)
                    lineTo(w * 0.50f, h * 0.88f)
                    lineTo(w * 0.16f, h * 0.70f)
                    lineTo(w * 0.16f, h * 0.30f)
                    close()
                }
                drawPath(hex, tint, style = stroke)
                drawLine(tint, Offset(w * 0.16f, h * 0.30f), Offset(w * 0.50f, h * 0.50f), sw * 0.9f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.84f, h * 0.30f), Offset(w * 0.50f, h * 0.50f), sw * 0.9f, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.50f), Offset(w * 0.50f, h * 0.88f), sw * 0.9f, StrokeCap.Round)
            }

            D2IconGlyph.FILE_GENERIC -> {
                val sheet = Path().apply {
                    moveTo(w * 0.24f, h * 0.12f)
                    lineTo(w * 0.58f, h * 0.12f)
                    lineTo(w * 0.76f, h * 0.30f)
                    lineTo(w * 0.76f, h * 0.88f)
                    lineTo(w * 0.24f, h * 0.88f)
                    close()
                }
                drawPath(sheet, tint, style = stroke)
                drawLine(tint, Offset(w * 0.58f, h * 0.12f), Offset(w * 0.58f, h * 0.30f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.58f, h * 0.30f), Offset(w * 0.76f, h * 0.30f), sw, StrokeCap.Round)
            }

            D2IconGlyph.DOWNLOAD -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.16f), Offset(w * 0.50f, h * 0.64f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.32f, h * 0.48f), Offset(w * 0.50f, h * 0.66f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.68f, h * 0.48f), Offset(w * 0.50f, h * 0.66f), sw, StrokeCap.Round)
                val tray = Path().apply {
                    moveTo(w * 0.16f, h * 0.68f)
                    lineTo(w * 0.16f, h * 0.82f)
                    lineTo(w * 0.84f, h * 0.82f)
                    lineTo(w * 0.84f, h * 0.68f)
                }
                drawPath(tray, tint, style = stroke)
            }

            D2IconGlyph.UPLOAD -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.66f), Offset(w * 0.50f, h * 0.18f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.32f, h * 0.34f), Offset(w * 0.50f, h * 0.16f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.68f, h * 0.34f), Offset(w * 0.50f, h * 0.16f), sw, StrokeCap.Round)
                val tray = Path().apply {
                    moveTo(w * 0.16f, h * 0.68f)
                    lineTo(w * 0.16f, h * 0.82f)
                    lineTo(w * 0.84f, h * 0.82f)
                    lineTo(w * 0.84f, h * 0.68f)
                }
                drawPath(tray, tint, style = stroke)
            }

            D2IconGlyph.VAULT_SHIELD -> {
                val shield = Path().apply {
                    moveTo(w * 0.50f, h * 0.12f)
                    lineTo(w * 0.82f, h * 0.24f)
                    lineTo(w * 0.82f, h * 0.52f)
                    cubicTo(w * 0.82f, h * 0.72f, w * 0.66f, h * 0.84f, w * 0.50f, h * 0.90f)
                    cubicTo(w * 0.34f, h * 0.84f, w * 0.18f, h * 0.72f, w * 0.18f, h * 0.52f)
                    lineTo(w * 0.18f, h * 0.24f)
                    close()
                }
                drawPath(shield, tint, style = stroke)
                drawCircle(tint, radius = w * 0.09f, center = Offset(w * 0.50f, h * 0.46f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.55f), Offset(w * 0.50f, h * 0.68f), sw, StrokeCap.Round)
            }

            D2IconGlyph.SMARTPHONE -> {
                drawRoundRect(tint, Offset(w * 0.24f, h * 0.10f), Size(w * 0.52f, h * 0.80f), CornerRadius(4.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.42f, h * 0.78f), Offset(w * 0.58f, h * 0.78f), sw, StrokeCap.Round)
            }

            D2IconGlyph.CLOUD_LOCK -> {
                val cloud = Path().apply {
                    moveTo(w * 0.26f, h * 0.74f)
                    lineTo(w * 0.76f, h * 0.74f)
                    cubicTo(w * 0.88f, h * 0.74f, w * 0.88f, h * 0.50f, w * 0.74f, h * 0.48f)
                    cubicTo(w * 0.70f, h * 0.24f, w * 0.38f, h * 0.22f, w * 0.32f, h * 0.44f)
                    cubicTo(w * 0.14f, h * 0.46f, w * 0.12f, h * 0.74f, w * 0.26f, h * 0.74f)
                    close()
                }
                drawPath(cloud, tint, style = stroke)
            }

            D2IconGlyph.LOCK -> {
                drawRoundRect(tint, Offset(w * 0.22f, h * 0.46f), Size(w * 0.56f, h * 0.40f), CornerRadius(3.dp.toPx()), style = stroke)
                val arc = Path().apply {
                    moveTo(w * 0.34f, h * 0.46f)
                    lineTo(w * 0.34f, h * 0.30f)
                    cubicTo(w * 0.34f, h * 0.14f, w * 0.66f, h * 0.14f, w * 0.66f, h * 0.30f)
                    lineTo(w * 0.66f, h * 0.46f)
                }
                drawPath(arc, tint, style = stroke)
            }

            D2IconGlyph.REFRESH -> {
                drawArc(tint, startAngle = -60f, sweepAngle = 290f, useCenter = false, topLeft = Offset(w * 0.18f, h * 0.18f), size = Size(w * 0.64f, h * 0.64f), style = stroke)
                drawLine(tint, Offset(w * 0.76f, h * 0.18f), Offset(w * 0.78f, h * 0.38f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.58f, h * 0.36f), Offset(w * 0.78f, h * 0.38f), sw, StrokeCap.Round)
            }

            D2IconGlyph.EYE -> {
                val eye = Path().apply {
                    moveTo(w * 0.12f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.18f, w * 0.88f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.82f, w * 0.12f, h * 0.50f)
                }
                drawPath(eye, tint, style = stroke)
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
            }

            D2IconGlyph.EYE_OFF -> {
                val eye = Path().apply {
                    moveTo(w * 0.12f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.18f, w * 0.88f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.82f, w * 0.12f, h * 0.50f)
                }
                drawPath(eye, tint, style = stroke)
                drawLine(tint, Offset(w * 0.18f, h * 0.82f), Offset(w * 0.82f, h * 0.18f), sw, StrokeCap.Round)
            }

            D2IconGlyph.SEARCH -> {
                drawCircle(tint, radius = w * 0.30f, center = Offset(w * 0.44f, h * 0.44f), style = stroke)
                drawLine(tint, Offset(w * 0.66f, h * 0.66f), Offset(w * 0.86f, h * 0.86f), sw, StrokeCap.Round)
            }

            D2IconGlyph.TRASH -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.26f), Offset(w * 0.82f, h * 0.26f), sw, StrokeCap.Round)
                drawRoundRect(tint, Offset(w * 0.26f, h * 0.26f), Size(w * 0.48f, h * 0.58f), CornerRadius(2.5.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.38f, h * 0.14f), Offset(w * 0.62f, h * 0.14f), sw, StrokeCap.Round)
            }

            D2IconGlyph.EXTERNAL_OPEN -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.26f), Size(w * 0.58f, h * 0.58f), CornerRadius(3.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.48f, h * 0.52f), Offset(w * 0.84f, h * 0.16f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.60f, h * 0.16f), Offset(w * 0.84f, h * 0.16f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.84f, h * 0.16f), Offset(w * 0.84f, h * 0.40f), sw, StrokeCap.Round)
            }

            D2IconGlyph.ARROW_LEFT -> {
                drawLine(tint, Offset(w * 0.80f, h * 0.50f), Offset(w * 0.20f, h * 0.50f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.26f), Offset(w * 0.20f, h * 0.50f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.74f), Offset(w * 0.20f, h * 0.50f), sw, StrokeCap.Round)
            }

            D2IconGlyph.CHEVRON_RIGHT -> {
                drawLine(tint, Offset(w * 0.38f, h * 0.24f), Offset(w * 0.66f, h * 0.50f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.66f, h * 0.50f), Offset(w * 0.38f, h * 0.76f), sw, StrokeCap.Round)
            }
        }
    }
}
