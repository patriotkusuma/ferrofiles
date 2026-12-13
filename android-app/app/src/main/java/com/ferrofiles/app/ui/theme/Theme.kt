package com.ferrofiles.app.ui.theme

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

enum class FerroThemeMode(
    val storageKey: String,
    val displayName: String,
    val subtitle: String,
    val isDark: Boolean
) {
    MOLTEN_GLASS(
        storageKey = "molten_glass",
        displayName = "Molten Glass",
        subtitle = "Frosted glassmorphism & ambient glow",
        isDark = true
    ),
    OBSIDIAN_DARK(
        storageKey = "obsidian_dark",
        displayName = "Obsidian Dark",
        subtitle = "AMOLED Pro deep slate & molten rust",
        isDark = true
    ),
    NORDIC_LIGHT(
        storageKey = "nordic_light",
        displayName = "Nordic Light",
        subtitle = "Clean minimal paper & crisp shadows",
        isDark = false
    ),
    CYBER_NEON(
        storageKey = "cyber_neon",
        displayName = "Cyber Neon",
        subtitle = "Electric cyan & ultraviolet glow",
        isDark = true
    );

    companion object {
        fun fromKey(key: String?): FerroThemeMode =
            entries.firstOrNull { it.storageKey == key } ?: MOLTEN_GLASS
    }
}

@Immutable
data class FerroThemeTokens(
    val mode: FerroThemeMode,
    val isGlass: Boolean,
    val cardSurface: Color,
    val cardSurfaceSelected: Color,
    val cardBorder: Color,
    val cardBorderSelected: Color,
    val floatingBarSurface: Color,
    val floatingBarBorder: Color,
    val pillFieldSurface: Color,
    val dialogSurface: Color,
    val primaryGlow: Color,
    val secondaryGlow: Color,
    val previewBg: Color,
    val previewCard: Color,
    val previewPrimary: Color,
    val previewSecondary: Color
)

val LocalFerroTheme = staticCompositionLocalOf {
    themeTokensFor(FerroThemeMode.MOLTEN_GLASS)
}

object ThemePreferences {
    private const val PREFS_NAME = "ferrofiles_prefs"
    private const val KEY_THEME_MODE = "theme_mode"

    fun load(context: Context): FerroThemeMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return FerroThemeMode.fromKey(prefs.getString(KEY_THEME_MODE, null))
    }

    fun save(context: Context, mode: FerroThemeMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, mode.storageKey)
            .apply()
    }
}

private val MoltenGlassColorScheme = darkColorScheme(
    primary = MoltenOrange,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF4F2112),
    onPrimaryContainer = Color(0xFFFFE5DA),
    secondary = SteelBlueGlow,
    onSecondary = Color(0xFF04263B),
    secondaryContainer = Color(0xFF13334A),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFFA78BFA),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF2E1A5B),
    onTertiaryContainer = Color(0xFFEDE9FE),
    background = GlassBgTop,
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF151C2E),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF1F283D),
    onSurfaceVariant = Color(0xFFCBD5E1),
    surfaceContainerLowest = Color(0xFF0B0E17),
    surfaceContainerLow = Color(0xFF121827),
    surfaceContainer = Color(0xFF161E31),
    surfaceContainerHigh = Color(0xFF1D273E),
    surfaceContainerHighest = Color(0xFF24304B),
    outline = Color(0xFF475569),
    outlineVariant = Color.White.copy(alpha = 0.20f),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A)
)

private val ObsidianDarkColorScheme = darkColorScheme(
    primary = MoltenOrange,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF4A1D0D),
    onPrimaryContainer = Color(0xFFFFE5DA),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF042F2E),
    secondaryContainer = Color(0xFF1A2536),
    onSecondaryContainer = Color(0xFFE2E8F0),
    tertiary = Color(0xFFA5B4FC),
    onTertiary = Color(0xFF1E1B4B),
    tertiaryContainer = Color(0xFF1E293B),
    onTertiaryContainer = Color(0xFFE2E8F0),
    background = ObsidianBg,
    onBackground = Color(0xFFF8FAFC),
    surface = ObsidianCard,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF1C2434),
    onSurfaceVariant = Color(0xFFCBD5E1),
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = Color(0xFF10151F),
    surfaceContainer = ObsidianCard,
    surfaceContainerHigh = Color(0xFF1A2130),
    surfaceContainerHighest = Color(0xFF222B3D),
    outline = Color(0xFF475569),
    outlineVariant = ObsidianBorder,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A)
)

