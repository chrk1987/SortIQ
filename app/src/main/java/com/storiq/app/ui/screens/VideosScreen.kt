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
import com.storiq.app.ui.i18n.Text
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
  /** Videos Optimize can shrink, and the estimated saving for one. */
  optimizable: List<FileItem> = emptyList(),
  estimateSaving: (FileItem) -> Long = { 0L },
  /** Opens Optimize with these videos selected. */
  onCompress: (Set<String>) -> Unit = {},
  /** Saves trimmed copies of these videos (blank start/end cut off). */
  onTrim: (List<FileItem>) -> Unit = {},
  /** Review these videos one at a time, swiping to delete or keep. */
  onSwipe: ((String, List<FileItem>) -> Unit)? = null,
  onNavigateToCleanup: () -> Unit
) {
  val tabs = listOf(
    "Large" to FileCategory.LARGE_VIDEO,
    "Short clips" to FileCategory.SHORT_VIDEO,
    "Screen recordings" to FileCategory.SCREEN_RECORDING,
    "Dark" to FileCategory.DARK_VIDEO,
    "Copies" to FileCategory.VIDEO_COPY,
    "Trim" to FileCategory.TRIM_VIDEO,
    "Blurry" to FileCategory.BLURRY_VIDEO
  )
  var tab by remember(initialCategory) { mutableIntStateOf(tabs.indexOfFirst { it.second == initialCategory }.coerceAtLeast(0)) }
  val activeCategory = tabs[tab].second
  val inTab = files.filter { it.category == activeCategory }
  // "Came from" filter (Camera, WhatsApp, Telegram…): chips show only when the list mixes sources.
  var originFilter by remember(activeCategory) { mutableStateOf<String?>(null) }
  if (originFilter != null && inTab.none { it.origin == originFilter }) originFilter = null
  val videoFiles = inTab.filter { originFilter == null || it.origin == originFilter }
  val tabCategories = tabs.map { it.second }.toSet()
  val selectedCount = files.count { it.isSelected && it.category in tabCategories }
  val selectedBytes = files.filter { it.isSelected && it.category in tabCategories }.sumOf { it.fileSizeBytes }
  val totalBytes = videoFiles.sumOf { it.fileSizeBytes }

  var previewVideo by remember { mutableStateOf<FileItem?>(null) }
  val tips = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("storiq_tips", android.content.Context.MODE_PRIVATE)
  var compressDismissed by remember { mutableStateOf(tips.getStringSet(COMPRESS_DISMISSED, emptySet()).orEmpty().toSet()) }
  val clean = LocalCleanUi.current
  val currentPreviewVideo = files.find { it.id == previewVideo?.id } ?: previewVideo

  Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Header Bar
      if (clean) CleanTitleBar("Videos") {
        if (onSwipe != null && videoFiles.isNotEmpty()) IconButton(onClick = { onSwipe("Videos · ${tabs[tab].first}", videoFiles) }) {
          Icon(Icons.Default.Swipe, contentDescription = "Swipe to review")
        }
      } else Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("Videos", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (selectedCount > 0) {
          Badge(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
          ) {
            Text("$selectedCount selected", modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 11.sp)
          }
        }
      }

      if (clean) SlimTabs(tabs.map { it.first }, tab, { tab = it }, counts = tabs.map { (_, c) -> files.count { it.category == c } })
      else ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp, modifier = Modifier.fillMaxWidth()) {
        tabs.forEachIndexed { i, (title, cat) ->
          val n = files.count { it.category == cat }
          Tab(selected = tab == i, onClick = { tab = i }, text = { Text(if (n > 0) "$title ($n)" else title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp) })
        }
      }

      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
          .padding(horizontal = if (clean) 0.dp else 10.dp, vertical = if (clean) 2.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(if (clean) 0.dp else 8.dp)
      ) {
        // Clean layout: the count line below says it all; no banner.
        if (!clean) item {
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
                  videoFiles.isEmpty() -> "Nothing in this list. Nice and tidy!"
                  activeCategory == FileCategory.SHORT_VIDEO -> "${videoFiles.size} clips of 3 seconds or less (${Formatters.size(totalBytes)}) are usually accidental recordings."
                  activeCategory == FileCategory.SCREEN_RECORDING -> "${videoFiles.size} screen recordings use ${Formatters.size(totalBytes)}. Most are only needed once."
                  activeCategory == FileCategory.DARK_VIDEO -> "${videoFiles.size} videos (${Formatters.size(totalBytes)}) are almost black all through, likely recorded in a pocket or bag."
                  activeCategory == FileCategory.VIDEO_COPY -> "${videoFiles.size} videos (${Formatters.size(totalBytes)}) are second copies of a video you also have, often WhatsApp's smaller copy."
                  activeCategory == FileCategory.TRIM_VIDEO -> "${videoFiles.size} long videos start or end with blank seconds (dark or covered lens). Trim saves a copy without them."
                  activeCategory == FileCategory.BLURRY_VIDEO -> "${videoFiles.size} videos (${Formatters.size(totalBytes)}) look out of focus or shaken all the way through. Play each before deleting."
                  else -> "${videoFiles.size} videos over 100 MB use ${Formatters.size(totalBytes)}. Tap to play before deleting, or compress them in Optimize."
                },
                style = MaterialTheme.typography.bodySmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onTertiaryContainer
              )
            }
          }
        }

        if (!clean) item { OriginChips(inTab, originFilter) { originFilter = it } }

        run {
          // Smart suggestion: videos that would shrink by at least a third at the current quality.
          val canShrink = optimizable.map { it.id }.toSet()
          val worth = videoFiles.filter { it.id in canShrink }
            .associateWith { estimateSaving(it) }
            .filter { (f, s) -> s >= 20L * 1024 * 1024 && s * 3 >= f.fileSizeBytes }
          // Closed by the user: hidden until a video that wasn't on the list then is worth shrinking.
          val ids = worth.keys.map { it.id }.toSet()
          if (worth.isNotEmpty() && !(ids subsetOf compressDismissed)) item(key = "compress_tip") { Padded {
            CompressSuggestion(worth.size, worth.values.sum(),
              onClose = {
                compressDismissed = compressDismissed + ids
                tips.edit().putStringSet(COMPRESS_DISMISSED, compressDismissed).apply()
              }
            ) { onCompress(ids) }
          } }
          if (videoFiles.isNotEmpty()) {
            val selectAll: (Boolean) -> Unit = { on ->
              if (originFilter != null) videoFiles.filter { it.isSelected != on }.forEach { onToggleSelection(it.id) }
              else onSelectAll(activeCategory, on)
            }
            item {
              if (clean) ListCountRow(
                text = "${videoFiles.size} ${if (videoFiles.size == 1) "video" else "videos"} · ${Formatters.size(totalBytes)}",
                allSelected = videoFiles.all { it.isSelected }, onSelectAll = selectAll,
                hint = when (activeCategory) {
                  FileCategory.SHORT_VIDEO -> "3 seconds or less: usually recorded by accident"
                  FileCategory.SCREEN_RECORDING -> "Most are only needed once"
                  FileCategory.DARK_VIDEO -> "Almost black all through: play one to be sure"
                  FileCategory.VIDEO_COPY -> "Another copy of each is kept (the camera's, or the sharpest)"
                  FileCategory.TRIM_VIDEO -> "Select, then Trim to save copies without the blank parts"
                  FileCategory.BLURRY_VIDEO -> "Soft in every sampled frame: play one to be sure"
                  else -> "Over 100 MB each"
                },
                extra = { SourceDropdown(inTab, originFilter) { originFilter = it } }
              ) else SelectAllRow(
                label = if (originFilter != null) "Select every $originFilter video shown" else "Select every video in this list",
                allSelected = videoFiles.all { it.isSelected },
                onSelectAll = selectAll
              )
            }
          } else if (clean) item {
            Text(
              "Nothing in this list. Nice and tidy!", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(16.dp)
            )
          }
          items(videoFiles, key = { it.id }) { file ->
            VideoFileCard(
              file = file,
              saving = worth[file] ?: 0L,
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

    var sendList by remember { mutableStateOf<List<FileItem>?>(null) }
    sendList?.let { SendFilesSheet(it, onClose = { sendList = null }) }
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
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).padding(end = 6.dp)
          )
          TextButton(onClick = { sendList = files.filter { it.isSelected } }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text("Send", fontSize = 11.sp, color = MaterialTheme.colorScheme.onTertiaryContainer, maxLines = 1, softWrap = false)
          }
          if (activeCategory == FileCategory.TRIM_VIDEO) OutlinedButton(
            onClick = { onTrim(files.filter { it.isSelected && it.category == FileCategory.TRIM_VIDEO }) },
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
          ) { Text("Trim", fontSize = 11.sp, maxLines = 1, softWrap = false) }
          Button(
            onClick = onNavigateToCleanup,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            modifier = Modifier.testTag("videos_clean_btn")
          ) {
            Text("Clean Selected", fontSize = 11.sp, maxLines = 1, softWrap = false)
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
      SongPicture(file, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer)) {
        // A song with no cover: the still record (calls, recordings and tones keep their own icons).
        if (file.groupTag !in setOf(com.storiq.app.data.StorageScanner.AUDIO_CALL, com.storiq.app.data.StorageScanner.AUDIO_RECORDING, com.storiq.app.data.StorageScanner.AUDIO_TONE)) {
          RecordArt(Modifier.fillMaxSize())
        } else Icon(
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
  saving: Long = 0L,
  onToggle: () -> Unit,
  onPreview: () -> Unit
) {
  if (LocalCleanUi.current) {
    CleanFileRow(
      file, onOpen = onPreview, onToggle = onToggle, subtitle = fileLine(file),
      detail = listOfNotNull(file.resolution.ifBlank { null }, if (saving > 0) "Compress to save ~${Formatters.size(saving)}" else null).joinToString(" · "),
      checkColor = MaterialTheme.colorScheme.tertiary, testTag = "video_card_${file.id}"
    ) {
      Icon(Icons.Default.PlayCircle, contentDescription = "Play", tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(20.dp))
      if (file.duration.isNotBlank()) Surface(color = Color.Black.copy(alpha = 0.7f), shape = RoundedCornerShape(topStart = 6.dp), modifier = Modifier.align(Alignment.BottomEnd)) {
        Text(file.duration, fontSize = 8.sp, color = Color.White, modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp))
      }
    }
    return
  }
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
          text = fileLine(file),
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
          if (saving > 0) Text(
            text = "Compress · save ~${Formatters.size(saving)}  ",
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
          )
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

private const val COMPRESS_DISMISSED = "compress_dismissed"

private infix fun Set<String>.subsetOf(other: Set<String>) = other.containsAll(this)

/** "Compress N videos, save X": keeps the videos, only smaller (Optimize). Closable. */
@Composable
private fun CompressSuggestion(count: Int, bytes: Long, onClose: () -> Unit, onCompress: () -> Unit) {
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    modifier = Modifier.fillMaxWidth()
  ) {
    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Compress, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
      Spacer(Modifier.width(8.dp))
      Column(Modifier.weight(1f)) {
        Text("Keep them, just smaller", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Text(
          "Compressing $count video${if (count == 1) "" else "s"} would save about ${Formatters.size(bytes)} with little visible change.",
          fontSize = 10.sp, color = MaterialTheme.colorScheme.onPrimaryContainer
        )
      }
      Button(onClick = onCompress, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), shape = RoundedCornerShape(8.dp)) {
        Text("Compress", fontSize = 11.sp, maxLines = 1, softWrap = false)
      }
      IconButton(onClick = onClose, modifier = Modifier.size(28.dp)) {
        Icon(Icons.Default.Close, contentDescription = "Hide this suggestion", modifier = Modifier.size(16.dp),
          tint = MaterialTheme.colorScheme.onPrimaryContainer)
      }
    }
  }
}
