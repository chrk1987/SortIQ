package com.storiq.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class Screen(val route: String, val title: String, val selectedIcon: ImageVector, val icon: ImageVector) {
  HOME("home", "Home", Icons.Filled.Home, Icons.Outlined.Home),
  PHOTOS("photos", "Photos", Icons.Filled.PhotoLibrary, Icons.Outlined.PhotoLibrary),
  VIDEOS("videos", "Videos", Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary),
  OPTIMIZE("optimize", "Optimize", Icons.Filled.Compress, Icons.Outlined.Compress),
  AI_CURATOR("ai_curator", "AI", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome),
  SETTINGS("settings", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings)
}

/**
 * Flat, retail-style bottom bar: white surface, hairline divider on top, icon above label,
 * the active tab marked with an accent bar on its top edge (no pill indicator).
 */
@Composable
fun StorIQBottomNav(
  currentRoute: String,
  onNavigate: (Screen) -> Unit
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .background(MaterialTheme.colorScheme.surface)
      .navigationBarsPadding()
  ) {
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(58.dp)
    ) {
      Screen.entries.forEach { screen ->
        NavItem(
          screen = screen,
          selected = currentRoute == screen.route,
          onClick = { onNavigate(screen) },
          modifier = Modifier.weight(1f)
        )
      }
    }
  }
}

@Composable
private fun NavItem(screen: Screen, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
  val accent = MaterialTheme.colorScheme.primary
  val tint = if (selected) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
  Column(
    modifier = modifier
      .fillMaxHeight()
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null, // flat retail-style bar: no ripple blob, the accent bar shows selection
        role = Role.Tab,
        onClick = onClick
      )
      .testTag("nav_${screen.route}"),
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    Box(
      modifier = Modifier
        .width(36.dp)
        .height(3.dp)
        .background(
          if (selected) accent else androidx.compose.ui.graphics.Color.Transparent,
          RoundedCornerShape(bottomStart = 3.dp, bottomEnd = 3.dp)
        )
    )
    Spacer(Modifier.height(7.dp))
    Icon(
      imageVector = if (selected) screen.selectedIcon else screen.icon,
      contentDescription = screen.title,
      tint = tint,
      modifier = Modifier.size(24.dp)
    )
    Spacer(Modifier.height(3.dp))
    Text(
      text = screen.title,
      fontSize = 11.sp,
      maxLines = 1,
      color = tint,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
    )
  }
}
