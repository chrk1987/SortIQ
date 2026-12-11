package com.storiq.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle

@Composable
fun VideosScreen(
  files: List<FileItem>,
  initialCategory: FileCategory = FileCategory.LARGE_VIDEO,
  onToggleSelection: (String) -> Unit,
  onSelectAll: (FileCategory, Boolean) -> Unit = { _, _ -> },
  /** Plays the given audio list from an index (background playback + notification). */
  onPlayAudio: (List<FileItem>, Int) -> Unit = { _, _ -> },
  /** Song files renamed (clean names): id → new file name. */
  onRenameAudio: (Map<String, String>) -> Unit = {},
  onNavigateToCleanup: () -> Unit
) {
  val tabs = listOf(
    "Large" to FileCategory.LARGE_VIDEO,
    "Short clips" to FileCategory.SHORT_VIDEO,
    "Screen recordings" to FileCategory.SCREEN_RECORDING,
    "Audio" to FileCategory.AUDIO
  )
  var tab by remember(initialCategory) { mutableIntStateOf(tabs.indexOfFirst { it.second == initialCategory }.coerceAtLeast(0)) }
  val activeCategory = tabs[tab].second
  val isAudioTab = activeCategory == FileCategory.AUDIO
  // Audio: library views (songs, albums, artists, folders, favourites, playlists, duplicates).
  val lib = remember { AudioLibraryState() }
  val allAudio = files.filter { it.category == FileCategory.AUDIO }
  val audio = if (isAudioTab) rememberAudioContent(lib, allAudio) else null
  val videoFiles = audio?.songs ?: files.filter { it.category == activeCategory }
  val tabCategories = tabs.map { it.second }.toSet()
  val selectedCount = files.count { it.isSelected && it.category in tabCategories }
  val selectedBytes = files.filter { it.isSelected && it.category in tabCategories }.sumOf { it.fileSizeBytes }
  val totalBytes = videoFiles.sumOf { it.fileSizeBytes }

  var previewVideo by remember { mutableStateOf<FileItem?>(null) }
  val currentPreviewVideo = files.find { it.id == previewVideo?.id } ?: previewVideo

  Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Header Bar
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("Videos & Audio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (selectedCount > 0) {
          Badge(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
          ) {
            Text("$selectedCount selected", modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 11.sp)
          }
        }
      }

      ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp, modifier = Modifier.fillMaxWidth()) {
        tabs.forEachIndexed { i, (title, cat) ->
          val n = files.count { it.category == cat }
          Tab(selected = tab == i, onClick = { tab = i }, text = { Text(if (n > 0) "$title ($n)" else title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp) })
        }
      }

      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
          .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        item {
          Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.3f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
          ) {
            Row(
              modifier = Modifier.padding(10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = when {
                  isAudioTab && allAudio.isEmpty() -> "No audio files found on this phone."
                  isAudioTab -> "${allAudio.size} audio files use ${Formatters.size(allAudio.sumOf { it.fileSizeBytes })}. Tap one to play with the equalizer; select any you no longer need."
                  videoFiles.isEmpty() -> "Nothing in this list. Nice and tidy!"
                  activeCategory == FileCategory.SHORT_VIDEO -> "${videoFiles.size} clips of 3 seconds or less (${Formatters.size(totalBytes)}) are usually accidental recordings."
                  activeCategory == FileCategory.SCREEN_RECORDING -> "${videoFiles.size} screen recordings use ${Formatters.size(totalBytes)}. Most are only needed once."
                  else -> "${videoFiles.size} videos over 100 MB use ${Formatters.size(totalBytes)}. Tap to play before deleting, or compress them in Optimize."
                },
                style = MaterialTheme.typography.bodySmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onTertiaryContainer
              )
            }
          }
        }

        if (isAudioTab) {
          audioLibraryItems(lib, audio!!, allAudio, onToggleSelection, onPlayAudio, onRenameAudio)
        } else {
          if (videoFiles.isNotEmpty()) {
            item {
              SelectAllRow(
                label = "Select every video in this list",
                allSelected = videoFiles.all { it.isSelected },
                onSelectAll = { onSelectAll(activeCategory, it) }
              )
            }
          }
          items(videoFiles, key = { it.id }) { file ->
            VideoFileCard(
              file = file,
              onToggle = { onToggleSelection(file.id) },
              onPreview = { previewVideo = file }
            )
          }
        }

        item {
          Spacer(modifier = Modifier.height(if (selectedCount > 0) 56.dp else 8.dp))
        }
      }
    }

    if (selectedCount > 0) {
      Surface(
        tonalElevation = 6.dp,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "$selectedCount selected · ${Formatters.size(selectedBytes)}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onTertiaryContainer
          )
          Button(
            onClick = onNavigateToCleanup,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            modifier = Modifier.testTag("videos_clean_btn")
          ) {
            Text("Clean Selected", fontSize = 11.sp)
          }
        }
      }
    }

    // Video Fullscreen Preview Modal
    if (previewVideo != null && currentPreviewVideo != null) {
      VideoFullscreenPreview(
        file = currentPreviewVideo,
        allFiles = videoFiles,
        onToggleSelection = onToggleSelection,
        onDismiss = { previewVideo = null }
      )
    }
  }
}

