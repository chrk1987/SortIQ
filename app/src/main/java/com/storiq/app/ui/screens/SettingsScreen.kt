package com.storiq.app.ui.screens

import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.AppColorTheme
import com.storiq.app.data.AppLanguage
import com.storiq.app.data.AppThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  currentTheme: AppThemeMode,
  currentColorTheme: AppColorTheme,
  currentLanguage: AppLanguage,
  isPremium: Boolean,
  moveToTrash: Boolean = false,
  allFilesAccess: Boolean = false,
  appLock: Boolean = false,
  appLockAvailable: Boolean = true,
  compressionSummary: String = "",
  driveLinked: Boolean = false,
  onThemeChanged: (AppThemeMode) -> Unit,
  onColorThemeChanged: (AppColorTheme) -> Unit,
  onLanguageChanged: (AppLanguage) -> Unit,
  onMoveToTrashChanged: (Boolean) -> Unit = {},
  onRequestAllFilesAccess: () -> Unit = {},
  onOpenAppSettings: () -> Unit = {},
  onNavigateToInsights: () -> Unit = {},
  onNavigateToAi: () -> Unit = {},
  onAppLockChanged: (Boolean) -> Unit = {},
  onNavigateToOptimize: () -> Unit = {},
  onNavigateToDrive: () -> Unit = {},
  onOpenVault: () -> Unit = {},
  onNavigateToPremium: () -> Unit,
  onNavigateToHistory: () -> Unit,
  onNavigateToCrashes: () -> Unit = {},
  smartCard: @Composable () -> Unit = {}
) {
  var showThemeDialog by remember { mutableStateOf(false) }
  var showColorThemeDialog by remember { mutableStateOf(false) }
  var showLangDialog by remember { mutableStateOf(false) }
  var showPrivacyDialog by remember { mutableStateOf(false) }
  val clean = LocalCleanUi.current
  val context = androidx.compose.ui.platform.LocalContext.current

  Column(modifier = Modifier.fillMaxSize()) {
    if (clean) CleanTitleBar("Settings") else Row(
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
        .padding(horizontal = if (clean) 0.dp else 10.dp),
      verticalArrangement = Arrangement.spacedBy(if (clean) 0.dp else 10.dp)
    ) {
      // Premium: a plain row in the clean layout, a banner card in the classic one.
      if (clean) item {
        SettingsItem(
          icon = Icons.Default.WorkspacePremium,
          title = if (isPremium) "StorIQ Premium Active" else "Upgrade to StorIQ Premium",
          subtitle = if (isPremium) "Enjoying ad-free advanced insights" else "Advanced duplicate analysis, ad-free & more",
          onClick = onNavigateToPremium,
          modifier = Modifier.testTag("premium_banner_card")
        )
      } else item {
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
        SettingsGroup("Preferences") {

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

            SwitchRow(
              icon = Icons.Default.ViewAgenda,
              title = "Clean layout",
              subtitle = if (clean) "One-line headers, slim tabs and simple lists" else "Off: the classic cards and banners",
              checked = clean,
              onChange = { UiLayout.setClassic(context, !it) }
            )
        }
      }

      // Security
      item {
        SettingsGroup("Security") {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = appLockAvailable) { onAppLockChanged(!appLock) }
                .padding(horizontal = 14.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.Default.Fingerprint, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
              Spacer(modifier = Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text("App lock", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(
                  if (appLockAvailable) "Use your phone's fingerprint, face, PIN or pattern to open StorIQ"
                  else "Set a screen lock in phone Settings to enable",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
              com.storiq.app.ui.components.AppSwitch(checked = appLock, onCheckedChange = onAppLockChanged, enabled = appLockAvailable, modifier = Modifier.testTag("app_lock_switch"))
            }
        }
      }

      // Compression & cloud
      item {
        SettingsGroup("Compression & Cloud") {
            SettingsItem(
              icon = Icons.Default.Compress,
              title = "Compression quality & format",
              subtitle = compressionSummary,
              onClick = onNavigateToOptimize
            )
            SettingsItem(
              icon = Icons.Default.CloudQueue,
              title = "Google Drive",
              subtitle = if (driveLinked) "Linked · find duplicates & large files" else "Not linked",
              onClick = onNavigateToDrive
            )
        }
      }

      // Privacy & Cleanup History
      item {
        SettingsGroup("Data & Security") {
            SettingsItem(
              icon = Icons.Default.Lock,
              title = "Private vault",
              subtitle = "Photos and videos hidden from the gallery",
              onClick = onOpenVault
            )

            SettingsItem(
              icon = Icons.Default.Insights,
              title = "Storage Insights",
              subtitle = "Breakdown & smart recommendations",
              onClick = onNavigateToInsights
            )

            SettingsItem(
              icon = Icons.Default.AutoAwesome,
              title = "AI storage assistant",
              subtitle = "Ask what to clean and get a cleanup plan",
              onClick = onNavigateToAi,
              modifier = Modifier.testTag("ai_setting_item")
            )

            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onMoveToTrashChanged(!moveToTrash) }
                .padding(horizontal = 14.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.Default.DeleteSweep, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
              Spacer(modifier = Modifier.width(12.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text("Move to trash by default", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text("Recoverable for 30 days (Android 11+)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              com.storiq.app.ui.components.AppSwitch(checked = moveToTrash, onCheckedChange = onMoveToTrashChanged)
            }

            WeeklyReminderRow()

            AutoCleanRow()

            BigFileAlertRow()

            SendAppRow()

            LinkPinRow()

            GoldenPlayerRow()

            SettingsItem(
              icon = Icons.Default.FolderOpen,
              title = "Downloads scanning",
              subtitle = if (allFilesAccess) "Enabled (All files access granted)" else "Off. Tap to allow All files access",
              onClick = onRequestAllFilesAccess
            )

            SettingsItem(
              icon = Icons.Default.AdminPanelSettings,
              title = "App permissions",
              subtitle = "Manage photo, video & audio access",
              onClick = onOpenAppSettings
            )

            SettingsItem(
              icon = Icons.Default.History,
              title = "Cleanup History",
              subtitle = "View past cleanup logs",
              onClick = onNavigateToHistory,
              modifier = Modifier.testTag("history_setting_item")
            )

            SettingsItem(
              icon = Icons.Default.BugReport,
              title = "Crash history",
              subtitle = "Recent crashes or freezes, to check or share",
              onClick = onNavigateToCrashes
            )

            SettingsItem(
              icon = Icons.Default.Security,
              title = "Privacy & Local Processing",
              subtitle = "Photos & videos stay strictly on your device",
              onClick = { showPrivacyDialog = true }
            )
        }
      }

      // Optional smarter photo recognition (downloaded models)
      item { Padded { smartCard() } }

      // About & Legal
      item {
        SettingsGroup("About StorIQ") {

            SettingsItem(
              icon = Icons.Default.Info,
              title = "Version",
              subtitle = "${com.storiq.app.BuildConfig.VERSION_NAME} (${com.storiq.app.BuildConfig.VERSION_CODE})",
              onClick = {}
            )

            SettingsItem(
              icon = Icons.Default.Policy,
              title = "Privacy Policy",
              subtitle = "Read local privacy commitments",
              onClick = { showPrivacyDialog = true }
            )
        }
      }

      item {
        Spacer(modifier = Modifier.height(8.dp))
      }
    }
  }

  if (showPrivacyDialog) {
    AlertDialog(
      onDismissRequest = { showPrivacyDialog = false },
      title = { Text("Privacy & Local Processing") },
      text = {
        Text(
          "• StorIQ analyses photos, videos and files entirely on your device. Duplicate, similarity and blur detection never upload your media.\n\n" +
            "• Files are only deleted after you confirm in StorIQ and in the Android system dialog.\n\n" +
            "• StorIQ has no accounts, ads or analytics, and collects no personal identifiers.\n\n" +
            "• Smarter photo recognition is optional. Only the AI model is downloaded (from Hugging Face); your photos are read on the phone and never uploaded.\n\n" +
            "• The optional AI assistant sends only text you type plus anonymous storage totals (counts and sizes, never file names or images) to Google Gemini via Firebase."
        )
      },
      confirmButton = { TextButton(onClick = { showPrivacyDialog = false }) { Text("Got it", maxLines = 1, softWrap = false) } }
    )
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
              if (colorTheme == AppColorTheme.MONOCHROME) {
                Spacer(modifier = Modifier.width(8.dp))
                Text("Follows light / dark mode", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showColorThemeDialog = false }) { Text("Close", maxLines = 1, softWrap = false) }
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
        TextButton(onClick = { showThemeDialog = false }) { Text("Close", maxLines = 1, softWrap = false) }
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
        TextButton(onClick = { showLangDialog = false }) { Text("Close", maxLines = 1, softWrap = false) }
      }
    )
  }
}

/** A settings section: a card with a heading (classic) or a heading over plain rows (clean). */
@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
  if (LocalCleanUi.current) Column {
    SectionLabel(title)
    content()
  } else Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
      Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
      )
      content()
    }
  }
}

