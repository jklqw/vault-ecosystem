package ir.jklqw.vaultsync.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

enum class VaultThemeMode(val label: String) {
    AMOLED("AMOLED"),
    DARK("Dark"),
    LIGHT("Light"),
    WALLPAPER("Wallpaper");

    companion object {
        fun fromStored(raw: String?): VaultThemeMode =
            runCatching { valueOf(raw ?: "AMOLED") }.getOrDefault(AMOLED)
    }
}

enum class VaultAccentPreset(
    val label: String,
    val primaryHex: Long,
    val secondaryHex: Long
) {
    DYNAMIC_WALLPAPER("Dynamic", 0xFF6366F1L, 0xFFA855F7L),
    INDIGO_NEBULA("Indigo", 0xFF6366F1L, 0xFFA855F7L),
    EMERALD_VAULT("Emerald", 0xFF10B981L, 0xFF34D399L),
    AMBER_CYBER("Amber", 0xFFF59E0BL, 0xFFFB7185L),
    CRIMSON_PULSE("Crimson", 0xFFEF4444L, 0xFFF97316L),
    ARCTIC_CYAN("Arctic", 0xFF06B6D4L, 0xFF3B82F6L);

    companion object {
        fun fromStored(raw: String?): VaultAccentPreset =
            runCatching { valueOf(raw ?: "INDIGO_NEBULA") }.getOrDefault(INDIGO_NEBULA)
    }
}

@Immutable
data class VaultPalette(
    val background: Color,
    val cardSurface: Color,
    val cardElevated: Color,
    val islandSurface: Color,
    val islandActivePill: Color,
    val islandBorder: Color,
    val hairline: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accentPrimary: Color = Color(0xFF6366F1),
    val accentSecondary: Color = Color(0xFFA855F7)
)

private val AmoledPalette = VaultPalette(
    background = Color(0xFF000000),
    cardSurface = Color(0xFF171719),
    cardElevated = Color(0xFF202024),
    islandSurface = Color(0xFF232327),
    islandActivePill = Color(0xFF424248),
    islandBorder = Color(0xFF323238),
    hairline = Color(0xFF28282D),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFF98989F)
)

private val DarkSlatePalette = VaultPalette(
    background = Color(0xFF0F1117),
    cardSurface = Color(0xFF1A1D26),
    cardElevated = Color(0xFF242834),
    islandSurface = Color(0xFF222632),
    islandActivePill = Color(0xFF3B4258),
    islandBorder = Color(0xFF33394B),
    hairline = Color(0xFF2B3040),
    textPrimary = Color(0xFFF3F4F8),
    textSecondary = Color(0xFF9CA3B5)
)

private val LightPalette = VaultPalette(
    background = Color(0xFFF5F6FA),
    cardSurface = Color(0xFFFFFFFF),
    cardElevated = Color(0xFFECEEF5),
    islandSurface = Color(0xFFFFFFFF),
    islandActivePill = Color(0xFFE0E4F5),
    islandBorder = Color(0xFFD5DAE8),
    hairline = Color(0xFFE2E6F0),
    textPrimary = Color(0xFF11131A),
    textSecondary = Color(0xFF5A6072)
)

private val WallpaperGlassPalette = VaultPalette(
    background = Color(0x66000000),
    cardSurface = Color(0xCC14151B),
    cardElevated = Color(0xDD1F222C),
    islandSurface = Color(0xE01A1C24),
    islandActivePill = Color(0xFF3D4258),
    islandBorder = Color(0x55FFFFFF),
    hairline = Color(0x33FFFFFF),
    textPrimary = Color(0xFFF7F8FC),
    textSecondary = Color(0xFFB5BAC9)
)

val LocalVaultPalette = staticCompositionLocalOf { AmoledPalette }

/**
 * Dynamic One UI 7 + Material You color tokens reflecting active `VaultThemeMode` & `VaultAccentPreset`.
 */
object OneUiColors {
    @Volatile
    private var current: VaultPalette = AmoledPalette