private val NordicLightColorScheme = lightColorScheme(
    primary = NordicAccent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE4D9),
    onPrimaryContainer = Color(0xFF431407),
    secondary = TealAccent,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0F172A),
    tertiary = IndigoAccent,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE9FE),
    onTertiaryContainer = Color(0xFF1E1B4B),
    background = NordicBg,
    onBackground = Color(0xFF0F172A),
    surface = NordicCard,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE9EFF6),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF1F5F9),
    surfaceContainerHigh = Color(0xFFE2E8F0),
    surfaceContainerHighest = Color(0xFFCBD5E1),
    outline = Color(0xFF94A3B8),
    outlineVariant = NordicBorder,
    error = Color(0xFFDC2626),
    onError = Color.White
)

private val CyberNeonColorScheme = darkColorScheme(
    primary = CyberCyan,
    onPrimary = Color(0xFF03171F),
    primaryContainer = Color(0xFF0E3446),
    onPrimaryContainer = Color(0xFFCFFAFE),
    secondary = CyberViolet,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF341A5E),
    onSecondaryContainer = Color(0xFFF3E8FF),
    tertiary = Color(0xFFF472B6),
    onTertiary = Color(0xFF4A0426),
    tertiaryContainer = Color(0xFF3B0764),
    onTertiaryContainer = Color(0xFFFCE7F3),
    background = CyberBg,
    onBackground = Color(0xFFF8FAFC),
    surface = CyberCard,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF19203A),
    onSurfaceVariant = Color(0xFFCBD5E1),
    surfaceContainerLowest = CyberBg,
    surfaceContainerLow = Color(0xFF0D1222),
    surfaceContainer = CyberCard,
    surfaceContainerHigh = Color(0xFF18203B),
    surfaceContainerHighest = Color(0xFF212C4E),
    outline = Color(0xFF475569),
    outlineVariant = CyberBorder,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A)
)

fun colorSchemeFor(mode: FerroThemeMode): ColorScheme = when (mode) {
    FerroThemeMode.MOLTEN_GLASS -> MoltenGlassColorScheme
    FerroThemeMode.OBSIDIAN_DARK -> ObsidianDarkColorScheme
    FerroThemeMode.NORDIC_LIGHT -> NordicLightColorScheme
    FerroThemeMode.CYBER_NEON -> CyberNeonColorScheme
}

