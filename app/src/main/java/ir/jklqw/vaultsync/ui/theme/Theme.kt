package ir.jklqw.vaultsync.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object OneUiColors {
    val OledBlack = Color(0xFF000000)
    val CardSurface = Color(0xFF171719)
    val CardElevated = Color(0xFF202024)
    val IslandSurface = Color(0xFF232327)
    val IslandActivePill = Color(0xFF424248)
    val IslandBorder = Color(0xFF323238)
    val Hairline = Color(0xFF28282D)
    val TextPrimary = Color(0xFFF5F5F7)
    val TextSecondary = Color(0xFF98989F)
    val CallOutgoingGreen = Color(0xFF34C759)
    val CallMissedRed = Color(0xFFFF453A)
    val CallIncomingGray = Color(0xFF9E9EA6)
    val SimBlue = Color(0xFF3B82F6)
    val AiAccent = Color(0xFFA855F7)
    val AiBubbleBg = Color(0xFF221A30)
    val OutgoingBubbleBg = Color(0xFF2B4C7E)
    val IncomingBubbleBg = Color(0xFF1E1E22)
}

private val OledDarkColorScheme = darkColorScheme(
    primary = Color(0xFF6366F1),
    onPrimary = Color.White,
    secondary = OneUiColors.AiAccent,
    tertiary = OneUiColors.CallOutgoingGreen,
    background = OneUiColors.OledBlack,
    surface = OneUiColors.CardSurface,
    surfaceVariant = OneUiColors.CardElevated,
    onBackground = OneUiColors.TextPrimary,
    onSurface = OneUiColors.TextPrimary,
    onSurfaceVariant = OneUiColors.TextSecondary,
    error = OneUiColors.CallMissedRed
)

@Composable
fun VaultSyncTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OledDarkColorScheme,
        content = content
    )
}
