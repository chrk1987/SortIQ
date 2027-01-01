package com.storiq.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.storiq.app.data.FileCategory
import com.storiq.app.data.Formatters
import com.storiq.app.data.drive.DriveEvent
import com.storiq.app.data.drive.DriveViewModel
import com.storiq.app.ui.theme.ServiceColors

private val DRIVE_TABS = listOf(
  "Duplicates" to FileCategory.DUPLICATE,
  "Large videos" to FileCategory.LARGE_VIDEO,
  "Large photos" to FileCategory.LARGE_PHOTO,
  "Screenshots" to FileCategory.SCREENSHOT,
  "Short clips" to FileCategory.SHORT_VIDEO
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriveScreen(
  moveToTrash: Boolean,
  onBack: () -> Unit,
  /** Large videos on the phone that can be backed up here and then removed from the phone. */
  phoneVideos: List<com.storiq.app.data.FileItem> = emptyList(),
  /** Called with the files Drive confirmed, to delete them from the phone (system confirmation). */
  onFreePhoneFiles: (List<String>) -> Unit = {},
  /** Called with phone files that already have an exact copy on Drive. */
  onFreePhoneCopies: (List<com.storiq.app.data.FileItem>) -> Unit = {},
  vm: DriveViewModel = viewModel()
) {
  val state by vm.state.collectAsStateWithLifecycle()
  val snackbar = remember { SnackbarHostState() }
  var tab by rememberSaveable { mutableIntStateOf(0) }
  var confirm by remember { mutableStateOf(false) }
  var preview by remember { mutableStateOf<com.storiq.app.data.FileItem?>(null) }

  val authLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
    vm.onAuthorizationResult(it.resultCode, it.data)
  }
  val accountLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
    vm.onAccountChosen(it.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME))
  }
  LaunchedEffect(Unit) {
    vm.uiEvents.collect { e ->
      when (e) {
        is DriveEvent.ChooseAccount -> accountLauncher.launch(
          // System picker of Google accounts on the phone; needs no permission.
          android.accounts.AccountManager.newChooseAccountIntent(
            null, null, arrayOf("com.google"), "Choose the Google account whose Drive StorIQ should clean", null, null, null
          )
        )
        is DriveEvent.Authorize -> authLauncher.launch(IntentSenderRequest.Builder(e.sender).build())
        is DriveEvent.Message -> snackbar.showSnackbar(e.text)
      }
    }
  }
  // Re-scan silently when opening the screen if the account was linked before.
  LaunchedEffect(state.linked) { if (state.linked && !state.scanned && !state.busy) vm.scan() }

  BackHandler { onBack() }

  val category = DRIVE_TABS[tab].second
  val list = state.items.filter { it.category == category }
  val selected = state.items.filter { it.isSelected }

  CompositionLocalProvider(LocalDriveToken provides vm.currentToken()) {
    Scaffold(
      snackbarHost = { SnackbarHost(snackbar) },
      topBar = {
        if (LocalCleanUi.current) CleanBackBar("Google Drive", onBack) {
          if (state.linked) IconButton(onClick = { vm.scan() }, enabled = !state.busy) { Icon(Icons.Default.Refresh, "Rescan") }
        } else TopAppBar(
          title = { Text("Google Drive Cleanup", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
          navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
          actions = {
            if (state.linked) {
              IconButton(onClick = { vm.scan() }, enabled = !state.busy) { Icon(Icons.Default.Refresh, "Rescan") }
            }
          }
        )
      }
    ) { pad ->
      Box(Modifier.padding(pad).fillMaxSize()) {
        LazyColumn(
          modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          item { QuotaCard(state, onLink = { vm.link() }, onUnlink = { vm.unlink() }, onEmptyTrash = { vm.emptyTrash() }) }
          if (state.checkingPhone || !state.onDrive.isNullOrEmpty()) item {
            OnDriveCard(state.onDrive.orEmpty(), checking = state.checkingPhone) { onFreePhoneCopies(it) }
          }
          if (phoneVideos.isNotEmpty()) item {
            BackupCard(phoneVideos, linked = state.linked, busy = state.busy) { chosen ->
              vm.backupThenFree(chosen) { ids -> onFreePhoneFiles(ids) }
            }
          }

          if (state.busy) {
            item {
              Column(Modifier.fillMaxWidth().padding(8.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(state.progress, style = MaterialTheme.typography.bodySmall)
              }
            }
          }
          state.error?.let { err ->
            item {
              Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(err, Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
              }
            }
          }

          if (state.scanned) {
            item {
              ScrollableTabRow(selectedTabIndex = tab, edgePadding = 0.dp) {
                DRIVE_TABS.forEachIndexed { i, (title, cat) ->
                  val n = state.items.count { it.category == cat }
                  Tab(selected = tab == i, onClick = { tab = i }, text = { Text(if (n > 0) "$title ($n)" else title, fontSize = 12.sp) })
                }
              }
            }
            if (list.isEmpty()) {
              item {
                Text("Nothing here. Your Drive is tidy.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
              }
            } else {
              item {
                SelectAllRow(
                  label = category.selectAllHint,
                  allSelected = list.filter { !it.isOriginal }.all { it.isSelected },
                  onSelectAll = { vm.selectAll(category, it) }
                )
              }
              items(list, key = { it.id }) { f ->
                PhotoFileCard(file = f, onToggle = { vm.toggle(f.id) }, onPreview = { preview = f })
              }
            }
          }
          item { Spacer(Modifier.height(if (selected.isNotEmpty()) 64.dp else 12.dp)) }
        }

        if (selected.isNotEmpty()) {
          Surface(
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp)
          ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text("${selected.size} selected on Drive", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text("Frees ${Formatters.size(selected.sumOf { it.fileSizeBytes })} of quota", fontSize = 10.sp)
              }
              Button(onClick = { confirm = true }, enabled = !state.busy, shape = RoundedCornerShape(8.dp)) { Text("Clean", fontSize = 12.sp, maxLines = 1, softWrap = false) }
            }
          }
        }
      }
    }

    preview?.let { p ->
      AlertDialog(
        onDismissRequest = { preview = null },
        title = { Text(p.title, maxLines = 2) },
        text = {
          Column {
            Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(10.dp))) { FileThumbnail(p, Modifier.fillMaxSize()) }
            Spacer(Modifier.height(8.dp))
            Text(listOf(p.fileSize, p.resolution, p.date, p.groupTag).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp)
          }
        },
        confirmButton = {
          TextButton(onClick = { vm.toggle(p.id); preview = null }) { Text(if (p.isSelected) "Unselect" else "Select to clean") }
        },
        dismissButton = { TextButton(onClick = { preview = null }) { Text("Close", maxLines = 1, softWrap = false) } }
      )
    }

    if (confirm) {
      AlertDialog(
        onDismissRequest = { confirm = false },
        icon = { Icon(Icons.Default.CloudOff, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("Clean ${selected.size} files from Drive?") },
        text = {
          Text(
            if (moveToTrash) "They'll move to your Google Drive trash (recoverable for 30 days). Quota is freed once the trash is emptied."
            else "They'll be permanently deleted from Google Drive and can't be recovered."
          )
        },
        confirmButton = {
          Button(
            onClick = { confirm = false; vm.removeSelected(permanently = !moveToTrash) },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
          ) { Text(if (moveToTrash) "Move to Drive trash" else "Delete permanently") }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", maxLines = 1, softWrap = false) } }
      )
    }
  }
}

@Composable
private fun QuotaCard(
  state: com.storiq.app.data.drive.DriveUiState,
  onLink: () -> Unit,
  onUnlink: () -> Unit,
  onEmptyTrash: () -> Unit
) {
  val context = androidx.compose.ui.platform.LocalContext.current
  Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(8.dp), color = ServiceColors.GoogleDrive.copy(alpha = 0.15f), modifier = Modifier.size(38.dp)) {
          Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.CloudQueue, null, tint = ServiceColors.GoogleDrive) }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Text("Google Drive", fontWeight = FontWeight.Bold)
          Text(
            when {
              state.quota != null -> state.quota.email.ifBlank { "Linked" }
              state.linked -> "Linked"
              else -> "Not linked"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        if (state.linked) {
          TextButton(onClick = onUnlink) { Text("Unlink", maxLines = 1, softWrap = false) }
        } else {
          Button(onClick = onLink, enabled = !state.busy, colors = ButtonDefaults.buttonColors(containerColor = ServiceColors.GoogleDrive)) {
            Text("Link Drive", maxLines = 1, softWrap = false)
          }
        }
      }
      state.quota?.let { q ->
        Spacer(Modifier.height(10.dp))
        if (q.limitBytes > 0) {
          LinearProgressIndicator(
            progress = { (q.usedBytes.toFloat() / q.limitBytes).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = ServiceColors.GoogleDrive
          )
          Spacer(Modifier.height(4.dp))
          Text("${Formatters.gb(q.usedBytes)} of ${Formatters.gb(q.limitBytes)} used (shared with Gmail & Photos)", fontSize = 11.sp)
        } else {
          Text("${Formatters.gb(q.usedBytes)} used (unlimited plan)", fontSize = 11.sp)
        }
        Text(
          "${state.photoCount} photos & ${state.videoCount} videos on Drive · ${Formatters.size(state.mediaBytes)}",
          fontSize = 11.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // Where the quota goes: Drive (what StorIQ can clean) vs Gmail & Google Photos (not reachable by apps).
        Text(
          "Drive files ${Formatters.size(q.driveBytes)} · Gmail & Google Photos ${Formatters.size(q.otherServicesBytes)}",
          fontSize = 11.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (q.limitBytes > 0 && q.otherServicesBytes > q.driveBytes && q.otherServicesBytes > q.limitBytes / 2) {
          Spacer(Modifier.height(4.dp))
          Text(
            "Most of your space is Gmail and Google Photos. Google doesn't let other apps clean these. " +
              "Use the Google One storage manager to free it.",
            fontSize = 10.sp,
            lineHeight = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
          TextButton(onClick = { openGoogleStorageManager(context, q.email) }, contentPadding = PaddingValues(horizontal = 0.dp)) {
            Text("Open Google storage manager" + if (q.email.isNotBlank()) " for this account" else "", fontSize = 12.sp)
          }
        }
        if (q.trashBytes > 0) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Drive trash holds ${Formatters.size(q.trashBytes)}", fontSize = 11.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onEmptyTrash, enabled = !state.busy) { Text("Empty trash", fontSize = 12.sp, maxLines = 1, softWrap = false) }
          }
        }
      }
      if (!state.linked) {
        Spacer(Modifier.height(8.dp))
        Text(
          "StorIQ reads your Drive's photo and video list to find exact duplicates (using Drive's own checksums), large videos and screenshots. " +
            "Files are only removed when you confirm. Google Photos isn't included, because Google no longer allows apps to manage your Photos library.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
    }
  }
}

/**
 * Opens Google One's storage manager for [email]. `authuser` selects the account on the web; the URL is sent
 * to the browser directly because the Google One app would ignore it and show its own default account.
 */
private fun openGoogleStorageManager(context: android.content.Context, email: String) {
  val uri = android.net.Uri.parse("https://one.google.com/storage/management")
    .buildUpon()
    .apply { if (email.isNotBlank()) appendQueryParameter("authuser", email) }
    .build()
  val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri).addCategory(android.content.Intent.CATEGORY_BROWSABLE)
  val browser = context.packageManager
    .resolveActivity(
      android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.example.com")),
      android.content.pm.PackageManager.MATCH_DEFAULT_ONLY
    )
    ?.activityInfo?.packageName
    ?.takeIf { it != "android" } // "android" = no default browser, let the system ask
  runCatching { context.startActivity(intent.apply { browser?.let { setPackage(it) } }) }
    .onFailure { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) } }
}

