package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val EstirahaDarkColorScheme = darkColorScheme(
    primary = CinemaAmber,
    onPrimary = OnCinemaAmber,
    primaryContainer = AmberContainer,
    onPrimaryContainer = OnAmberContainer,
    secondary = VaultTeal,
    onSecondary = OnVaultTeal,
    secondaryContainer = TealContainer,
    onSecondaryContainer = OnTealContainer,
    tertiary = CoolIce,
    onTertiary = OnCoolIce,
    tertiaryContainer = IceContainer,
    onTertiaryContainer = OnIceContainer,
    background = ObsidianBackground,
    onBackground = TextPrimary,
    surface = SlateSurface,
    onSurface = TextPrimary,
    surfaceVariant = GraphiteCard,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBackground,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = GraphiteCard,
    surfaceContainerHigh = ElevatedGraphite,
    surfaceContainerHighest = ElevatedGraphite,
    outline = SubtleBorder,
    outlineVariant = SubtleBorder.copy(alpha = 0.55f),
    error = ErrorCrimson,
    onError = OnErrorCrimson,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

@Composable
fun EstirahaTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = EstirahaDarkColorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