fun themeTokensFor(mode: FerroThemeMode): FerroThemeTokens = when (mode) {
    FerroThemeMode.MOLTEN_GLASS -> FerroThemeTokens(
        mode = mode,
        isGlass = true,
        cardSurface = Color.White.copy(alpha = 0.13f),
        cardSurfaceSelected = MoltenOrange.copy(alpha = 0.24f),
        cardBorder = Color.White.copy(alpha = 0.20f),
        cardBorderSelected = MoltenOrange.copy(alpha = 0.75f),
        floatingBarSurface = Color(0xFF131A2B).copy(alpha = 0.88f),
        floatingBarBorder = Color.White.copy(alpha = 0.22f),
        pillFieldSurface = Color.White.copy(alpha = 0.14f),
        dialogSurface = Color(0xFF161E31),
        primaryGlow = MoltenOrange,
        secondaryGlow = SteelBlueGlow,
        previewBg = GlassBgTop,
        previewCard = Color(0xFF22293B),
        previewPrimary = MoltenOrange,
        previewSecondary = SteelBlueGlow
    )
    FerroThemeMode.OBSIDIAN_DARK -> FerroThemeTokens(
        mode = mode,
        isGlass = false,
        cardSurface = ObsidianCard,
        cardSurfaceSelected = MoltenOrange.copy(alpha = 0.20f),
        cardBorder = ObsidianBorder,
        cardBorderSelected = MoltenOrange.copy(alpha = 0.75f),
        floatingBarSurface = Color(0xFF151B27),
        floatingBarBorder = ObsidianBorder,
        pillFieldSurface = ObsidianCard,
        dialogSurface = ObsidianCard,
        primaryGlow = MoltenOrange,
        secondaryGlow = Color(0xFF5EEAD4),
        previewBg = ObsidianBg,
        previewCard = ObsidianCard,
        previewPrimary = MoltenOrange,
        previewSecondary = Color(0xFF5EEAD4)
    )
    FerroThemeMode.NORDIC_LIGHT -> FerroThemeTokens(
        mode = mode,
        isGlass = false,
        cardSurface = NordicCard,
        cardSurfaceSelected = NordicAccent.copy(alpha = 0.12f),
        cardBorder = NordicBorder,
        cardBorderSelected = NordicAccent.copy(alpha = 0.65f),
        floatingBarSurface = Color(0xFFFFFFFF).copy(alpha = 0.96f),
        floatingBarBorder = NordicBorder,
        pillFieldSurface = NordicCard,
        dialogSurface = NordicCard,
        primaryGlow = NordicAccent,
        secondaryGlow = TealAccent,
        previewBg = NordicBg,
        previewCard = NordicCard,
        previewPrimary = NordicAccent,
        previewSecondary = TealAccent
    )
    FerroThemeMode.CYBER_NEON -> FerroThemeTokens(
        mode = mode,
        isGlass = false,
        cardSurface = CyberCard,
        cardSurfaceSelected = CyberCyan.copy(alpha = 0.18f),
        cardBorder = CyberBorder,
        cardBorderSelected = CyberCyan.copy(alpha = 0.80f),
        floatingBarSurface = Color(0xFF131930).copy(alpha = 0.96f),
        floatingBarBorder = CyberCyan.copy(alpha = 0.35f),
        pillFieldSurface = CyberCard,
        dialogSurface = CyberCard,
        primaryGlow = CyberCyan,
        secondaryGlow = CyberViolet,
        previewBg = CyberBg,
        previewCard = CyberCard,
        previewPrimary = CyberCyan,
        previewSecondary = CyberViolet
    )
}

@Composable
fun FerroFilesTheme(
    themeMode: FerroThemeMode = FerroThemeMode.MOLTEN_GLASS,
    content: @Composable () -> Unit
) {
    val tokens = themeTokensFor(themeMode)
    val colorScheme = colorSchemeFor(themeMode)

    CompositionLocalProvider(
        LocalFerroTheme provides tokens,
        LocalContentColor provides colorScheme.onBackground
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FerroTypography,
            content = content
        )
    }
}

@Composable
fun FerroBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val tokens = LocalFerroTheme.current
    val bgModifier = when (tokens.mode) {
        FerroThemeMode.MOLTEN_GLASS -> modifier.background(
            Brush.verticalGradient(
                colors = listOf(GlassBgTop, GlassBgMid, GlassBgBottom)
            )
        )
        FerroThemeMode.CYBER_NEON -> modifier.background(
            Brush.verticalGradient(
                colors = listOf(CyberBg, Color(0xFF0D1224), CyberBg)
            )
        )
        else -> modifier.background(MaterialTheme.colorScheme.background)
    }

    Box(modifier = bgModifier.fillMaxSize()) {
        if (tokens.isGlass) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            MoltenOrange.copy(alpha = 0.28f),
                            MoltenOrange.copy(alpha = 0.08f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.15f, h * 0.12f),
                        radius = w * 0.72f
                    ),
                    center = Offset(w * 0.15f, h * 0.12f),
                    radius = w * 0.72f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            SteelBlueGlow.copy(alpha = 0.24f),
                            SteelBlueGlow.copy(alpha = 0.07f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.88f, h * 0.78f),
                        radius = w * 0.78f
                    ),
                    center = Offset(w * 0.88f, h * 0.78f),
                    radius = w * 0.78f
                )
            }
        } else if (tokens.mode == FerroThemeMode.CYBER_NEON) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(CyberViolet.copy(alpha = 0.18f), Color.Transparent),
                        center = Offset(w * 0.85f, h * 0.10f),
                        radius = w * 0.60f
                    ),
                    center = Offset(w * 0.85f, h * 0.10f),
                    radius = w * 0.60f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(CyberCyan.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(w * 0.12f, h * 0.85f),
                        radius = w * 0.55f
                    ),
                    center = Offset(w * 0.12f, h * 0.85f),
                    radius = w * 0.55f
                )
            }
        }
        content()
    }
}
