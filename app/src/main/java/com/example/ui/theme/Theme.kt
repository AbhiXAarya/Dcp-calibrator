package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DcpDarkColorScheme = darkColorScheme(
  primary = AmberPrimary,
  onPrimary = AmberOnPrimary,
  primaryContainer = AmberContainer,
  onPrimaryContainer = AmberPrimary,
  secondary = CyanAccent,
  onSecondary = ObsidianBg,
  secondaryContainer = CyanContainer,
  onSecondaryContainer = CyanAccent,
  tertiary = SuccessGreen,
  onTertiary = ObsidianBg,
  tertiaryContainer = SuccessContainer,
  onTertiaryContainer = SuccessGreen,
  background = ObsidianBg,
  onBackground = InkPrimary,
  surface = CarbonSurface,
  onSurface = InkPrimary,
  surfaceVariant = SlateContainer,
  onSurfaceVariant = InkSecondary,
  surfaceContainerLowest = ObsidianBg,
  surfaceContainerLow = CarbonSurface,
  surfaceContainer = SlateContainer,
  surfaceContainerHigh = SlateElevated,
  outline = HairlineOutline,
  outlineVariant = HairlineSubtle,
  error = ErrorCoral,
  onError = ObsidianBg,
  errorContainer = ErrorContainer,
  onErrorContainer = ErrorCoral,
)

private val DcpShapes = Shapes(
  extraSmall = RoundedCornerShape(4.dp),
  small = RoundedCornerShape(8.dp),
  medium = RoundedCornerShape(12.dp),
  large = RoundedCornerShape(16.dp),
  extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun DCPStudioTheme(
  content: @Composable () -> Unit,
) {
  MaterialTheme(
    colorScheme = DcpDarkColorScheme,
    typography = AppTypography,
    shapes = DcpShapes,
    content = content,
  )
}