    internal fun apply(palette: VaultPalette) {
        current = palette
    }

    val OledBlack: Color get() = current.background
    val CardSurface: Color get() = current.cardSurface
    val CardElevated: Color get() = current.cardElevated
    val IslandSurface: Color get() = current.islandSurface
    val IslandActivePill: Color get() = current.islandActivePill
    val IslandBorder: Color get() = current.islandBorder
    val Hairline: Color get() = current.hairline
    val TextPrimary: Color get() = current.textPrimary
    val TextSecondary: Color get() = current.textSecondary
    val AccentPrimary: Color get() = current.accentPrimary
    val AccentSecondary: Color get() = current.accentSecondary

    fun glassBorderBrush(): Brush = Brush.linearGradient(
        colors = listOf(
            current.accentPrimary.copy(alpha = 0.55f),
            current.islandBorder,
            current.accentSecondary.copy(alpha = 0.40f)
        )
    )

    val CallOutgoingGreen = Color(0xFF34C759)
    val CallMissedRed = Color(0xFFFF453A)
    val CallIncomingGray = Color(0xFF9E9EA6)
    val SimBlue = Color(0xFF3B82F6)
    val AiAccent = Color(0xFFA855F7)
    val AiBubbleBg = Color(0xFF221A30)
    val OutgoingBubbleBg = Color(0xFF2B4C7E)
    val IncomingBubbleBg = Color(0xFF1E1E22)
}

@Composable
fun VaultSyncTheme(
    themeMode: VaultThemeMode = VaultThemeMode.AMOLED,
    accentPreset: VaultAccentPreset = VaultAccentPreset.INDIGO_NEBULA,
    wallpaperScrimAlpha: Float = 0.42f,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val isLight = themeMode == VaultThemeMode.LIGHT
    val scrim = wallpaperScrimAlpha.coerceIn(0.15f, 0.88f)

    val dynamicScheme = if (accentPreset == VaultAccentPreset.DYNAMIC_WALLPAPER && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (isLight) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context)
    } else null

    val resolvedPrimary = dynamicScheme?.primary ?: Color(accentPreset.primaryHex)
    val resolvedSecondary = dynamicScheme?.tertiary ?: Color(accentPreset.secondaryHex)

    val basePalette = when (themeMode) {
        VaultThemeMode.AMOLED -> AmoledPalette
        VaultThemeMode.DARK -> DarkSlatePalette
        VaultThemeMode.LIGHT -> LightPalette
        VaultThemeMode.WALLPAPER -> WallpaperGlassPalette.copy(
            background = Color.Black.copy(alpha = scrim),
            cardSurface = Color(0xFF14151B).copy(alpha = (scrim + 0.34f).coerceIn(0.55f, 0.94f)),
            cardElevated = Color(0xFF1F222C).copy(alpha = (scrim + 0.42f).coerceIn(0.62f, 0.96f))
        )
    }
    val palette = basePalette.copy(
        accentPrimary = resolvedPrimary,
        accentSecondary = resolvedSecondary
    )
    OneUiColors.apply(palette)

    val colorScheme = if (isLight) {
        lightColorScheme(
            primary = resolvedPrimary,
            onPrimary = Color.White,
            secondary = resolvedSecondary,
            tertiary = OneUiColors.CallOutgoingGreen,
            background = palette.background,
            surface = palette.cardSurface,
            surfaceVariant = palette.cardElevated,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            error = OneUiColors.CallMissedRed
        )
    } else {
        darkColorScheme(
            primary = resolvedPrimary,
            onPrimary = Color.White,
            secondary = resolvedSecondary,
            tertiary = OneUiColors.CallOutgoingGreen,
            background = palette.background,
            surface = palette.cardSurface,
            surfaceVariant = palette.cardElevated,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            onSurfaceVariant = palette.textSecondary,
            error = OneUiColors.CallMissedRed
        )
    }

    CompositionLocalProvider(LocalVaultPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
