package com.storiq.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun PermissionScreen(
  permanentlyDenied: Boolean,
  onGrant: () -> Unit,
  onOpenSettings: () -> Unit
) {
  Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .systemBarsPadding()
        .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center
    ) {
      Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(88.dp)
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
        }
      }
      Spacer(Modifier.height(20.dp))
      Text("Welcome to StorIQ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
      Spacer(Modifier.height(8.dp))
      Text(
        "To find duplicates, blurry shots and space hogs, StorIQ needs access to your photos, videos and audio.",
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
      Spacer(Modifier.height(24.dp))
      Bullet(Icons.Default.Lock, "Everything is analysed on your phone. Nothing is uploaded.")
      Bullet(Icons.Default.Shield, "Nothing is deleted without your confirmation.")
      Bullet(Icons.Default.Favorite, "Best shots and originals are always kept.")
      Spacer(Modifier.height(28.dp))
      Button(
        onClick = if (permanentlyDenied) onOpenSettings else onGrant,
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("grant_permission_btn"),
        shape = RoundedCornerShape(12.dp)
      ) {
        Text(if (permanentlyDenied) "Open Settings to allow access" else "Allow access", fontWeight = FontWeight.Bold)
      }
      if (permanentlyDenied) {
        Spacer(Modifier.height(8.dp))
        Text(
          "Access was denied. Enable Photos & videos permission for StorIQ in Settings.",
          style = MaterialTheme.typography.bodySmall,
          textAlign = TextAlign.Center,
          color = MaterialTheme.colorScheme.error
        )
      }
    }
  }
}

@Composable
private fun Bullet(icon: ImageVector, text: String) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(12.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium)
  }
}