/** Back up big phone videos to Drive ("StorIQ Backup"), then delete the phone copies that checked out. */
@Composable
private fun BackupCard(
  videos: List<com.storiq.app.data.FileItem>,
  linked: Boolean,
  busy: Boolean,
  onBackup: (List<com.storiq.app.data.FileItem>) -> Unit
) {
  var open by rememberSaveable { mutableStateOf(false) }
  var chosen by remember { mutableStateOf(emptySet<String>()) }
  val picked = videos.filter { it.id in chosen }
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(12.dp)) {
      Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.CloudUpload, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
          Text("Back up & free phone space", fontWeight = FontWeight.Bold, fontSize = 13.sp)
          Text(
            "${videos.size} large videos (${com.storiq.app.data.Formatters.size(videos.sumOf { it.fileSizeBytes })}) on your phone. " +
              "Copy them to Drive, then remove them from the phone.",
            fontSize = 11.sp
          )
        }
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
      }
      if (open) {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Checkbox(
            checked = picked.size == videos.size,
            onCheckedChange = { all -> chosen = if (all) videos.map { it.id }.toSet() else emptySet() }
          )
          Text("Select all", fontSize = 12.sp)
        }
        videos.forEach { v ->
          Row(
            Modifier.fillMaxWidth().clickable { chosen = if (v.id in chosen) chosen - v.id else chosen + v.id },
            verticalAlignment = Alignment.CenterVertically
          ) {
            Checkbox(checked = v.id in chosen, onCheckedChange = { chosen = if (it) chosen + v.id else chosen - v.id })
            Text(v.title, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(v.fileSize, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
          }
        }
        Spacer(Modifier.height(6.dp))
        Text(
          "Each file is checked on Drive (size and fingerprint) before it is offered for deletion. Anything that fails stays on the phone.",
          fontSize = 10.sp, color = MaterialTheme.colorScheme.onSecondaryContainer
        )
        Button(
          onClick = { onBackup(picked) },
          enabled = linked && !busy && picked.isNotEmpty(),
          modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
        ) {
          Text(
            when {
              !linked -> "Link Google Drive first"
              picked.isEmpty() -> "Pick videos to back up"
              else -> "Back up ${picked.size} · ${com.storiq.app.data.Formatters.size(picked.sumOf { it.fileSizeBytes })}"
            }
          )
        }
      }
    }
  }
}

