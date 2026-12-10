package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class AxionSemanticColors(
    val success: Color,
    val warning: Color,
    val accentCyan: Color,
    val accentViolet: Color,
    val cardBorder: Color,
    val heroScrimStart: Color,
    val heroScrimEnd: Color
)

val LocalAxionColors = staticCompositionLocalOf {
    AxionSemanticColors(
        success = StatusSuccessDark,
        warning = StatusWarningDark,
        accentCyan = NeonCyan,
        accentViolet = ElectricViolet,
        cardBorder = OutlineDark,
        heroScrimStart = Color(0x33090A12),
        heroScrimEnd = Color(0xF0090A12)
    )
}

private val AxionDarkColorScheme = darkColorScheme(
    primary = ElectricViolet,
    onPrimary = Color.White,
    primaryContainer = DeepVioletContainer,
    onPrimaryContainer = LuminousViolet,
    secondary = NeonCyan,
    onSecondary = ObsidianBg,
    secondaryContainer = DeepCyanContainer,
    onSecondaryContainer = NeonCyan,
    tertiary = OrchidAccent,
    onTertiary = ObsidianBg,
    background = ObsidianBg,
    onBackground = InkPrimaryDark,
    surface = MidnightSurface,
    onSurface = InkPrimaryDark,
    surfaceVariant = ElevatedCardDark,
    onSurfaceVariant = InkSecondaryDark,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = MidnightSurface,
    surfaceContainer = ElevatedCardDark,
    surfaceContainerHigh = ElevatedCardHighDark,
    surfaceContainerHighest = OutlineDark,
    outline = OutlineDark,
    outlineVariant = OutlineSubtleDark,
    error = StatusErrorDark,
    onError = ObsidianBg
)

private val AxionLightColorScheme = lightColorScheme(
    primary = RoyalViolet,
    onPrimary = Color.White,
    primaryContainer = RoyalVioletContainer,
    onPrimaryContainer = RoyalViolet,
    secondary = OceanBlue,
    onSecondary = Color.White,
    secondaryContainer = OceanBlueContainer,
    onSecondaryContainer = OceanBlue,
    tertiary = ElectricViolet,
    onTertiary = Color.White,
    background = CloudBg,
    onBackground = InkPrimaryLight,
    surface = PureSurface,
    onSurface = InkPrimaryLight,
    surfaceVariant = SoftCardLight,
    onSurfaceVariant = InkSecondaryLight,
    surfaceContainerLowest = PureSurface,
    surfaceContainerLow = CloudBg,
    surfaceContainer = SoftCardLight,
    surfaceContainerHigh = SoftCardHighLight,
    surfaceContainerHighest = OutlineLight,
    outline = OutlineLight,
    outlineVariant = SoftCardHighLight,
    error = StatusErrorLight,
    onError = Color.White
)

private val AxionShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AxionAnimeTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) AxionDarkColorScheme else AxionLightColorScheme
    val semanticColors = if (darkTheme) {
        AxionSemanticColors(
            success = StatusSuccessDark,
            warning = StatusWarningDark,
            accentCyan = NeonCyan,
            accentViolet = ElectricViolet,
            cardBorder = OutlineDark,
            heroScrimStart = Color(0x40090A12),
            heroScrimEnd = Color(0xF5090A12)
        )
    } else {
        AxionSemanticColors(
            success = StatusSuccessLight,
            warning = StatusWarningLight,
            accentCyan = OceanBlue,
            accentViolet = RoyalViolet,
            cardBorder = OutlineLight,
            heroScrimStart = Color(0x45121426),
            heroScrimEnd = Color(0xEB121426)
        )
    }

    CompositionLocalProvider(LocalAxionColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AxionTypography,
            shapes = AxionShapes,
            content = content
        )
    }
}
