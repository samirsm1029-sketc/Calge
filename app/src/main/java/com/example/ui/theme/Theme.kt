package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// Light-only color scheme: dark mode is explicitly excluded by product requirements.
private val CalculatorLightColorScheme = lightColorScheme(
    primary = CobaltPrimary,
    onPrimary = PureWhite,
    primaryContainer = CobaltContainer,
    onPrimaryContainer = OnCobaltContainer,
    secondary = InkSecondary,
    onSecondary = PureWhite,
    secondaryContainer = OperatorKeySurface,
    onSecondaryContainer = CobaltPrimary,
    tertiary = CobaltPressed,
    onTertiary = PureWhite,
    background = PureWhite,
    onBackground = InkPrimary,
    surface = PureWhite,
    onSurface = InkPrimary,
    surfaceVariant = CoolMistSurface,
    onSurfaceVariant = InkSecondary,
    surfaceContainerLowest = PureWhite,
    surfaceContainerLow = SoftAlabaster,
    surfaceContainer = CoolMistSurface,
    surfaceContainerHigh = ElevatedKeySurface,
    outline = HairlineBorder,
    outlineVariant = SubtleDivider,
    error = ErrorRed,
    onError = PureWhite,
    errorContainer = ErrorContainer,
    onErrorContainer = ErrorRed,
)

val CalculatorShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun CalculatorTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = CalculatorLightColorScheme,
        typography = CalculatorTypography,
        shapes = CalculatorShapes,
        content = content,
    )
}
