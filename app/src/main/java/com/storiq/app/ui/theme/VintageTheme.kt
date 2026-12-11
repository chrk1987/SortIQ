package com.storiq.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * "Golden vintage" look for the music player: a warm walnut-and-brass hi-fi, like an old
 * valve amplifier. Always dark, so the gold reads well and the album art stands out.
 */
object Vintage {
  val Gold = Color(0xFFD9AE5B)
  val GoldLight = Color(0xFFF2D58F)
  val Brass = Color(0xFFB8893F)
  val Copper = Color(0xFFC07A45)
  val Cream = Color(0xFFF4E8CC)
  val Parchment = Color(0xFFCBB892)
  val Espresso = Color(0xFF16100B)
  val Walnut = Color(0xFF241911)
  val WalnutLight = Color(0xFF34261A)
  /** Inside of the LED / meter panels: dark smoked glass with a hint of amber. */
  val Panel = Color(0xFF120D09)
  val PanelText = Color(0xFFC9B48C)
  val PanelDim = Color(0xFF8C7A5C)

  /** Player background: a soft gold glow at the top fading into dark walnut. */
  val background: Brush = Brush.verticalGradient(
    0f to Color(0xFF3A2A17),
    0.35f to Walnut,
    1f to Espresso
  )
}

private val VintageColors = darkColorScheme(
  primary = Vintage.Gold,
  onPrimary = Color(0xFF2A1C08),
  primaryContainer = Color(0xFF5B431F),
  onPrimaryContainer = Vintage.GoldLight,
  secondary = Vintage.Brass,
  onSecondary = Color(0xFF241707),
  secondaryContainer = Color(0xFF473520),
  onSecondaryContainer = Vintage.Cream,
  tertiary = Vintage.Copper,
  onTertiary = Color(0xFF2A1406),
  tertiaryContainer = Color(0xFF5A3620),
  onTertiaryContainer = Color(0xFFF6D3B6),
  background = Vintage.Espresso,
  onBackground = Vintage.Cream,
  surface = Vintage.Walnut,
  onSurface = Vintage.Cream,
  surfaceVariant = Vintage.WalnutLight,
  onSurfaceVariant = Vintage.Parchment,
  surfaceContainerLowest = Vintage.Espresso,
  surfaceContainerLow = Color(0xFF1D150E),
  surfaceContainer = Vintage.Walnut,
  surfaceContainerHigh = Color(0xFF2C2016),
  surfaceContainerHighest = Vintage.WalnutLight,
  inverseSurface = Vintage.Cream,
  inverseOnSurface = Vintage.Walnut,
  outline = Color(0xFF8A7352),
  outlineVariant = Color(0xFF4A3926),
  error = Color(0xFFE8826B),
  onError = Color(0xFF3B0E04)
)

/** Wraps the music player (and the mini player) in the golden vintage colours. */
@Composable
fun VintageTheme(content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = VintageColors, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes, content = content)
}
