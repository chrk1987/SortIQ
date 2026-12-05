package com.example.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Screen(val route: String, val title: String, val icon: @Composable () -> Unit) {
  HOME("home", "Home", { Icon(Icons.Default.Home, contentDescription = "Home", modifier = Modifier.height(24.dp)) }),
  PHOTOS("photos", "Photos", { Icon(Icons.Default.PhotoLibrary, contentDescription = "Photos", modifier = Modifier.height(24.dp)) }),
  VIDEOS("videos", "Videos", { Icon(Icons.Default.VideoLibrary, contentDescription = "Videos", modifier = Modifier.height(24.dp)) }),
  AI_CURATOR("ai_curator", "AI", { Icon(Icons.Default.AutoAwesome, contentDescription = "AI", modifier = Modifier.height(24.dp)) }),
  SETTINGS("settings", "Settings", { Icon(Icons.Default.Settings, contentDescription = "Settings", modifier = Modifier.height(24.dp)) })
}

@Composable
fun StorIQBottomNav(
  currentRoute: String,
  onNavigate: (Screen) -> Unit
) {
  NavigationBar(
    containerColor = MaterialTheme.colorScheme.surface,
    tonalElevation = 3.dp,
    windowInsets = NavigationBarDefaults.windowInsets
  ) {
    Screen.values().forEach { screen ->
      val selected = currentRoute == screen.route
      NavigationBarItem(
        icon = screen.icon,
        label = { Text(screen.title, fontSize = 11.sp, maxLines = 1) },
        selected = selected,
        onClick = { onNavigate(screen) },
        modifier = Modifier.testTag("nav_${screen.route}")
      )
    }
  }
}