/** Icon, title, subtitle and a switch, like the App lock row. */
@Composable
private fun SwitchRow(
  icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String,
  checked: Boolean, onChange: (Boolean) -> Unit
) {
  Row(
    modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 14.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    com.storiq.app.ui.components.AppSwitch(checked = checked, onCheckedChange = onChange)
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

/** "Golden vintage player" switch: on by default; off brings back the earlier player look. */
@Composable
private fun GoldenPlayerRow() {
  val context = androidx.compose.ui.platform.LocalContext.current
  androidx.compose.runtime.remember { com.storiq.app.ui.theme.PlayerLook.init(context) }
  val on by com.storiq.app.ui.theme.PlayerLook.vintage.collectAsState()
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable { com.storiq.app.ui.theme.PlayerLook.setVintage(context, !on) }
      .padding(horizontal = 14.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(Icons.Default.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text("Golden vintage player", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
      Text("Walnut and brass, like an old hi-fi amplifier. Turn off for the earlier look.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    com.storiq.app.ui.components.AppSwitch(checked = on, onCheckedChange = { com.storiq.app.ui.theme.PlayerLook.setVintage(context, it) })
  }
}

/** "Weekly auto-clean" switch: removes used installers and unfinished downloads by itself. */
@Composable
private fun AutoCleanRow() {
  val context = androidx.compose.ui.platform.LocalContext.current
  val on by com.storiq.app.data.CleanupReminder.autoClean.collectAsState()
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable { com.storiq.app.data.CleanupReminder.setAutoClean(context, !on) }
      .padding(horizontal = 14.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(Icons.Default.AutoDelete, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text("Weekly auto-clean", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
      Text(
        "While charging, removes installers of apps you already have and downloads that never finished. Photos, videos and songs are never touched. Needs All files access.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
    com.storiq.app.ui.components.AppSwitch(checked = on, onCheckedChange = { com.storiq.app.data.CleanupReminder.setAutoClean(context, it) })
  }
  // Kinds you chose to have cleared each week (from "You always clear these" on Home).
  var rules by remember { mutableStateOf(com.storiq.app.data.CleanLearning.rules(context)) }
  if (rules.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(start = 48.dp, end = 14.dp, bottom = 6.dp)) {
    Text("You also asked StorIQ to clear these each week (older than a month, to the Bin):", fontSize = 11.sp,
      color = MaterialTheme.colorScheme.onSurfaceVariant)
    rules.forEach { k ->
      Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(com.storiq.app.data.CleanLearning.LABELS[k] ?: k, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 2)
        com.storiq.app.ui.components.AppSwitch(checked = true, onCheckedChange = {
          com.storiq.app.data.CleanLearning.setRule(context, k, false)
          com.storiq.app.data.CleanupReminder.reschedule(context)
          rules = com.storiq.app.data.CleanLearning.rules(context)
        })
      }
    }
  }
}

/** "Send StorIQ to a friend": the app itself over Quick Share or the Wi-Fi link (or the Play link). */
@Composable
internal fun SendAppRow() {
  val context = androidx.compose.ui.platform.LocalContext.current
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  var send by remember { mutableStateOf<List<com.storiq.app.data.FileItem>?>(null) }
  var busy by remember { mutableStateOf(false) }
  send?.let { SendFilesSheet(it, onClose = { send = null }) }
  SettingsItem(
    icon = Icons.Default.Share,
    title = "Send StorIQ to a friend",
    subtitle = if (busy) "Getting the app ready…" else "To a phone nearby, with Quick Share or a Wi-Fi link. They allow installing from their browser or Files app once.",
    onClick = {
      if (busy) return@SettingsItem
      if (!com.storiq.app.data.AppShare.canSendApk(context)) {
        val text = "StorIQ: clean your phone's storage and play your music with lyrics. " + com.storiq.app.data.AppShare.playLink(context)
        runCatching {
          context.startActivity(android.content.Intent.createChooser(
            android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text), "Share StorIQ"
          ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return@SettingsItem
      }
      busy = true
      scope.launch {
        val apk = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.storiq.app.data.AppShare.apk(context) }
        busy = false
        if (apk != null) send = listOf(apk)
        else android.widget.Toast.makeText(context, "Couldn't get the app ready to send", android.widget.Toast.LENGTH_SHORT).show()
      }
    }
  )
}

/** "PIN for Wi-Fi links" switch. */
@Composable
internal fun LinkPinRow() {
  val context = androidx.compose.ui.platform.LocalContext.current
  var on by remember { mutableStateOf(com.storiq.app.data.LinkPin.isOn(context)) }
  Row(
    modifier = Modifier.fillMaxWidth().clickable { on = !on; com.storiq.app.data.LinkPin.setOn(context, on) }.padding(horizontal = 14.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(Icons.Default.Pin, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text("PIN for Wi-Fi links", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
      Text("Sending, receiving and Open on a laptop show a 4-digit PIN. Scanning the QR code needs no typing; a copied or typed link asks for the PIN.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    com.storiq.app.ui.components.AppSwitch(checked = on, onCheckedChange = { on = it; com.storiq.app.data.LinkPin.setOn(context, it) })
  }
}

/** "Big new file alert" switch: a notification when a file over 500 MB arrives. */
@Composable
internal fun BigFileAlertRow() {
  val context = androidx.compose.ui.platform.LocalContext.current
  var on by remember { mutableStateOf(com.storiq.app.data.BigFileWatch.isOn(context)) }
  Row(
    modifier = Modifier.fillMaxWidth().clickable { on = !on; com.storiq.app.data.BigFileWatch.setOn(context, on) }.padding(horizontal = 14.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(Icons.Default.NotificationImportant, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text("Big new file alert", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
      Text("A notification when a file over 500 MB lands on the phone, like a movie download or a long video.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    com.storiq.app.ui.components.AppSwitch(checked = on, onCheckedChange = { on = it; com.storiq.app.data.BigFileWatch.setOn(context, it) })
  }
}

/** "Weekly cleanup reminder" switch; asks for notification permission when turned on (Android 13+). */
@Composable
private fun WeeklyReminderRow() {
  val context = androidx.compose.ui.platform.LocalContext.current
  val on by com.storiq.app.data.CleanupReminder.enabled.collectAsState()
  val ask = androidx.activity.compose.rememberLauncherForActivityResult(
    androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
  ) { }
  fun toggle(v: Boolean) {
    com.storiq.app.data.CleanupReminder.setEnabled(context, v)
    if (v && !com.storiq.app.data.CleanupReminder.canNotify(context) && android.os.Build.VERSION.SDK_INT >= 33) {
      ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable { toggle(!on) }
      .padding(horizontal = 14.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text("Weekly cleanup reminder", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
      Text("Checks while charging; tells you when 200 MB+ can be freed safely", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    com.storiq.app.ui.components.AppSwitch(checked = on, onCheckedChange = { toggle(it) })
  }
}
