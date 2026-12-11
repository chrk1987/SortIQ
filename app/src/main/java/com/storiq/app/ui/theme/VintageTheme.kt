package com.storiq.app.ui.theme

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The "Golden vintage player" switch (Settings and Display settings). On by default. */
object PlayerLook {
  private val _vintage = MutableStateFlow(true)
  val vintage: StateFlow<Boolean> = _vintage.asStateFlow()
  private var loaded = false

  fun init(context: Context) {
    if (loaded) return
    loaded = true
    _vintage.value = context.applicationContext.getSharedPreferences("storiq_player_look", Context.MODE_PRIVATE).getBoolean("vintage", true)
  }

  fun setVintage(context: Context, on: Boolean) {
    _vintage.value = on
    context.applicationContext.getSharedPreferences("storiq_player_look", Context.MODE_PRIVATE).edit().putBoolean("vintage", on).apply()
  }
}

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
  /** True while the golden look is on; drawing code picks its colours with [pick]. */
  val on: Boolean get() = PlayerLook.vintage.value

  /** [warm] for the golden look, [classic] for the earlier one. */
  fun pick(warm: Color, classic: Color): Color = if (on) warm else classic

  /** Inside of the LED / meter panels: dark smoked glass (with a hint of amber when golden). */
  val Panel: Color get() = pick(Color(0xFF120D09), Color(0xFF101014))
  val PanelText: Color get() = pick(Color(0xFFC9B48C), Color(0xFFB0B0B8))
  val PanelDim: Color get() = pick(Color(0xFF8C7A5C), Color(0xFF8A8A94))

  /** Golden player background: a soft gold glow at the top fading into dark walnut. */
  private val goldBackground: Brush = Brush.verticalGradient(
    0f to Color(0xFF3A2A17),
    0.35f to Walnut,
    1f to Espresso
  )

  /** Player background for the current look. */
  val background: Brush
    @Composable get() = if (on) goldBackground else SolidColor(MaterialTheme.colorScheme.background)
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

/**
 * Wraps the music player (and the mini player) in the golden vintage colours, or leaves the app's
 * own theme when the golden look is turned off. Switching redraws everything inside.
 */
@Composable
fun VintageTheme(content: @Composable () -> Unit) {
  val context = LocalContext.current
  remember { PlayerLook.init(context) }
  val vintage by PlayerLook.vintage.collectAsState()
  key(vintage) {
    if (vintage) {
      MaterialTheme(colorScheme = VintageColors, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes, content = content)
    } else content()
  }
}
