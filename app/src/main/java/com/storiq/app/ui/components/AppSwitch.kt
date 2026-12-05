package com.storiq.app.ui.components

import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import kotlin.math.roundToInt

/**
 * Material switch scaled to match StorIQ's compact typography and the device width.
 * Unlike Modifier.scale, the layout bounds shrink too, so rows don't keep empty space around it.
 * ~0.78x on a typical 411dp phone, smaller on narrow screens, capped on tablets.
 */
@Composable
fun AppSwitch(
  checked: Boolean,
  onCheckedChange: ((Boolean) -> Unit)?,
  modifier: Modifier = Modifier,
  enabled: Boolean = true
) {
  val widthDp = LocalConfiguration.current.screenWidthDp
  val factor = (0.78f * widthDp / 411f).coerceIn(0.68f, 0.9f)
  Switch(
    checked = checked,
    onCheckedChange = onCheckedChange,
    enabled = enabled,
    modifier = modifier.scaledLayout(factor)
  )
}

/** Scales drawing and measured size together. */
fun Modifier.scaledLayout(factor: Float): Modifier = this
  .layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val w = (placeable.width * factor).roundToInt()
    val h = (placeable.height * factor).roundToInt()
    layout(w, h) {
      placeable.placeRelative((w - placeable.width) / 2, (h - placeable.height) / 2)
    }
  }
  .graphicsLayer {
    scaleX = factor
    scaleY = factor
  }