/** Phone photos and videos that already have an exact copy on Drive: the phone copy can go. */
@Composable
private fun OnDriveCard(
  files: List<com.storiq.app.data.FileItem>,
  checking: Boolean,
  onFree: (List<com.storiq.app.data.FileItem>) -> Unit
) {
  var open by rememberSaveable { mutableStateOf(false) }
  val bytes = files.sumOf { it.fileSizeBytes }
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(12.dp)) {
      Row(Modifier.fillMaxWidth().clickable(enabled = files.isNotEmpty()) { open = !open }, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.CloudDone, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
          Text("Already on Drive", fontWeight = FontWeight.Bold, fontSize = 13.sp)
          Text(
            if (checking) "Comparing phone photos and videos with Drive…"
            else "${files.size} phone ${if (files.size == 1) "file has" else "files have"} an exact copy on Drive (${com.storiq.app.data.Formatters.size(bytes)}).",
            fontSize = 11.sp
          )
        }
        if (files.isNotEmpty()) Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
      }
      if (open && files.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        files.take(30).forEach { f ->
          Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(f.title, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(f.fileSize, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
          }
        }
        if (files.size > 30) Text("…and ${files.size - 30} more", fontSize = 11.sp)
        Spacer(Modifier.height(6.dp))
        Text(
          "Matched by size and fingerprint, so the Drive copy is byte-for-byte the same. Google Photos backups can't be checked.",
          fontSize = 10.sp, color = MaterialTheme.colorScheme.onSecondaryContainer
        )
        Button(onClick = { onFree(files) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
          Text("Free ${com.storiq.app.data.Formatters.size(bytes)} from the phone")
        }
      }
    }
  }
}
