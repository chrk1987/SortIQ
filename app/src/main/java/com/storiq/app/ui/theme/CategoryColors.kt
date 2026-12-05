package com.storiq.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.storiq.app.data.FileCategory

/** One accent for every cleanup category; distinct services keep their own brand colour. */
object ServiceColors {
  val WhatsApp = Color(0xFF25D366)
  val GoogleDrive = Color(0xFF4285F4)
}

@Composable
fun categoryAccent(category: FileCategory? = null): Color = when (category) {
  FileCategory.WHATSAPP_MEDIA -> ServiceColors.WhatsApp
  else -> MaterialTheme.colorScheme.tertiary
}

/** Soft container behind category icons (matches the Blurry card style). */
@Composable
fun categoryContainer(category: FileCategory? = null): Color = categoryAccent(category).copy(alpha = 0.15f)
