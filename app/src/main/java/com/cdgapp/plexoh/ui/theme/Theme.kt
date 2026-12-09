package com.cdgapp.plexoh.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.cdgapp.plexoh.domain.model.ThemeAccentOption

private object PlexohBaseColors {
    val Background = Color(0xFF0D131A)
    val SurfaceCard = Color(0xFF16202A)
    val SurfaceElevated = Color(0xFF1D2A37)
    val BorderSubtle = Color(0xFF253545)
    val ElectricCyan = Color(0xFF00E5FF)
    val ElectricCyanContainer = Color(0x2600E5FF)
    val OnCyan = Color(0xFF001F26)
    val TextPrimary = Color(0xFFF1F6FA)
    val TextSecondary = Color(0xFF8FA3B8)
    val Success = Color(0xFF00E676)
    val Warning = Color(0xFFFFB300)
    val Error = Color(0xFFFF5252)
    val CyberViolet = Color(0xFFBB86FC)
    val CyberVioletContainer = Color(0x26BB86FC)
}

@Immutable
data class PlexohColorPalette(
    val background: Color = PlexohBaseColors.Background,
    val surfaceCard: Color = PlexohBaseColors.SurfaceCard,
    val surfaceElevated: Color = PlexohBaseColors.SurfaceElevated,
    val borderSubtle: Color = PlexohBaseColors.BorderSubtle,
    val accent: Color = PlexohBaseColors.ElectricCyan,
    val accentContainer: Color = PlexohBaseColors.ElectricCyanContainer,
    val onAccent: Color = PlexohBaseColors.OnCyan,
    val textPrimary: Color = PlexohBaseColors.TextPrimary,
    val textSecondary: Color = PlexohBaseColors.TextSecondary,
    val success: Color = PlexohBaseColors.Success,
    val warning: Color = PlexohBaseColors.Warning,
    val error: Color = PlexohBaseColors.Error,
    val cyberViolet: Color = PlexohBaseColors.CyberViolet,
    val cyberVioletContainer: Color = PlexohBaseColors.CyberVioletContainer
)

private fun paletteForAccent(accent: ThemeAccentOption): PlexohColorPalette {
    val accentColor = Color(accent.colorHex)
    val onAccent = if (accentColor.luminance() > 0.35f) Color(0xFF08141A) else Color(0xFFF8FBFF)
    
    // Generar tintes basados en el acento para fondos y superficies
    val tintBg = when (accent) {
        ThemeAccentOption.CYAN -> Color(0xFF0D131A)
        ThemeAccentOption.EMERALD -> Color(0xFF0B1410)
        ThemeAccentOption.AMBER -> Color(0xFF15120B)
        ThemeAccentOption.VIOLET -> Color(0xFF120E19)
        ThemeAccentOption.ROSE -> Color(0xFF1A0D15)
        ThemeAccentOption.LIME -> Color(0xFF0D1A0D)
        ThemeAccentOption.SUNSET -> Color(0xFF1A150D)
        ThemeAccentOption.SLATE -> Color(0xFF121212)
        ThemeAccentOption.ELECTRIC_VIOLET -> Color(0xFF120D1A)
    }
    
    val tintCard = when (accent) {
        ThemeAccentOption.CYAN -> Color(0xFF16202A)
        ThemeAccentOption.EMERALD -> Color(0xFF12211B)
        ThemeAccentOption.AMBER -> Color(0xFF211C12)
        ThemeAccentOption.VIOLET -> Color(0xFF1D1728)
        ThemeAccentOption.ROSE -> Color(0xFF261420)
        ThemeAccentOption.LIME -> Color(0xFF182618)
        ThemeAccentOption.SUNSET -> Color(0xFF261E14)
        ThemeAccentOption.SLATE -> Color(0xFF1E1E1E)
        ThemeAccentOption.ELECTRIC_VIOLET -> Color(0xFF1D172D)
    }
    
    val tintElevated = when (accent) {
        ThemeAccentOption.CYAN -> Color(0xFF1D2A37)
        ThemeAccentOption.EMERALD -> Color(0xFF192C24)
        ThemeAccentOption.AMBER -> Color(0xFF2C2518)
        ThemeAccentOption.VIOLET -> Color(0xFF261E35)
        ThemeAccentOption.ROSE -> Color(0xFF331B2A)
        ThemeAccentOption.LIME -> Color(0xFF223322)
        ThemeAccentOption.SUNSET -> Color(0xFF33281B)
        ThemeAccentOption.SLATE -> Color(0xFF2A2A2A)
        ThemeAccentOption.ELECTRIC_VIOLET -> Color(0xFF281E3E)
    }
    
    val tintBorder = when (accent) {
        ThemeAccentOption.CYAN -> Color(0xFF253545)
        ThemeAccentOption.EMERALD -> Color(0xFF223C31)
        ThemeAccentOption.AMBER -> Color(0xFF3E3422)
        ThemeAccentOption.VIOLET -> Color(0xFF362B4A)
        ThemeAccentOption.ROSE -> Color(0xFF45253A)
        ThemeAccentOption.LIME -> Color(0xFF2E452E)
        ThemeAccentOption.SUNSET -> Color(0xFF453625)
        ThemeAccentOption.SLATE -> Color(0xFF373737)
        ThemeAccentOption.ELECTRIC_VIOLET -> Color(0xFF382B55)
    }

    return PlexohColorPalette(
        background = tintBg,
        surfaceCard = tintCard,
        surfaceElevated = tintElevated,
        borderSubtle = tintBorder,
        accent = accentColor,
        accentContainer = accentColor.copy(alpha = 0.16f),
        onAccent = onAccent
    )
}

val LocalPlexohColors = compositionLocalOf { PlexohColorPalette() }

object PlexohColors {
    val Background: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.background
    val SurfaceCard: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.surfaceCard
    val SurfaceElevated: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.surfaceElevated
    val BorderSubtle: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.borderSubtle
    val ElectricCyan: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.accent
    val ElectricCyanContainer: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.accentContainer
    val OnCyan: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.onAccent
    val TextPrimary: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.textPrimary
    val TextSecondary: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.textSecondary
    val Success: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.success
    val Warning: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.warning
    val Error: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.error
    val CyberViolet: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.cyberViolet
    val CyberVioletContainer: Color
        @Composable @ReadOnlyComposable get() = LocalPlexohColors.current.cyberVioletContainer
}

private val PlexohTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        letterSpacing = (-0.3).sp,
        color = PlexohBaseColors.TextPrimary
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        color = PlexohBaseColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        color = PlexohBaseColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        color = PlexohBaseColors.TextSecondary
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        color = PlexohBaseColors.TextSecondary
    )
)

@Composable
fun PlexohTheme(
    accent: ThemeAccentOption = ThemeAccentOption.CYAN,
    content: @Composable () -> Unit
) {
    val palette = paletteForAccent(accent)
    val dynamicScheme = darkColorScheme(
        primary = palette.accent,
        onPrimary = palette.onAccent,
        primaryContainer = palette.accentContainer,
        onPrimaryContainer = palette.accent,
        secondary = palette.accent,
        onSecondary = palette.onAccent,
        background = palette.background,
        onBackground = palette.textPrimary,
        surface = palette.surfaceCard,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.surfaceElevated,
        onSurfaceVariant = palette.textSecondary,
        outline = palette.borderSubtle,
        error = palette.error,
        onError = Color.White
    )
    CompositionLocalProvider(LocalPlexohColors provides palette) {
        MaterialTheme(
            colorScheme = dynamicScheme,
            typography = PlexohTypography,
            content = content
        )
    }
}
