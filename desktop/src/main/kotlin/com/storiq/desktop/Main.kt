package com.storiq.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.UIManager

// StorIQ Indigo, the phone app's default theme (dark mode uses lighter tones so text stays readable).
private val Light = lightColorScheme(
  primary = Color(0xFF5E35B1), secondary = Color(0xFF3949AB), tertiary = Color(0xFF00838F),
  background = Color(0xFFF8F9FA), surface = Color.White, onBackground = Color(0xFF1A1A1A), onSurface = Color(0xFF1A1A1A),
)
private val Dark = darkColorScheme(
  primary = Color(0xFFB39DDB), onPrimary = Color(0xFF21104A), secondary = Color(0xFF9FA8DA), tertiary = Color(0xFF4DD0E1),
  background = Color(0xFF121214), surface = Color(0xFF1E1E24), onBackground = Color(0xFFF3F4F6), onSurface = Color(0xFFF3F4F6),
)

/** Folders given on the command line are chosen at start. */
fun main(args: Array<String>) {
  runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
  val icon = Scanner::class.java.getResourceAsStream("/storiq.png")!!.use { ImageIO.read(it) }.toComposeImageBitmap()
  application {
    Window(
      onCloseRequest = ::exitApplication, title = "StorIQ", icon = remember { BitmapPainter(icon) },
      state = rememberWindowState(size = DpSize(1100.dp, 740.dp)),
    ) {
      MaterialTheme(if (isSystemInDarkTheme()) Dark else Light) {
        val scope = rememberCoroutineScope()
        val state = remember { AppState(scope, args.map { Path.of(it) }) }
        StorIQScreen(state, window)
      }
    }
  }
}
