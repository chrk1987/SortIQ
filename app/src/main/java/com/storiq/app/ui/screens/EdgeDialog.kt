package com.storiq.app.ui.screens

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/**
 * A dialog that covers the whole screen, status and navigation bars included, and tells its content
 * the real size of those bars, so systemBarsPadding() keeps controls clear of them on every phone.
 *
 * A plain full-width Dialog is drawn under the navigation bar on some phones (vivo, Android 15) while
 * reporting no bar at all, so its bottom controls end up under the Back/Home buttons.
 */
@Composable
fun FullScreenDialog(
  onDismissRequest: () -> Unit,
  dismissOnClickOutside: Boolean = true,
  content: @Composable () -> Unit
) {
  Dialog(
    onDismissRequest = onDismissRequest,
    properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = dismissOnClickOutside)
  ) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    LaunchedEffect(window) {
      val w = window ?: return@LaunchedEffect
      w.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
      androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false)
      // Android 11+: dialog windows fit inside the bars (and get no insets) unless told not to.
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) w.attributes = w.attributes.apply { fitInsetsTypes = 0 }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        w.attributes = w.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
      }
    }
    content()
  }
}
