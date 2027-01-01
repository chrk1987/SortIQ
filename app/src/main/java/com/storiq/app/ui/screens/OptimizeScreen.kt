package com.storiq.app.ui.screens

import androidx.compose.foundation.BorderStroke
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.AppSettings
import com.storiq.app.data.CompressionLevel
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.OptimizeProgress
import com.storiq.app.data.OutputImageFormat
import com.storiq.app.ui.theme.categoryAccent
import com.storiq.app.ui.theme.categoryContainer

private enum class OptimizeTab(val title: String) { PHOTOS("Photos"), PNG("PNG"), GIF("GIF"), VIDEOS("Videos") }

@Composable
fun OptimizeScreen(
  items: List<FileItem>,
  settings: AppSettings,
  progress: OptimizeProgress?,
  hasScanned: Boolean,
  estimate: (FileItem) -> Long,
  onToggle: (String) -> Unit,
  onSelectAll: (videos: Boolean, select: Boolean, onlyMime: String?) -> Unit,
  onPhotoLevel: (CompressionLevel) -> Unit,
  onVideoLevel: (CompressionLevel) -> Unit,
  onFormat: (OutputImageFormat) -> Unit,
  onDeleteOriginals: (Boolean) -> Unit,
  onStart: () -> Unit,
  onCancel: () -> Unit,
  /** Shrinks every WhatsApp video at once. */
  onShrinkWhatsApp: (() -> Unit)? = null
) {
  var confirmWa by remember { mutableStateOf(false) }
  val waVideos = items.filter { it.isVideo && it.origin.startsWith("WhatsApp") }
  if (confirmWa && onShrinkWhatsApp != null) AlertDialog(
    onDismissRequest = { confirmWa = false },
    title = { Text("Shrink ${waVideos.size} WhatsApp videos?", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Text(
        "Each is made smaller at the \"${settings.videoLevel.displayName}\" setting and saved in Movies/StorIQ. " +
          (if (settings.deleteOriginalsAfterCompress) "The originals are then deleted (you confirm that)." else "The originals stay until you delete them.") +
          " It takes a while; you can keep using the phone.",
        fontSize = 13.sp
      )
    },
    confirmButton = { TextButton(onClick = { confirmWa = false; onShrinkWhatsApp() }) { Text("Shrink all", fontSize = 13.sp, maxLines = 1, softWrap = false) } },
    dismissButton = { TextButton(onClick = { confirmWa = false }) { Text("Cancel", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
  )
  var tab by rememberSaveable { mutableStateOf(OptimizeTab.PHOTOS) }
  val photos = items.filter { it.isImage && it.mimeType != "image/png" && it.mimeType != "image/gif" }
  val pngs = items.filter { it.mimeType == "image/png" }
  val gifs = items.filter { it.mimeType == "image/gif" }
  val videos = items.filter { it.isVideo }
  val list = when (tab) {
    OptimizeTab.PHOTOS -> photos
    OptimizeTab.PNG -> pngs
    OptimizeTab.GIF -> gifs
    OptimizeTab.VIDEOS -> videos
  }
  val selected = items.filter { it.isSelected }
  val selectedSaving = selected.sumOf(estimate)
  val totalSaving = items.sumOf(estimate)
  val clean = LocalCleanUi.current
  var showQuality by rememberSaveable { mutableStateOf(false) }

  Box(Modifier.fillMaxSize()) {
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = if (clean) 0.dp else 10.dp),
      verticalArrangement = Arrangement.spacedBy(if (clean) 0.dp else 8.dp)
    ) {
      if (clean) item {
        CleanTitleBar("Optimize")
        // Savings and the chosen quality, each on one line; the quality line opens the choices.
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.Compress, null, tint = categoryAccent(), modifier = Modifier.size(20.dp))
          Spacer(Modifier.width(10.dp))
          Column(Modifier.weight(1f)) {
            Text(if (hasScanned) "Up to ${Formatters.size(totalSaving)} can be saved" else "Run a scan from Home first", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text("${photos.size} photos · ${pngs.size} PNGs · ${videos.size} videos · kept, just smaller", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        val custom = settings.photoLevel != settings.videoLevel
        Row(
          Modifier.fillMaxWidth().clickable { showQuality = !showQuality }.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Icon(Icons.Default.Tune, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
          Spacer(Modifier.width(10.dp))
          Column(Modifier.weight(1f)) {
            Text(
              "Quality: " + if (custom) "Photos ${settings.photoLevel.simpleName} · Videos ${settings.videoLevel.simpleName}"
              else "${settings.photoLevel.simpleName} · ~${(settings.photoLevel.estPhotoSaving * 100).toInt()}% smaller",
              fontSize = 13.sp, fontWeight = FontWeight.SemiBold
            )
            Text(
              if (settings.deleteOriginalsAfterCompress) "Originals removed after compressing" else "Originals kept",
              fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
          Icon(if (showQuality) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (showQuality) "Hide quality choices" else "Change quality", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      } else item {
        Column(Modifier.padding(top = 8.dp, start = 4.dp)) {
          Text("Optimize & Compress", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
          Text(
            "Shrink photos & videos and keep them, instead of deleting.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
      }

      // Savings summary
      if (!clean) item {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = categoryContainer()),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Compress, null, tint = categoryAccent(), modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
              Text(
                if (hasScanned) "Up to ${Formatters.size(totalSaving)} can be saved" else "Run a scan from Home first",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
              )
              Text(
                "${photos.size} photos · ${pngs.size} PNGs · ${videos.size} videos at current settings",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }
      }

      // Quality settings: one simple choice; fine-grained controls live under "Advanced".
      if (!clean || showQuality) item { Padded {
        var advanced by rememberSaveable { mutableStateOf(false) }
        val custom = settings.photoLevel != settings.videoLevel
        Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("How much should we shrink?", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            CompressionLevel.entries.reversed().forEach { level ->
              QualityOption(
                level = level,
                selected = !custom && settings.photoLevel == level,
                onClick = { onPhotoLevel(level); onVideoLevel(level) }
              )
            }

            // Delete originals: an important choice, kept visible.
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onDeleteOriginals(!settings.deleteOriginalsAfterCompress) }
                .padding(top = 4.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(Modifier.weight(1f)) {
                Text("Remove originals after compressing", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(
                  if (settings.deleteOriginalsAfterCompress) "On: only the smaller copy is kept. Android asks you to confirm."
                  else "Off: you keep both. The smaller copy is saved to Pictures/StorIQ or Movies/StorIQ.",
                  fontSize = 10.sp, lineHeight = 13.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
              Spacer(Modifier.width(8.dp))
              com.storiq.app.ui.components.AppSwitch(checked = settings.deleteOriginalsAfterCompress, onCheckedChange = onDeleteOriginals)
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { advanced = !advanced }
                .padding(vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.Default.Tune, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                "Advanced" + if (custom || settings.imageFormat != OutputImageFormat.JPEG) " · customised" else "",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
              )
              Icon(
                if (advanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
              )
            }
            if (advanced) {
              Text("Set photos and videos separately", fontSize = 10.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
              SegmentedPicker("Photos", CompressionLevel.entries, settings.photoLevel, { it.simpleName }, onPhotoLevel)
              SegmentedPicker("Videos", CompressionLevel.entries, settings.videoLevel, { it.simpleName }, onVideoLevel)
              val formats = OutputImageFormat.entries.filter { it != OutputImageFormat.HEIC || com.storiq.app.data.MediaOptimizer.heicSupported() }
              SegmentedPicker("Save photos as", formats, settings.imageFormat, { it.ext.uppercase().replace("JPG", "JPEG") }, onFormat)
              Text(
                when (settings.imageFormat) {
                  OutputImageFormat.JPEG -> "Opens everywhere. Camera details and location are kept."
                  OutputImageFormat.WEBP -> "About 25% smaller than JPEG. A few older apps can't open WebP."
                  OutputImageFormat.HEIC -> "About 40% smaller than JPEG, same look. The date is kept; location and camera details aren't copied."
                },
                fontSize = 10.sp, lineHeight = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
              Text(
                "Photos: up to ${settings.photoLevel.maxImageEdge} px · Videos: ${settings.videoLevel.videoHeight}p",
                fontSize = 10.sp, lineHeight = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }
      } }

      item { Padded { MotionPhotosCard(hasScanned) } }

      // Tabs
      if (clean) item {
        SlimTabs(OptimizeTab.entries.map { it.title }, tab.ordinal, { tab = OptimizeTab.entries[it] }, counts = listOf(photos.size, pngs.size, gifs.size, videos.size))
      } else item {
        TabRow(selectedTabIndex = tab.ordinal, modifier = Modifier.fillMaxWidth()) {
          OptimizeTab.entries.forEach { t ->
            val n = when (t) { OptimizeTab.PHOTOS -> photos.size; OptimizeTab.PNG -> pngs.size; OptimizeTab.GIF -> gifs.size; OptimizeTab.VIDEOS -> videos.size }
            Tab(
              selected = tab == t,
              onClick = { tab = t },
              selectedContentColor = MaterialTheme.colorScheme.primary,
              unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
              text = { Text(if (n > 0) "${t.title} ($n)" else t.title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp) }
            )
          }
        }
      }

      if (tab == OptimizeTab.VIDEOS && onShrinkWhatsApp != null && waVideos.size > 1 && progress == null) {
        item {
          Card(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
          ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text("WhatsApp videos: ${waVideos.size} · ${Formatters.size(waVideos.sumOf { it.fileSizeBytes })}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Shrink them all in one go, saves about ${Formatters.size(waVideos.sumOf(estimate))}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              TextButton(onClick = { confirmWa = true }) { Text("Shrink all", fontSize = 12.sp, maxLines = 1, softWrap = false) }
            }
          }
        }
      }
      if (list.isNotEmpty()) {
        item {
          val label = when (tab) {
            OptimizeTab.PHOTOS -> "Photos over 1.5 MB"
            OptimizeTab.PNG -> "PNG images (often screenshots) convert very well"
            OptimizeTab.GIF -> "GIFs become short MP4 videos, usually 85% smaller"
            OptimizeTab.VIDEOS -> "Videos over 30 MB · re-encoded to H.264"
          }
          val selectAll: (Boolean) -> Unit = { onSelectAll(tab == OptimizeTab.VIDEOS, it, when (tab) { OptimizeTab.PNG -> "image/png"; OptimizeTab.GIF -> "image/gif"; else -> null }) }
          if (clean) ListCountRow(
            text = "${list.size} ${when (tab) { OptimizeTab.PHOTOS -> "photos"; OptimizeTab.PNG -> "PNGs"; OptimizeTab.GIF -> "GIFs"; OptimizeTab.VIDEOS -> "videos" }} · saves about ${Formatters.size(list.sumOf(estimate))}",
            allSelected = list.all { it.isSelected }, onSelectAll = selectAll, hint = label
          ) else SelectAllRow(label = label, allSelected = list.all { it.isSelected }, onSelectAll = selectAll)
        }
      } else {
        item {
          Text(
            if (hasScanned) "Nothing to optimise here." else "Scan your storage to find files to compress.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp)
          )
        }
      }

      items(list, key = { it.id }) { f -> OptimizeRow(f, estimate(f), onToggle) }

      item { Spacer(Modifier.height(if (selected.isNotEmpty()) 64.dp else 8.dp)) }
    }

    if (selected.isNotEmpty()) {
      Surface(
        tonalElevation = 6.dp,
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .padding(10.dp)
      ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            Text("${selected.size} selected", fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text("Saves about ${Formatters.size(selectedSaving)}", fontSize = 10.sp, lineHeight = 13.sp)
          }
          Button(onClick = onStart, shape = RoundedCornerShape(8.dp)) { Text("Compress", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        }
      }
    }

    if (progress != null) {
      AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Default.Compress, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Compressing ${progress.done + 1} of ${progress.total}") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LinearProgressIndicator(progress = { progress.fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text(progress.label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            Text("Videos take a while. Keep StorIQ open.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text("Stop", maxLines = 1, softWrap = false) } }
      )
    }
  }
}

private val CompressionLevel.simpleName: String
  get() = when (this) {
    CompressionLevel.LOW -> "Small"
    CompressionLevel.MEDIUM -> "Balanced"
    CompressionLevel.HIGH -> "Best"
  }

/** One selectable preset with plain-language guidance. */
@Composable
private fun QualityOption(level: CompressionLevel, selected: Boolean, onClick: () -> Unit) {
  val (title, hint) = when (level) {
    CompressionLevel.HIGH -> "Best quality" to "Looks like the original. Good for printing or editing."
    CompressionLevel.MEDIUM -> "Balanced" to "Looks the same on your phone, much smaller."
    CompressionLevel.LOW -> "Save most space" to "Fine for sharing and social media."
  }
  val accent = MaterialTheme.colorScheme.primary
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(if (selected) accent.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
      .then(if (selected) Modifier.border(1.dp, accent, RoundedCornerShape(10.dp)) else Modifier)
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    RadioButton(selected = selected, onClick = onClick, modifier = Modifier.size(28.dp))
    Spacer(Modifier.width(6.dp))
    Column(Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
        if (level == CompressionLevel.MEDIUM) {
          Spacer(Modifier.width(6.dp))
          Text(
            "Recommended",
            fontSize = 9.sp, lineHeight = 12.sp,
            fontWeight = FontWeight.Bold,
            color = accent,
            modifier = Modifier
              .clip(RoundedCornerShape(4.dp))
              .background(accent.copy(alpha = 0.15f))
              .padding(horizontal = 5.dp, vertical = 1.dp)
          )
        }
        Spacer(Modifier.weight(1f))
        Text(
          "~${(level.estPhotoSaving * 100).toInt()}% smaller",
          fontSize = 10.sp, lineHeight = 13.sp,
          fontWeight = FontWeight.SemiBold,
          color = categoryAccent()
        )
      }
      Text(hint, fontSize = 10.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** Label + full-width segmented control; compact height so rows sit close together. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> SegmentedPicker(label: String, options: List<T>, current: T, name: (T) -> String, onPick: (T) -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(label, modifier = Modifier.width(60.dp), style = MaterialTheme.typography.bodySmall)
    SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f).height(36.dp)) {
      options.forEachIndexed { i, opt ->
        SegmentedButton(
          selected = opt == current,
          onClick = { onPick(opt) },
          shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
          icon = {},
          label = { Text(name(opt), fontSize = 12.sp, maxLines = 1) }
        )
      }
    }
  }
}

@Composable
private fun OptimizeRow(file: FileItem, saving: Long, onToggle: (String) -> Unit) {
  if (LocalCleanUi.current) {
    CleanFileRow(
      file, onOpen = { onToggle(file.id) }, onToggle = { onToggle(file.id) },
      subtitle = listOf(file.fileSize, file.resolution, file.duration).filter { it.isNotBlank() }.joinToString(" · "),
      detail = "≈ saves ${Formatters.size(saving)}", detailColor = categoryAccent()
    )
    return
  }
  Card(
    shape = RoundedCornerShape(12.dp),
    border = if (file.isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    modifier = Modifier
      .fillMaxWidth()
      .clickable { onToggle(file.id) }
  ) {
    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(
        Modifier
          .size(52.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(MaterialTheme.colorScheme.surfaceVariant)
      ) { FileThumbnail(file, Modifier.fillMaxSize()) }
      Spacer(Modifier.width(10.dp))
      Column(Modifier.weight(1f)) {
        Text(file.title, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
          listOf(file.fileSize, file.resolution, file.duration).filter { it.isNotBlank() }.joinToString(" · "),
          fontSize = 10.sp, lineHeight = 13.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text("≈ saves ${Formatters.size(saving)}", fontSize = 10.sp, lineHeight = 13.sp, color = categoryAccent(), fontWeight = FontWeight.SemiBold)
      }
      Checkbox(checked = file.isSelected, onCheckedChange = { onToggle(file.id) })
    }
  }
}

/**
 * Motion photos: the short video inside each "live" photo can be removed, keeping the photo itself.
 * Found on request (reads the start of each camera photo once), changed only after a confirmation.
 */
@Composable
private fun MotionPhotosCard(hasScanned: Boolean) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val scope = rememberCoroutineScope()
  var found by remember { mutableStateOf<List<com.storiq.app.data.MotionPhotos.Found>?>(null) }
  var progress by remember { mutableStateOf<String?>(null) }
  var confirm by remember { mutableStateOf(false) }
  val bytes = found.orEmpty().sumOf { it.videoBytes }
  fun look() {
    progress = "Looking at camera photos…"
    scope.launch {
      found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
          com.storiq.app.data.MotionPhotos.find(context) { done, total ->
            progress = "Looking at camera photos… $done of $total"
          }
        }.getOrDefault(emptyList())
      }
      progress = null
    }
  }
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.MotionPhotosOn, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
          Text("Motion photos", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
          Text(
            progress ?: found?.let {
              if (it.isEmpty()) "No motion photos found in the camera folder."
              else "${it.size} photos carry a short video · ${Formatters.size(bytes)}"
            } ?: "Live photos hide a 2–3 second video. Remove it and keep the photo.",
            fontSize = 10.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        val list = found
        if (progress != null) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        else if (list == null) TextButton(onClick = { look() }, enabled = hasScanned) { Text("Find", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        else if (list.isNotEmpty()) TextButton(onClick = {
          if (com.storiq.app.data.MotionPhotos.canWrite()) confirm = true
          else runCatching {
            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:${context.packageName}")))
          }
        }) { Text(if (com.storiq.app.data.MotionPhotos.canWrite()) "Save ${Formatters.size(bytes)}" else "Allow access", fontSize = 12.sp) }
      }
    }
  }
  if (confirm) AlertDialog(
    onDismissRequest = { confirm = false },
    title = { Text("Remove the moving part?", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Text(
        "${found.orEmpty().size} photos stay exactly as they are, in the same place. Only the short video inside each is removed, " +
          "so they won't move in the gallery any more. This can't be undone.",
        fontSize = 13.sp
      )
    },
    confirmButton = {
      TextButton(onClick = {
        confirm = false
        val list = found.orEmpty()
        progress = "Removing videos…"
        scope.launch {
          var saved = 0L; var done = 0
          kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            list.forEachIndexed { i, f ->
              val s = com.storiq.app.data.MotionPhotos.strip(context, f)
              if (s > 0) { saved += s; done++ }
              progress = "Removing videos… ${i + 1} of ${list.size}"
            }
          }
          progress = null
          found = list.filter { f -> java.io.File(f.path).let { it.exists() && it.length() == f.item.fileSizeBytes } }
          android.widget.Toast.makeText(
            context, "Saved ${Formatters.size(saved)} from $done photos" + if (done < list.size) " · ${list.size - done} couldn't be changed" else "",
            android.widget.Toast.LENGTH_LONG
          ).show()
        }
      }) { Text("Remove", fontSize = 13.sp, maxLines = 1, softWrap = false) }
    },
    dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
  )
}
