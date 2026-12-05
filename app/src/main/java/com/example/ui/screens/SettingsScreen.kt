package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AppColorTheme
import com.example.data.AppLanguage
import com.example.data.AppThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  currentTheme: AppThemeMode,
  currentColorTheme: AppColorTheme,
  currentLanguage: AppLanguage,
  isPremium: Boolean,
  onThemeChanged: (AppThemeMode) -> Unit,
  onColorThemeChanged: (AppColorTheme) -> Unit,
  onLanguageChanged: (AppLanguage) -> Unit,
  onNavigateToPremium: () -> Unit,
  onNavigateToHistory: () -> Unit
) {
  var showThemeDialog by remember { mutableStateOf(false) }
  var showColorThemeDialog by remember { mutableStateOf(false) }
  var showLangDialog by remember { mutableStateOf(false) }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text("Settings & Preferences", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }

    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f)
        .padding(horizontal = 10.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      // Premium Banner Card
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
          ),
          onClick = onNavigateToPremium,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("premium_banner_card")
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              Icons.Default.WorkspacePremium,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = if (isPremium) "StorIQ Premium Active" else "Upgrade to StorIQ Premium",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
              )
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = if (isPremium) "Enjoying ad-free advanced insights" else "Advanced duplicate analysis, ad-free & more",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null)
          }
        }
      }

      // Appearance & Language Preferences
      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(vertical = 4.dp)) {
            Text(
              text = "Preferences",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )

            SettingsItem(
              icon = Icons.Default.Palette,
              title = "Color Theme",
              subtitle = currentColorTheme.displayName,
              onClick = { showColorThemeDialog = true },
              modifier = Modifier.testTag("color_theme_item")
            )

            SettingsItem(
              icon = Icons.Default.BrightnessMedium,
              title = "Display Mode",
              subtitle = currentTheme.name.lowercase().capitalize(),
              onClick = { showThemeDialog = true },
              modifier = Modifier.testTag("theme_setting_item")
            )

            SettingsItem(
              icon = Icons.Default.Language,
              title = "Language",
              subtitle = currentLanguage.displayName,
              onClick = { showLangDialog = true },
              modifier = Modifier.testTag("lang_setting_item")
            )
          }
        }
      }

      // Privacy & Cleanup History
      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(vertical = 4.dp)) {
            Text(
              text = "Data & Security",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )

            SettingsItem(
              icon = Icons.Default.History,
              title = "Cleanup History",
              subtitle = "View past cleanup logs",
              onClick = onNavigateToHistory,
              modifier = Modifier.testTag("history_setting_item")
            )

            SettingsItem(
              icon = Icons.Default.Security,
              title = "Privacy & Local Processing",
              subtitle = "Photos & videos stay strictly on your device",
              onClick = {}
            )
          }
        }
      }

      // About & Legal
      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(vertical = 4.dp)) {
            Text(
              text = "About StorIQ",
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.primary,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )

            SettingsItem(
              icon = Icons.Default.Info,
              title = "Version",
              subtitle = "1.0.0 (Compact Responsive)",
              onClick = {}
            )

            SettingsItem(
              icon = Icons.Default.Policy,
              title = "Privacy Policy",
              subtitle = "Read local privacy commitments",
              onClick = {}
            )
          }
        }
      }

      item {
        Spacer(modifier = Modifier.height(8.dp))
      }
    }
  }

  // Color Theme dialog
  if (showColorThemeDialog) {
    AlertDialog(
      onDismissRequest = { showColorThemeDialog = false },
      title = { Text("Choose Color Theme") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          AppColorTheme.values().forEach { colorTheme ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  onColorThemeChanged(colorTheme)
                  showColorThemeDialog = false
                }
                .padding(vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              RadioButton(
                selected = currentColorTheme == colorTheme,
                onClick = {
                  onColorThemeChanged(colorTheme)
                  showColorThemeDialog = false
                }
              )
              Spacer(modifier = Modifier.width(10.dp))
              Text(colorTheme.displayName, fontWeight = FontWeight.Medium)
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showColorThemeDialog = false }) { Text("Close") }
      }
    )
  }

  // Theme mode selection dialog
  if (showThemeDialog) {
    AlertDialog(
      onDismissRequest = { showThemeDialog = false },
      title = { Text("Choose Display Mode") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          AppThemeMode.values().forEach { mode ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  onThemeChanged(mode)
                  showThemeDialog = false
                }
                .padding(vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              RadioButton(
                selected = currentTheme == mode,
                onClick = {
                  onThemeChanged(mode)
                  showThemeDialog = false
                }
              )
              Spacer(modifier = Modifier.width(10.dp))
              Text(mode.name.lowercase().capitalize(), fontWeight = FontWeight.Medium)
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showThemeDialog = false }) { Text("Close") }
      }
    )
  }

  // Language selection dialog
  if (showLangDialog) {
    AlertDialog(
      onDismissRequest = { showLangDialog = false },
      title = { Text("Choose Language") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          AppLanguage.values().forEach { lang ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  onLanguageChanged(lang)
                  showLangDialog = false
                }
                .padding(vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              RadioButton(
                selected = currentLanguage == lang,
                onClick = {
                  onLanguageChanged(lang)
                  showLangDialog = false
                }
              )
              Spacer(modifier = Modifier.width(10.dp))
              Text(lang.displayName, fontWeight = FontWeight.Medium)
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showLangDialog = false }) { Text("Close") }
      }
    )
  }
}

@Composable
fun SettingsItem(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  subtitle: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
  }
}

private fun String.capitalize(): String =
  replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
