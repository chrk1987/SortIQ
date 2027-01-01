package com.storiq.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters

/** Bottom-bar Audio tab: songs, albums, artists, folders, favourites, playlists and duplicates. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioScreen(
  files: List<FileItem>,
  onToggleSelection: (String) -> Unit,
  /** Plays the given audio list from an index (background playback + notification). */
  onPlayAudio: (List<FileItem>, Int) -> Unit,
  /** Song files renamed (clean names): id → new file name. */
  onRenameAudio: (Map<String, String>) -> Unit,
  onNavigateToCleanup: () -> Unit,
  refreshing: Boolean = false,
  /** The first full scan of the phone is still running. */
  scanning: Boolean = false,
  /** Re-reads the songs on the phone; announce = show what changed. */
  onRefresh: (announce: Boolean) -> Unit = {}
) {
  // Opening the tab quietly picks up songs added or deleted by other apps.
  LaunchedEffect(Unit) { onRefresh(false) }
  val lib = remember { AudioLibraryState() }
  val allAudio = files.filter { it.category == FileCategory.AUDIO }
  val audio = rememberAudioContent(lib, allAudio)
  val selected = allAudio.filter { it.isSelected }
  // "No audio files" only once a scan has finished: right after the app starts the list is still
  // empty while it looks, which isn't the same as having no music.
  val busy = refreshing || scanning
  var sawBusy by remember { mutableStateOf(false) }
  LaunchedEffect(busy) { if (busy) sawBusy = true }
  val looking = allAudio.isEmpty() && (busy || !sawBusy)
  val context = androidx.compose.ui.platform.LocalContext.current
  fun useClassic(on: Boolean) = UiLayout.setClassic(context, on)

  if (LocalCleanUi.current) {
    CleanAudioScreen(
      lib, allAudio, audio, looking, refreshing, onToggleSelection, onPlayAudio, onRenameAudio,
      onNavigateToCleanup, onRefresh, onClassic = { useClassic(true) }
    )
    return
  }

  Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("Audio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (selected.isNotEmpty()) {
            Badge(
              containerColor = MaterialTheme.colorScheme.tertiaryContainer,
              contentColor = MaterialTheme.colorScheme.onTertiaryContainer
            ) { Text("${selected.size} selected", Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 11.sp) }
          }
          IconButton(onClick = { onRefresh(true) }, enabled = !refreshing, modifier = Modifier.testTag("audio_refresh")) {
            if (refreshing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.Refresh, contentDescription = "Rescan songs")
          }
          var menu by remember { mutableStateOf(false) }
          Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More options") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
              DropdownMenuItem(
                text = { Text("Clean layout", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.ViewList, null) },
                onClick = { menu = false; useClassic(false) }
              )
            }
          }
        }
      }

      PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { onRefresh(true) },
        modifier = Modifier.fillMaxWidth().weight(1f)
      ) {
      LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.3f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
          ) {
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
              if (looking) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.tertiary)
              else Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text(
                if (looking) "Looking for music on this phone…"
                else if (allAudio.isEmpty()) "No audio files found on this phone."
                else "${allAudio.size} audio files use ${Formatters.size(allAudio.sumOf { it.fileSizeBytes })}. Tap one to play with the equalizer; select any you no longer need.",
                style = MaterialTheme.typography.bodySmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onTertiaryContainer
              )
            }
          }
        }
        audioLibraryItems(lib, audio, allAudio, onToggleSelection, onPlayAudio, onRenameAudio)
        item { Spacer(Modifier.height(if (selected.isNotEmpty()) 56.dp else 8.dp)) }
      }
      }
    }

    var sendList by remember { mutableStateOf<List<FileItem>?>(null) }
    sendList?.let { SendFilesSheet(it, onClose = { sendList = null }) }
    if (selected.isNotEmpty()) {
      Surface(
        tonalElevation = 6.dp,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
      ) {
        Row(
          Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            "${selected.size} selected · ${Formatters.size(selected.sumOf { it.fileSizeBytes })}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.weight(1f)
          )
          TextButton(onClick = { sendList = selected }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text("Send", fontSize = 11.sp, color = MaterialTheme.colorScheme.onTertiaryContainer, maxLines = 1, softWrap = false)
          }
          Button(
            onClick = onNavigateToCleanup,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            modifier = Modifier.testTag("audio_clean_btn")
          ) { Text("Clean Selected", fontSize = 11.sp, maxLines = 1, softWrap = false) }
        }
      }
    }
  }
}
