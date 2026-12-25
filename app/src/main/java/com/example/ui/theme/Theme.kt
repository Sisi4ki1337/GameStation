package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val GameStationDarkColorScheme = darkColorScheme(
  primary = ElectricCyan,
  onPrimary = OnElectricCyan,
  primaryContainer = ElectricCyanContainer,
  onPrimaryContainer = ElectricCyan,
  secondary = HostCoral,
  onSecondary = OnHostCoral,
  secondaryContainer = HostCoralContainer,
  onSecondaryContainer = HostCoral,
  tertiary = EmeraldPulse,
  onTertiary = OnElectricCyan,
  tertiaryContainer = EmeraldContainer,
  onTertiaryContainer = EmeraldPulse,
  background = ObsidianBg,
  onBackground = TextPrimary,
  surface = ObsidianSurface,
  onSurface = TextPrimary,
  surfaceVariant = ObsidianSurfaceHigh,
  onSurfaceVariant = TextSecondary,
  surfaceContainerHighest = ObsidianSurfaceBright,
  outline = OutlineSubtle,
  outlineVariant = OutlineSubtle,
  error = CrimsonError,
  onError = TextPrimary,
  errorContainer = CrimsonContainer,
  onErrorContainer = CrimsonError,
)

private val GameStationShapes = Shapes(
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(22.dp),
  extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun GameStationTheme(
  content: @Composable () -> Unit,
) {
  MaterialTheme(
    colorScheme = GameStationDarkColorScheme,
    typography = GameStationTypography,
    shapes = GameStationShapes,
    content = content,
  )
}