@Composable
fun AudioFileCard(file: FileItem, onToggle: () -> Unit, onPlay: () -> Unit, badge: String? = null, playlist: String? = null) {
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (file.isSelected) MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.3f)
      else MaterialTheme.colorScheme.surface
    ),
    border = if (file.isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary) else null,
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    modifier = Modifier.fillMaxWidth().clickable(onClick = onPlay)
  ) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
      ) {
        Icon(
          when (file.groupTag) {
            com.storiq.app.data.StorageScanner.AUDIO_CALL -> Icons.Default.Call
            com.storiq.app.data.StorageScanner.AUDIO_RECORDING -> Icons.Default.Mic
            com.storiq.app.data.StorageScanner.AUDIO_TONE -> Icons.Default.NotificationsActive
            else -> Icons.Default.MusicNote
          },
          contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer
        )
      }
      Spacer(Modifier.width(10.dp))
      Column(Modifier.weight(1f)) {
        Text(file.songTitle, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
          listOf(file.songArtist, file.duration, file.fileSize).filter { it.isNotBlank() }.joinToString(" • "),
          fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (!badge.isNullOrBlank()) {
          Text(badge, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
      SongActions(file, playlist)
      Checkbox(
        checked = file.isSelected,
        onCheckedChange = { onToggle() },
        colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.tertiary)
      )
    }
  }
}

@Composable
fun VideoFileCard(
  file: FileItem,
  onToggle: () -> Unit,
  onPreview: () -> Unit
) {
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (file.isSelected) MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.3f)
      else MaterialTheme.colorScheme.surface
    ),
    border = if (file.isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary) else null,
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onPreview)
      .testTag("video_card_${file.id}")
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Box(
        modifier = Modifier
          .size(60.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
      ) {
        FileThumbnail(file = file, modifier = Modifier.fillMaxSize())
        Icon(
          Icons.Default.PlayCircle,
          contentDescription = "Play Preview",
          tint = Color.White.copy(alpha = 0.9f),
          modifier = Modifier.size(24.dp)
        )
        Surface(
          color = Color.Black.copy(alpha = 0.7f),
          shape = RoundedCornerShape(topStart = 6.dp),
          modifier = Modifier.align(Alignment.BottomEnd)
        ) {
          Text(
            text = file.duration,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 8.sp,
            color = Color.White,
            modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
          )
        }
      }

      Spacer(modifier = Modifier.width(10.dp))

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = file.title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(1.dp))
        Text(
          text = "${file.fileSize} • ${file.date}",
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.Bold,
          fontSize = 10.sp,
          color = MaterialTheme.colorScheme.tertiary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Surface(
            shape = RoundedCornerShape(4.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
          ) {
            Text(
              text = file.resolution,
              style = MaterialTheme.typography.labelSmall,
              fontSize = 9.sp,
              modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = "Tap to play",
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
            color = MaterialTheme.colorScheme.tertiary,
            fontWeight = FontWeight.SemiBold
          )
        }
      }

      Checkbox(
        checked = file.isSelected,
        onCheckedChange = { onToggle() },
        colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.tertiary)
      )
    }
  }
}
