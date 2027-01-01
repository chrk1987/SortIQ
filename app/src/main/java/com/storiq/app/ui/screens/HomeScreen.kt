package com.storiq.app.ui.screens

import androidx.compose.foundation.combinedClickable

import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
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
import com.storiq.app.data.MediaAccess
import com.storiq.app.data.ScanProgress
import com.storiq.app.data.StorageSummary
import com.storiq.app.ui.theme.categoryAccent

@Composable
fun HomeScreen(
  summary: StorageSummary,
  files: List<FileItem>,
  isScanning: Boolean,
  scanProgress: ScanProgress = ScanProgress("", 0f),
  mediaAccess: MediaAccess = MediaAccess.FULL,
  allFilesAccess: Boolean = false,
  onStartScan: () -> Unit,
  onRequestFullAccess: () -> Unit = {},
  onRequestAllFilesAccess: () -> Unit = {},
  onNavigateToCategory: (FileCategory) -> Unit,
  onNavigateToCloud: () -> Unit,
  onNavigateToOptimize: () -> Unit = {},
  onNavigateToDrive: () -> Unit = {},
  /** Every file on the phone by type and format. */
  onOpenAllFiles: () -> Unit = {},
  optimizableCount: Int = 0,
  driveLinked: Boolean = false,
  volumes: List<com.storiq.app.data.StorageVolumeInfo> = emptyList(),
  onNavigateToVolume: (com.storiq.app.data.StorageVolumeInfo) -> Unit = {},
  onNavigateToCleanup: () -> Unit,
  /** Pick the safest files to free this many bytes, then open the review. */
  onSpaceGoal: (Long) -> Unit = {},
  onNavigateToAi: (String) -> Unit = {},
  onNavigateToInsights: () -> Unit = {},
  onClearCache: () -> Unit = {},
  waSorting: Pair<Int, Int>? = null,
  /** One search for songs, lyrics, files and words in files. */
  onOpenSearch: () -> Unit = {},
  /** Review these files one at a time, swiping to delete or keep. */
  onSwipe: (String, List<FileItem>) -> Unit = { _, _ -> },
  onToggleSelection: (String) -> Unit
) {
  val selectedFiles = files.filter { it.isSelected }
  val totalSelectedSize = selectedFiles.sumOf { it.fileSizeBytes }
  val selectedSizeStr = Formatters.size(totalSelectedSize)
  val usedPercent = summary.usedFraction
  fun catFiles(c: FileCategory) = files.filter { it.category == c }
  fun catSize(c: FileCategory) = Formatters.size(catFiles(c).sumOf { it.fileSizeBytes })
  fun groupCount(c: FileCategory) = catFiles(c).map { it.groupTag }.distinct().size
  // Review-only checks are hidden after a scan when they found nothing; listed once as "also checked".
  fun shows(cats: List<FileCategory>) = !summary.hasScanned || cats.any { c -> files.any { it.category == c } }
  val emptyChecks = if (!summary.hasScanned) emptyList() else listOf(
    "dark photos" to listOf(FileCategory.DARK_PHOTO),
    "overexposed" to listOf(FileCategory.OVEREXPOSED),
    "low-res" to listOf(FileCategory.LOW_RES),
    "finger over lens" to listOf(FileCategory.FINGER_PHOTO),
    "hazy" to listOf(FileCategory.HAZY_PHOTO),
    "eyes closed" to listOf(FileCategory.EYES_CLOSED),
    "screen photos" to listOf(FileCategory.SCREEN_PHOTO),
    "floor shots" to listOf(FileCategory.FLOOR_SHOT),
    "smaller copies" to listOf(FileCategory.RESIZED_COPY),
    "edited copies" to listOf(FileCategory.EDITED_COPY),
    "dark videos" to listOf(FileCategory.DARK_VIDEO),
    "video copies" to listOf(FileCategory.VIDEO_COPY),
    "videos to trim" to listOf(FileCategory.TRIM_VIDEO),
    "blurry videos" to listOf(FileCategory.BLURRY_VIDEO),
    "hidden app media" to listOf(FileCategory.HIDDEN_APP_MEDIA),
    "thumbnail cache" to listOf(FileCategory.THUMB_CACHE),
    "one-time screenshots" to listOf(FileCategory.ONE_TIME_SHOT),
    "ID card photos" to listOf(FileCategory.ID_PHOTO),
    "tilted photos" to listOf(FileCategory.TILTED_PHOTO),
    "grainy photos" to listOf(FileCategory.GRAINY_PHOTO),
    "expired tickets" to listOf(FileCategory.EXPIRED_TICKET),
    "other apps" to listOf(FileCategory.OTHER_APPS_MEDIA),
    "documents" to listOf(FileCategory.DOCUMENT_PHOTO),
    "memes" to listOf(FileCategory.MEME_TEXT),
    "product photos" to listOf(FileCategory.PRODUCT_PHOTO),
    "short clips" to listOf(FileCategory.SHORT_VIDEO, FileCategory.SCREEN_RECORDING)
  ).filter { !shows(it.second) }.map { it.first }

  val clean = LocalCleanUi.current
  Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = if (clean) 0.dp else 10.dp),
      verticalArrangement = Arrangement.spacedBy(if (clean) 0.dp else 8.dp)
    ) {
      if (clean) item {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          Text("StorIQ", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
          IconButton(onClick = onOpenSearch, modifier = Modifier.testTag("home_search")) { Icon(Icons.Default.Search, contentDescription = "Search everything", modifier = Modifier.size(20.dp)) }
          // Scan sits in the title bar; while scanning it shows how far it has got.
          if (isScanning) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(6.dp))
            Text("${(scanProgress.fraction * 100).toInt()}%", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          } else TextButton(onClick = onStartScan, modifier = Modifier.height(36.dp).testTag("scan_storage_btn")) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(if (summary.hasScanned) "Scan" else "Scan now", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
          }
        }
      } else item {
        Spacer(modifier = Modifier.height(6.dp))
        // Header
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text(
              text = "StorIQ",
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.primary
            )
            Text(
              text = "Smart storage. Smarter memories.",
              style = MaterialTheme.typography.bodySmall,
              fontSize = 10.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
          Spacer(Modifier.weight(1f))
          IconButton(onClick = onOpenSearch) { Icon(Icons.Default.Search, contentDescription = "Search everything", modifier = Modifier.size(20.dp)) }
          Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(34.dp)
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                Icons.Default.Memory,
                contentDescription = "Storage Status",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
              )
            }
          }
        }
      }

      // Storage overview: headline + one stacked bar + compact scan action (no ring, no repeated numbers).
      if (clean) item {
        CleanStorageSummary(summary, isScanning, scanProgress, onNavigateToInsights)
      } else item { Padded {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text("Phone storage", fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                  buildString {
                    append("${(usedPercent * 100).toInt()}% used · ")
                    append("${Formatters.gb(summary.usedBytes)} of ${Formatters.gb(summary.totalBytes)} · ")
                    append("${Formatters.gb(summary.freeBytes)} free")
                  },
                  fontSize = 11.sp,
                  lineHeight = 14.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
              Spacer(Modifier.width(8.dp))
              FilledTonalButton(
                onClick = onStartScan,
                enabled = !isScanning,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.height(32.dp).testTag("scan_storage_btn")
              ) {
                if (isScanning) {
                  CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                  Spacer(Modifier.width(6.dp))
                  Text("${(scanProgress.fraction * 100).toInt()}%", fontSize = 12.sp)
                } else {
                  Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                  Spacer(Modifier.width(4.dp))
                  Text(if (summary.hasScanned) "Scan" else "Scan now", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
              }
            }

            if (summary.hasScanned) {
              StorageBreakdownBar(summary = summary, onClick = onNavigateToInsights)
            } else {
              LinearProgressIndicator(
                progress = { usedPercent },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                drawStopIndicator = {},
                gapSize = 0.dp
              )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(14.dp))
              Spacer(Modifier.width(6.dp))
              Text(
                when {
                  isScanning -> scanProgress.stage.ifBlank { "Analysing…" }
                  !summary.hasScanned -> "Scan to find duplicates, blurry shots & junk"
                  else -> "${Formatters.size(summary.potentialCleanupBytes)} can be cleaned safely · Scanned ${Formatters.dateTime(summary.lastScanMillis)}"
                },
                fontSize = 10.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }
      } }

      item { PhoneHealthCard(onClearCache = onClearCache) }
      if (summary.hasScanned) item { SpaceGoalCard(files, onSpaceGoal) }
      if (summary.hasScanned) item { WeekSwipeCard(files, onSwipe) }
      if (summary.hasScanned) item { LearnedCleanCard(files) }
      item { OnThisDayCard(reload = summary.lastScanMillis) }
      item { TripsCard(reload = summary.lastScanMillis) }
      if (summary.hasScanned) item { YearVideoCard(files, reload = summary.lastScanMillis) }

      if (mediaAccess == MediaAccess.PARTIAL) {
        item { Padded {
          AccessBanner(
            title = "Limited photo access",
            body = "StorIQ can only see the photos you selected. Allow full access to find all duplicates.",
            action = "Allow all",
            onClick = onRequestFullAccess
          )
        } }
      }

      // Category breakdown header
      if (clean) item { SectionLabel("Clean up") } else item {
        Text(
          text = "Storage Categories & Cleanup",
          style = MaterialTheme.typography.titleMedium,
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(top = 2.dp)
        )
      }

      // Category Cards Grid / List (Compact)
      item {
        Column(verticalArrangement = Arrangement.spacedBy(if (clean) 0.dp else 6.dp)) {
          val duplicatesCount = files.count { it.category == FileCategory.DUPLICATE }
          val similarCount = files.count { it.category == FileCategory.SIMILAR }
          val blurryCount = files.count { it.category == FileCategory.BLURRY }
          val screenshotsCount = files.count { it.category == FileCategory.SCREENSHOT }
          val largeVideosCount = files.count { it.category == FileCategory.LARGE_VIDEO }

          val downloadsCount = files.count { it.category == FileCategory.DOWNLOADS_CACHE }

          CategoryCard(
            title = "All Files",
            subtitle = "Photos, videos, audio, documents & more by format · duplicates, new, large",
            sizeText = Formatters.size(summary.usedBytes),
            icon = Icons.Default.FolderOpen,
            accentColor = categoryAccent(),
            onClick = onOpenAllFiles
          )

          // Unique services keep their own brand colour; storage locations appear only while mounted.
          CategoryCard(
            title = "WhatsApp Media",
            subtitle = waSorting?.let { (d, t) -> "Sorting photos on your phone… $d / $t" } ?: run {
              val wa = catFiles(FileCategory.WHATSAPP_MEDIA)
              val junk = wa.filter { it.bucket != null }
              if (junk.isEmpty()) "${wa.size} photos, videos & voice notes"
              else "${wa.size} files · ${junk.size} likely junk (${Formatters.size(junk.sumOf { it.fileSizeBytes })})"
            },
            sizeText = Formatters.size(summary.whatsappBytes),
            icon = Icons.AutoMirrored.Filled.Chat,
            accentColor = com.storiq.app.ui.theme.ServiceColors.WhatsApp,
            onClick = { onNavigateToCategory(FileCategory.WHATSAPP_MEDIA) }
          )

          CategoryCard(
            title = "Google Drive",
            subtitle = if (driveLinked) "Duplicates & large files in your Drive" else "Tap to link and clean your cloud storage",
            sizeText = if (driveLinked) "Linked" else "Link",
            icon = Icons.Default.CloudQueue,
            accentColor = com.storiq.app.ui.theme.ServiceColors.GoogleDrive,
            onClick = onNavigateToDrive
          )

          // Phone storage is the overview card above; only removable SD / USB volumes get a card here.
          volumes.filter { it.kind != com.storiq.app.data.VolumeKind.INTERNAL }.forEach { v ->
            val media = v.mediaVolume?.let { summary.mediaBytesByVolume[it] } ?: 0L
            val usedPct = if (v.totalBytes > 0) ((1f - v.freeBytes.toFloat() / v.totalBytes) * 100).toInt() else 0
            CategoryCard(
              title = when (v.kind) {
                com.storiq.app.data.VolumeKind.INTERNAL -> "Phone Storage"
                com.storiq.app.data.VolumeKind.SD_CARD -> "SD Card"
                com.storiq.app.data.VolumeKind.USB -> "USB / OTG Drive"
              },
              subtitle = (if (media > 0) "${Formatters.size(media)} media · " else "") +
                "${Formatters.gb(v.freeBytes)} free of ${Formatters.gb(v.totalBytes)}",
              sizeText = "$usedPct% used",
              icon = when (v.kind) {
                com.storiq.app.data.VolumeKind.INTERNAL -> Icons.Default.PhoneAndroid
                com.storiq.app.data.VolumeKind.SD_CARD -> Icons.Default.SdStorage
                com.storiq.app.data.VolumeKind.USB -> Icons.Default.Usb
              },
              accentColor = MaterialTheme.colorScheme.primary,
              onClick = { onNavigateToVolume(v) }
            )
          }

          CategoryCard(
            title = "Duplicate Photos",
            subtitle = "${groupCount(FileCategory.DUPLICATE)} exact duplicate groups ($duplicatesCount files)",
            sizeText = catSize(FileCategory.DUPLICATE),
            icon = Icons.Default.FileCopy,
            accentColor = categoryAccent(),
            onClick = { onNavigateToCategory(FileCategory.DUPLICATE) }
          )

          CategoryCard(
            title = "Similar Photos & Bursts",
            subtitle = "$similarCount burst & repeated shots in ${groupCount(FileCategory.SIMILAR)} sets",
            sizeText = catSize(FileCategory.SIMILAR),
            icon = Icons.Default.BurstMode,
            accentColor = categoryAccent(),
            onClick = { onNavigateToCategory(FileCategory.SIMILAR) }
          )


          CategoryCard(
            title = "Downloads & Unused APKs",
            subtitle = if (allFilesAccess) "$downloadsCount installers, archives & large downloads" else "Tap to enable Downloads scanning",
            sizeText = if (allFilesAccess) catSize(FileCategory.DOWNLOADS_CACHE) else "Enable",
            icon = Icons.Default.Download,
            accentColor = categoryAccent(),
            onClick = { if (allFilesAccess) onNavigateToCategory(FileCategory.DOWNLOADS_CACHE) else onRequestAllFilesAccess() }
          )

          CategoryCard(
            title = "Large Old Files",
            subtitle = if (allFilesAccess) "${files.count { it.category == FileCategory.LARGE_OLD_FILE }} files over 50 MB untouched for 6+ months" else "Tap to enable: backups, archives & documents",
            sizeText = if (allFilesAccess) catSize(FileCategory.LARGE_OLD_FILE) else "Enable",
            icon = Icons.Default.Inventory2,
            accentColor = categoryAccent(),
            onClick = { if (allFilesAccess) onNavigateToCategory(FileCategory.LARGE_OLD_FILE) else onRequestAllFilesAccess() }
          )

          CategoryCard(
            title = "Blurry & Out of Focus",
            subtitle = "$blurryCount blurry or out-of-focus images",
            sizeText = catSize(FileCategory.BLURRY),
            icon = Icons.Default.BlurOn,
            accentColor = categoryAccent(),
            onClick = { onNavigateToCategory(FileCategory.BLURRY) }
          )

          CategoryCard(
            title = "Screenshots",
            subtitle = "$screenshotsCount screenshots",
            sizeText = catSize(FileCategory.SCREENSHOT),
            icon = Icons.Default.Screenshot,
            accentColor = categoryAccent(),
            onClick = { onNavigateToCategory(FileCategory.SCREENSHOT) }
          )

          CategoryCard(
            title = "Large Videos",
            subtitle = "$largeVideosCount heavy video files (>100 MB)",
            sizeText = catSize(FileCategory.LARGE_VIDEO),
            icon = Icons.Default.VideoFile,
            accentColor = categoryAccent(),
            onClick = { onNavigateToCategory(FileCategory.LARGE_VIDEO) }
          )

          if (shows(listOf(FileCategory.DARK_PHOTO))) {
            CategoryCard(
              title = "Dark & Accidental Photos",
              subtitle = "${catFiles(FileCategory.DARK_PHOTO).size} pocket shots & covered-lens photos",
              sizeText = catSize(FileCategory.DARK_PHOTO),
              icon = Icons.Default.Brightness2,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.DARK_PHOTO) }
            )
          }

          if (shows(listOf(FileCategory.OVEREXPOSED))) {
            CategoryCard(
              title = "Overexposed & Blank Photos",
              subtitle = "${catFiles(FileCategory.OVEREXPOSED).size} almost-white, flash-glare shots",
              sizeText = catSize(FileCategory.OVEREXPOSED),
              icon = Icons.Default.WbSunny,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.OVEREXPOSED) }
            )
          }

          if (shows(listOf(FileCategory.FINGER_PHOTO))) {
            CategoryCard(
              title = "Finger Over the Lens",
              subtitle = "${catFiles(FileCategory.FINGER_PHOTO).size} photos with a finger in the corner",
              sizeText = catSize(FileCategory.FINGER_PHOTO),
              icon = Icons.Default.PanTool,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.FINGER_PHOTO) }
            )
          }

          if (shows(listOf(FileCategory.HAZY_PHOTO))) {
            CategoryCard(
              title = "Hazy & Washed-Out Photos",
              subtitle = "${catFiles(FileCategory.HAZY_PHOTO).size} foggy, smudged-lens shots",
              sizeText = catSize(FileCategory.HAZY_PHOTO),
              icon = Icons.Default.Cloud,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.HAZY_PHOTO) }
            )
          }

          if (shows(listOf(FileCategory.ID_PHOTO))) {
            CategoryCard(
              title = "ID Card Photos",
              subtitle = "${catFiles(FileCategory.ID_PHOTO).size} Aadhaar, PAN, passport or card photos · hide them in the vault",
              sizeText = catSize(FileCategory.ID_PHOTO),
              icon = Icons.Default.Badge,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.ID_PHOTO) }
            )
          }

          if (shows(listOf(FileCategory.TILTED_PHOTO))) {
            CategoryCard(
              title = "Tilted Photos",
              subtitle = "${catFiles(FileCategory.TILTED_PHOTO).size} leaning horizons or walls · save straightened copies",
              sizeText = catSize(FileCategory.TILTED_PHOTO),
              icon = Icons.Default.Rotate90DegreesCcw,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.TILTED_PHOTO) }
            )
          }

          if (shows(listOf(FileCategory.GRAINY_PHOTO))) {
            CategoryCard(
              title = "Grainy Night Photos",
              subtitle = "${catFiles(FileCategory.GRAINY_PHOTO).size} dark shots full of noise",
              sizeText = catSize(FileCategory.GRAINY_PHOTO),
              icon = Icons.Default.Grain,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.GRAINY_PHOTO) }
            )
          }

          if (shows(listOf(FileCategory.EXPIRED_TICKET))) {
            CategoryCard(
              title = "Expired Tickets",
              subtitle = "${catFiles(FileCategory.EXPIRED_TICKET).size} train, bus, flight or event tickets already used",
              sizeText = catSize(FileCategory.EXPIRED_TICKET),
              icon = Icons.Default.ConfirmationNumber,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.EXPIRED_TICKET) }
            )
          }

          if (shows(listOf(FileCategory.ONE_TIME_SHOT))) {
            CategoryCard(
              title = "One-Time Screenshots",
              subtitle = "${catFiles(FileCategory.ONE_TIME_SHOT).size} OTPs, payments and delivery updates",
              sizeText = catSize(FileCategory.ONE_TIME_SHOT),
              icon = Icons.Default.Sms,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.ONE_TIME_SHOT) }
            )
          }

          if (shows(listOf(FileCategory.EDITED_COPY))) {
            CategoryCard(
              title = "Edited Copies",
              subtitle = "${catFiles(FileCategory.EDITED_COPY).size} cropped or filtered versions next to the original",
              sizeText = catSize(FileCategory.EDITED_COPY),
              icon = Icons.Default.AutoFixHigh,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.EDITED_COPY) }
            )
          }

          if (shows(listOf(FileCategory.EYES_CLOSED))) {
            CategoryCard(
              title = "Eyes Closed",
              subtitle = "${catFiles(FileCategory.EYES_CLOSED).size} photos where someone blinked",
              sizeText = catSize(FileCategory.EYES_CLOSED),
              icon = Icons.Default.VisibilityOff,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.EYES_CLOSED) }
            )
          }

          if (shows(listOf(FileCategory.SCREEN_PHOTO))) {
            CategoryCard(
              title = "Photos of Screens",
              subtitle = "${catFiles(FileCategory.SCREEN_PHOTO).size} pictures of a monitor, TV or laptop",
              sizeText = catSize(FileCategory.SCREEN_PHOTO),
              icon = Icons.Default.Tv,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.SCREEN_PHOTO) }
            )
          }

          if (shows(listOf(FileCategory.FLOOR_SHOT))) {
            CategoryCard(
              title = "Floor & Ceiling Shots",
              subtitle = "${catFiles(FileCategory.FLOOR_SHOT).size} pictures of only a floor, ceiling or wall",
              sizeText = catSize(FileCategory.FLOOR_SHOT),
              icon = Icons.Default.CropFree,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.FLOOR_SHOT) }
            )
          }

          if (shows(listOf(FileCategory.RESIZED_COPY))) {
            CategoryCard(
              title = "Smaller Copies",
              subtitle = "${catFiles(FileCategory.RESIZED_COPY).size} photos also kept at a bigger size",
              sizeText = catSize(FileCategory.RESIZED_COPY),
              icon = Icons.Default.PhotoSizeSelectSmall,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.RESIZED_COPY) }
            )
          }

          if (shows(listOf(FileCategory.LOW_RES))) {
            CategoryCard(
              title = "Low-Resolution Images",
              subtitle = "${catFiles(FileCategory.LOW_RES).size} tiny images, thumbnails & saved web pictures",
              sizeText = catSize(FileCategory.LOW_RES),
              icon = Icons.Default.PhotoSizeSelectSmall,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.LOW_RES) }
            )
          }

          if (shows(listOf(FileCategory.OTHER_APPS_MEDIA))) {
            CategoryCard(
              title = "Telegram, Instagram & Other Apps",
              subtitle = run {
                val apps = catFiles(FileCategory.OTHER_APPS_MEDIA).map { it.groupTag.substringBeforeLast(' ') }.distinct()
                if (apps.isEmpty()) "Media saved by social & messaging apps"
                else "${catFiles(FileCategory.OTHER_APPS_MEDIA).size} files from ${apps.take(3).joinToString(", ")}"
              },
              sizeText = catSize(FileCategory.OTHER_APPS_MEDIA),
              icon = Icons.Default.Apps,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.OTHER_APPS_MEDIA) }
            )
          }

          // Image types found by on-device ML on every storage (phone, SD card, USB). Review only.
          val sortingNote = waSorting?.let { (d, t) -> " · sorting $d / $t" }.orEmpty()
          if (shows(listOf(FileCategory.DOCUMENT_PHOTO))) {
            CategoryCard(
              title = "Documents & Receipts",
              subtitle = "${catFiles(FileCategory.DOCUMENT_PHOTO).size} photos of bills, IDs, notes & certificates$sortingNote",
              sizeText = catSize(FileCategory.DOCUMENT_PHOTO),
              icon = Icons.Default.Description,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.DOCUMENT_PHOTO) }
            )
          }

          if (shows(listOf(FileCategory.MEME_TEXT))) {
            CategoryCard(
              title = "Memes, Quotes & Wishes",
              subtitle = "${catFiles(FileCategory.MEME_TEXT).size} saved text images from any folder$sortingNote",
              sizeText = catSize(FileCategory.MEME_TEXT),
              icon = Icons.Default.FormatQuote,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.MEME_TEXT) }
            )
          }

          if (shows(listOf(FileCategory.PRODUCT_PHOTO))) {
            CategoryCard(
              title = "Forwards by Topic",
              subtitle = "${catFiles(FileCategory.PRODUCT_PHOTO).size} jewellery, sarees, cars, property, sale ads & links$sortingNote",
              sizeText = catSize(FileCategory.PRODUCT_PHOTO),
              icon = Icons.Default.ShoppingBag,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.PRODUCT_PHOTO) }
            )
          }

          if (shows(listOf(FileCategory.VIDEO_COPY))) {
            CategoryCard(
              title = "Same Video Twice",
              subtitle = "${catFiles(FileCategory.VIDEO_COPY).size} second copies, often WhatsApp's smaller one",
              sizeText = catSize(FileCategory.VIDEO_COPY),
              icon = Icons.Default.VideoLibrary,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.VIDEO_COPY) }
            )
          }

          if (shows(listOf(FileCategory.TRIM_VIDEO))) {
            CategoryCard(
              title = "Videos to Trim",
              subtitle = "${catFiles(FileCategory.TRIM_VIDEO).size} long videos with blank seconds at the start or end",
              sizeText = catSize(FileCategory.TRIM_VIDEO),
              icon = Icons.Default.ContentCut,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.TRIM_VIDEO) }
            )
          }

          if (shows(listOf(FileCategory.BLURRY_VIDEO))) {
            CategoryCard(
              title = "Blurry Videos",
              subtitle = "${catFiles(FileCategory.BLURRY_VIDEO).size} videos out of focus or shaken all the way through",
              sizeText = catSize(FileCategory.BLURRY_VIDEO),
              icon = Icons.Default.BlurOn,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.BLURRY_VIDEO) }
            )
          }

          if (shows(listOf(FileCategory.HIDDEN_APP_MEDIA))) {
            CategoryCard(
              title = "Hidden App Media",
              subtitle = "${catFiles(FileCategory.HIDDEN_APP_MEDIA).size} files apps keep out of the gallery",
              sizeText = catSize(FileCategory.HIDDEN_APP_MEDIA),
              icon = Icons.Default.FolderOff,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.HIDDEN_APP_MEDIA) }
            )
          }

          if (files.any { it.category == FileCategory.OLD_CHAT_BACKUP }) {
            CategoryCard(
              title = "Old Chat Backups",
              subtitle = "${catFiles(FileCategory.OLD_CHAT_BACKUP).size} older WhatsApp backups; the newest is kept",
              sizeText = catSize(FileCategory.OLD_CHAT_BACKUP),
              icon = Icons.Default.Backup,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.OLD_CHAT_BACKUP) }
            )
          }

          if (files.any { it.category == FileCategory.APP_LEFTOVER }) {
            CategoryCard(
              title = "Leftover App Folders",
              subtitle = "${catFiles(FileCategory.APP_LEFTOVER).size} folders from apps you uninstalled",
              sizeText = catSize(FileCategory.APP_LEFTOVER),
              icon = Icons.Default.FolderDelete,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.APP_LEFTOVER) }
            )
          }

          if (files.any { it.category == FileCategory.BROKEN_FILE }) {
            CategoryCard(
              title = "Broken Files",
              subtitle = "${catFiles(FileCategory.BROKEN_FILE).size} empty, unfinished or won't-open files",
              sizeText = catSize(FileCategory.BROKEN_FILE),
              icon = Icons.Default.BrokenImage,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.BROKEN_FILE) }
            )
          }

          if (files.any { it.category == FileCategory.RAW_PAIR }) {
            CategoryCard(
              title = "RAW Copies",
              subtitle = "${catFiles(FileCategory.RAW_PAIR).size} RAW photos with a JPG of the same shot",
              sizeText = catSize(FileCategory.RAW_PAIR),
              icon = Icons.Default.Camera,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.RAW_PAIR) }
            )
          }

          if (files.any { it.category == FileCategory.STORIQ_OUTPUT }) {
            CategoryCard(
              title = "Made by StorIQ",
              subtitle = "${catFiles(FileCategory.STORIQ_OUTPUT).size} old lyric cards, clips and trip videos",
              sizeText = catSize(FileCategory.STORIQ_OUTPUT),
              icon = Icons.Default.AutoAwesome,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.STORIQ_OUTPUT) }
            )
          }

          if (shows(listOf(FileCategory.THUMB_CACHE))) {
            CategoryCard(
              title = "Thumbnail Cache",
              subtitle = "Small copies the gallery keeps; it makes them again when needed",
              sizeText = catSize(FileCategory.THUMB_CACHE),
              icon = Icons.Default.PhotoLibrary,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.THUMB_CACHE) }
            )
          }

          if (shows(listOf(FileCategory.DARK_VIDEO))) {
            CategoryCard(
              title = "Dark Videos",
              subtitle = "${catFiles(FileCategory.DARK_VIDEO).size} pocket recordings, almost black all through",
              sizeText = catSize(FileCategory.DARK_VIDEO),
              icon = Icons.Default.VideocamOff,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(FileCategory.DARK_VIDEO) }
            )
          }

          if (shows(listOf(FileCategory.SHORT_VIDEO, FileCategory.SCREEN_RECORDING))) {
            CategoryCard(
              title = "Short Clips & Screen Recordings",
              subtitle = "${catFiles(FileCategory.SHORT_VIDEO).size} accidental clips · ${catFiles(FileCategory.SCREEN_RECORDING).size} recordings",
              sizeText = Formatters.size(catFiles(FileCategory.SHORT_VIDEO).sumOf { it.fileSizeBytes } + catFiles(FileCategory.SCREEN_RECORDING).sumOf { it.fileSizeBytes }),
              icon = Icons.Default.Videocam,
              accentColor = categoryAccent(),
              onClick = { onNavigateToCategory(if (catFiles(FileCategory.SHORT_VIDEO).isNotEmpty()) FileCategory.SHORT_VIDEO else FileCategory.SCREEN_RECORDING) }
            )
          }

          CategoryCard(
            title = "Compress & Optimize",
            subtitle = "$optimizableCount photos & videos can be shrunk and kept",
            sizeText = "Optimize",
            icon = Icons.Default.Compress,
            accentColor = categoryAccent(),
            onClick = onNavigateToOptimize
          )

          if (emptyChecks.isNotEmpty()) {
            Text(
              "Also checked, nothing found: ${emptyChecks.joinToString(", ")}",
              fontSize = 10.sp,
              lineHeight = 13.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(horizontal = if (clean) 16.dp else 4.dp, vertical = if (clean) 8.dp else 0.dp)
            )
          }


        }
      }

      // Trust note: sits after the cleanup list, where users decide what to delete.
      if (summary.hasScanned) {
        item { Padded {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
              .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column {
              Text(
                "Your memories are protected",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
              )
              Text(
                "${"%,d".format(summary.protectedCount)} photos & videos kept safe. Originals and best shots are never suggested, and nothing is deleted without your confirmation.",
                fontSize = 10.sp,
                lineHeight = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        } }
      }

      item {
        Spacer(modifier = Modifier.height(if (selectedFiles.isNotEmpty()) 56.dp else 8.dp))
      }
    }

    // Compact bottom cleanup action bar if items selected
    if (selectedFiles.isNotEmpty()) {
      Surface(
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
          .padding(10.dp),
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 6.dp,
        color = MaterialTheme.colorScheme.primaryContainer
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(10.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text(
              text = "${selectedFiles.size} items selected",
              style = MaterialTheme.typography.titleSmall,
              fontSize = 12.sp,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
              text = "Free up $selectedSizeStr",
              style = MaterialTheme.typography.bodySmall,
              fontSize = 10.sp,
              color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
            )
          }

          Button(
            onClick = onNavigateToCleanup,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.testTag("review_cleanup_btn"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(8.dp)
          ) {
            Text("Review & Clean", fontSize = 12.sp, maxLines = 1, softWrap = false)
          }
        }
      }
    }
  }
}

@Composable
fun CategoryCard(
  title: String,
  subtitle: String,
  sizeText: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  accentColor: Color,
  onClick: () -> Unit,
  /** Clean layout: false for an information-only row (no arrow, not tappable). */
  chevron: Boolean = true,
  modifier: Modifier = Modifier
) {
  if (LocalCleanUi.current) {
    Column(modifier) {
      Row(
        Modifier.fillMaxWidth().clickable(enabled = chevron, onClick = onClick).padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Surface(shape = RoundedCornerShape(8.dp), color = accentColor.copy(alpha = 0.15f), modifier = Modifier.size(36.dp)) {
          Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp)) }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
          Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(sizeText, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = accentColor)
        if (chevron) Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
        else Spacer(Modifier.width(18.dp))
      }
      RowDivider(start = 66.dp)
    }
    return
  }
  Card(
    shape = RoundedCornerShape(12.dp),
    onClick = onClick,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    modifier = Modifier.fillMaxWidth()
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Surface(
        shape = RoundedCornerShape(8.dp),
        color = accentColor.copy(alpha = 0.15f),
        modifier = Modifier.size(36.dp)
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
        }
      }
      Spacer(modifier = Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          fontSize = 10.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = sizeText,
          style = MaterialTheme.typography.bodySmall,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          color = accentColor
        )
        Icon(
          Icons.Default.ChevronRight,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(16.dp)
        )
      }
    }
  }
}

@Composable
fun AccessBanner(title: String, body: String, action: String, onClick: () -> Unit) {
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    modifier = Modifier.fillMaxWidth()
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(20.dp))
      Spacer(modifier = Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiaryContainer)
        Text(body, style = MaterialTheme.typography.bodySmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onTertiaryContainer)
      }
      TextButton(onClick = onClick) { Text(action, fontSize = 12.sp) }
    }
  }
}

/** Clean layout: "43.6 GB free" in large type, the storage bar and one line about what can be cleaned. */
@Composable
private fun CleanStorageSummary(summary: StorageSummary, isScanning: Boolean, scanProgress: ScanProgress, onDetails: () -> Unit) {
  Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp)) {
    Row(verticalAlignment = Alignment.Bottom) {
      Text("${Formatters.gb(summary.freeBytes)} free", fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
      Spacer(Modifier.width(8.dp))
      Text(
        "of ${Formatters.gb(summary.totalBytes)} · ${(summary.usedFraction * 100).toInt()}% used",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp)
      )
    }
    com.storiq.app.data.RoomLeft.describe(summary.freeBytes, summary.photosBytes, summary.photosCount)?.let {
      Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Spacer(Modifier.height(10.dp))
    if (summary.hasScanned) StorageBreakdownBar(summary = summary, onClick = onDetails)
    else LinearProgressIndicator(
      progress = { summary.usedFraction },
      modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
      trackColor = MaterialTheme.colorScheme.surfaceVariant, drawStopIndicator = {}, gapSize = 0.dp
    )
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(14.dp))
      Spacer(Modifier.width(6.dp))
      Text(
        when {
          isScanning -> scanProgress.stage.ifBlank { "Analysing…" }
          !summary.hasScanned -> "Scan to find duplicates, blurry shots & junk"
          else -> "${Formatters.size(summary.potentialCleanupBytes)} can be cleaned safely"
        },
        fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = if (summary.hasScanned && !isScanning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = if (summary.hasScanned && !isScanning) FontWeight.SemiBold else FontWeight.Normal
      )
    }
  }
}

private data class Segment(val label: String, val bytes: Long, val color: Color)

/** One stacked bar of what fills the phone, with a compact legend. Tap for the full Insights page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageBreakdownBar(summary: StorageSummary, onClick: () -> Unit) {
  val segments = listOf(
    Segment("Photos", summary.photosBytes, MaterialTheme.colorScheme.primary),
    Segment("Videos", summary.videosBytes, MaterialTheme.colorScheme.tertiary),
    Segment("Audio", summary.audioBytes, Color(0xFF4CAF50)),
    Segment("Docs", summary.documentsBytes, Color(0xFF42A5F5)),
    Segment("Apps & other", summary.otherBytes, Color(0xFF9E9E9E))
  ).filter { it.bytes > 0 }
  val free = Segment("Free", summary.freeBytes, MaterialTheme.colorScheme.surfaceVariant)
  val total = summary.totalBytes.coerceAtLeast(1L)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .clickable(onClick = onClick)
      .testTag("storage_breakdown")
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(8.dp)
        .clip(RoundedCornerShape(4.dp))
        .background(free.color)
    ) {
      segments.forEach { seg ->
        val w = seg.bytes.toFloat() / total
        if (w > 0.002f) Box(Modifier.weight(w).fillMaxHeight().background(seg.color))
      }
      val rest = 1f - segments.sumOf { it.bytes }.toFloat() / total
      if (rest > 0.002f) Spacer(Modifier.weight(rest))
    }
    Spacer(Modifier.height(5.dp))
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
      modifier = Modifier.fillMaxWidth()
    ) {
      segments.forEach { seg ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.size(6.dp).clip(CircleShape).background(seg.color))
          Spacer(Modifier.width(3.dp))
          Text(
            "${seg.label} ${Formatters.gb(seg.bytes)}",
            fontSize = 9.sp,
            lineHeight = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Details", fontSize = 9.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
      }
    }
  }
}

/** RAM status (information only: Android doesn't allow freeing other apps' memory) + real cache clearing. */
@Composable
private fun PhoneHealthCard(onClearCache: () -> Unit) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val ram by produceState(initialValue = com.storiq.app.data.PhoneHealth.ram(context)) {
    while (true) {
      kotlinx.coroutines.delay(3_000)
      value = com.storiq.app.data.PhoneHealth.ram(context)
    }
  }
  val ramColor = when {
    ram.isLow || ram.usedFraction > 0.9f -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.primary
  }

  // Clean layout: memory and app cache as two plain rows, like the clean-up list.
  if (LocalCleanUi.current) {
    var cacheTotal by remember { mutableStateOf<Long?>(null) }
    var cacheRefresh by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { cacheRefresh++ }
    LaunchedEffect(cacheRefresh) {
      cacheTotal = if (com.storiq.app.data.AppCaches.hasUsageAccess(context))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.storiq.app.data.AppCaches.measure(context).totalBytes }
      else null
    }
    Column {
      SectionLabel("Phone health")
      CategoryCard(
        title = "Memory (RAM)",
        subtitle = if (ram.isLow) "Running low. Close apps you aren't using from Recents."
        else "${Formatters.gb(ram.availableBytes)} free",
        sizeText = "${Formatters.gb(ram.usedBytes)} / ${Formatters.gb(ram.totalBytes)}",
        icon = Icons.Default.Memory, accentColor = ramColor, onClick = {}, chevron = false
      )
      CategoryCard(
        title = "App cache",
        subtitle = "Temporary files apps rebuild when needed",
        sizeText = cacheTotal?.let { Formatters.size(it) } ?: "Review",
        icon = Icons.Default.CleaningServices, accentColor = categoryAccent(), onClick = onClearCache,
        modifier = Modifier.testTag("clear_cache_btn")
      )
    }
    return
  }
  val frame: @Composable (@Composable ColumnScope.() -> Unit) -> Unit = { body ->
    Card(
      shape = RoundedCornerShape(12.dp),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
      modifier = Modifier.fillMaxWidth()
    ) {
      Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Phone Health", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        body()
      }
    }
  }
  frame {

      // RAM
      Row(verticalAlignment = Alignment.CenterVertically) {
        HealthIcon(Icons.Default.Memory, ramColor)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Memory (RAM)", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
              "${Formatters.gb(ram.usedBytes)} / ${Formatters.gb(ram.totalBytes)}",
              fontSize = 11.sp,
              lineHeight = 14.sp,
              fontWeight = FontWeight.Bold,
              color = ramColor
            )
          }
          Spacer(Modifier.height(4.dp))
          LinearProgressIndicator(
            progress = { ram.usedFraction.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
            color = ramColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            drawStopIndicator = {},
            gapSize = 0.dp
          )
          Spacer(Modifier.height(3.dp))
          Text(
            if (ram.isLow) "Running low. Close apps you aren't using from Recents."
            else "${Formatters.gb(ram.availableBytes)} free · Android manages memory automatically",
            fontSize = 10.sp,
            lineHeight = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
      }

      // App cache: total from Usage access (if granted); the button opens the per-app list.
      val context = androidx.compose.ui.platform.LocalContext.current
      var cacheTotal by remember { mutableStateOf<Long?>(null) }
      var cacheRefresh by remember { mutableIntStateOf(0) }
      androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { cacheRefresh++ }
      LaunchedEffect(cacheRefresh) {
        cacheTotal = if (com.storiq.app.data.AppCaches.hasUsageAccess(context))
          kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.storiq.app.data.AppCaches.measure(context).totalBytes }
        else null
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        HealthIcon(Icons.Default.CleaningServices, categoryAccent())
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("App cache", fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
            cacheTotal?.let {
              Spacer(Modifier.width(8.dp))
              Text(Formatters.size(it), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = categoryAccent())
            }
          }
          Text(
            if (cacheTotal != null) "Temporary files apps rebuild when needed. See which apps hold the most."
            else "Temporary files apps rebuild when needed. Find the apps using the most.",
            fontSize = 10.sp,
            lineHeight = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(
          onClick = onClearCache,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
          modifier = Modifier.height(32.dp).testTag("clear_cache_btn"),
          shape = RoundedCornerShape(8.dp)
        ) {
          Text("Review", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        }
      }
  }
}

@Composable
private fun HealthIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color) {
  Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = 0.15f), modifier = Modifier.size(36.dp)) {
    Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp)) }
  }
}


/** Photos from today's date in past years; tap one to open it. Hidden when there are none. */
@Composable
private fun OnThisDayCard(reload: Long) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val memories by androidx.compose.runtime.produceState(emptyList<com.storiq.app.data.OnThisDay.Memory>(), reload) {
    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.storiq.app.data.OnThisDay.load(context) }
  }
  if (memories.isEmpty()) return
  val years = memories.map { it.year }.distinct()
  val now = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
  Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
  ) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
      Text("On this day", fontSize = 13.sp, fontWeight = FontWeight.Bold)
      Text(
        "${memories.size} ${if (memories.size == 1) "photo" else "photos"} from " +
          years.joinToString(", ") { y -> "${now - y} ${if (now - y == 1) "year" else "years"} ago" },
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
      )
      androidx.compose.foundation.lazy.LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)
      ) {
        items(memories.size) { i ->
          val m = memories[i]
          Box(Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).clickable { openWith(context, m.item) }) {
            FileThumbnail(m.item, Modifier.fillMaxSize())
            Text(
              "${m.year}", fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold,
              modifier = Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 4.dp, vertical = 1.dp)
            )
          }
        }
      }
    }
  }
}

/**
 * Trips: photos from days away from home, grouped and named. The first time it asks to read where
 * photos were taken (Android 10+), then reads each photo once (kept for next time).
 */
@Composable
private fun TripsCard(reload: Long) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  val prefs = remember { context.getSharedPreferences("storiq_trips", android.content.Context.MODE_PRIVATE) }
  var on by remember { mutableStateOf(prefs.getBoolean("on", false)) }
  var trips by remember { mutableStateOf<List<com.storiq.app.data.Trips.Trip>?>(null) }
  var reading by remember { mutableStateOf<String?>(null) }
  var open by remember { mutableStateOf<com.storiq.app.data.Trips.Trip?>(null) }
  open?.let { t -> TripDialog(t, onDismiss = { open = null }) }
  fun run() {
    reading = "Reading where your photos were taken…"
    scope.launch {
      trips = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        com.storiq.app.data.Trips.find(context) { d, n -> if (n > 0) reading = "Reading where your photos were taken: $d of $n" }
      }
      reading = null
    }
  }
  val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
    if (ok) { on = true; prefs.edit().putBoolean("on", true).apply(); run() }
    else android.widget.Toast.makeText(context, "Trips needs to read where photos were taken", android.widget.Toast.LENGTH_SHORT).show()
  }
  fun start() {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
      androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_MEDIA_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED
    ) ask.launch(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
    else { on = true; prefs.edit().putBoolean("on", true).apply(); run() }
  }
  LaunchedEffect(reload, on) { if (on && reading == null) run() }
  val list = trips
  if (on && list != null && list.isEmpty() && reading == null) return
  Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
  ) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
      Text("Trips", fontSize = 13.sp, fontWeight = FontWeight.Bold)
      when {
        !on -> {
          Text("Your photos from days away, grouped by trip and named by place. Read on your phone from each photo's saved location.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          SmallChip("Find my trips", Icons.Default.Place) { start() }
        }
        reading != null && list == null -> Text(reading!!, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        list != null -> {
          Text("${list.size} ${if (list.size == 1) "trip" else "trips"} · ${list.sumOf { it.photos.size }} photos", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            items(list.size) { i ->
              val t = list[i]
              Column(Modifier.width(120.dp).clickable { open = t }) {
                Box(Modifier.size(120.dp, 84.dp).clip(RoundedCornerShape(8.dp))) {
                  FileThumbnail(t.photos[t.photos.size / 2], Modifier.fillMaxSize())
                  Text("${t.photos.size}", fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 4.dp, vertical = 1.dp))
                }
                Text(t.name, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
              }
            }
          }
        }
      }
    }
  }
}

/** One trip's photos: tap to open, hold to select, send the picked ones (or all). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TripDialog(trip: com.storiq.app.data.Trips.Trip, onDismiss: () -> Unit) {
  val context = androidx.compose.ui.platform.LocalContext.current
  var picked by remember { mutableStateOf(emptySet<String>()) }
  var send by remember { mutableStateOf<List<FileItem>?>(null) }
  send?.let { SendFilesSheet(it, onClose = { send = null }) }
  var pickSong by remember { mutableStateOf(false) }
  val videoScope = androidx.compose.runtime.rememberCoroutineScope()
  if (pickSong) SongPickDialog(
    note = "A video of up to ${com.storiq.app.data.TripVideo.MAX_SLIDES} photos from this trip with this song behind it.",
    onPick = { song ->
      pickSong = false
      val photos = if (picked.isEmpty()) trip.photos else trip.photos.filter { it.id in picked }
      videoScope.launch {
        val uri = com.storiq.app.data.TripVideo.make(context, photos, trip.name, song)
        if (uri == null) android.widget.Toast.makeText(context, "Couldn't make the video", android.widget.Toast.LENGTH_SHORT).show()
        else {
          android.widget.Toast.makeText(context, "Saved to Movies/StorIQ", android.widget.Toast.LENGTH_SHORT).show()
          runCatching {
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
              .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
          }
        }
      }
    },
    onDismiss = { pickSong = false }
  )
  FullScreenDialog(onDismissRequest = onDismiss) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
          Column(Modifier.weight(1f)) {
            Text(trip.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (picked.isEmpty()) "${trip.photos.size} photos · hold one to pick" else "${picked.size} picked", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          val making by com.storiq.app.data.TripVideo.progress.collectAsStateWithLifecycle()
          TextButton(enabled = making == null, onClick = { pickSong = true }) {
            Text(making?.let { "Video ${(it * 100).toInt()}%" } ?: "Video", fontSize = 12.sp)
          }
          TextButton(onClick = { send = if (picked.isEmpty()) trip.photos else trip.photos.filter { it.id in picked } }) {
            Text(if (picked.isEmpty()) "Send all" else "Send", fontSize = 12.sp)
          }
        }
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
          columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(96.dp),
          horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp),
          modifier = Modifier.fillMaxSize().padding(top = 6.dp)
        ) {
          items(trip.photos.size) { i ->
            val f = trip.photos[i]
            val sel = f.id in picked
            Box(
              Modifier.aspectRatio(1f).clip(RoundedCornerShape(4.dp)).combinedClickable(
                onClick = { if (picked.isNotEmpty()) picked = if (sel) picked - f.id else picked + f.id else openWith(context, f) },
                onLongClick = { picked = if (sel) picked - f.id else picked + f.id }
              )
            ) {
              FileThumbnail(f, Modifier.fillMaxSize())
              if (sel) Icon(Icons.Default.CheckCircle, contentDescription = "Picked", tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).background(Color.White, androidx.compose.foundation.shape.CircleShape))
            }
          }
        }
      }
    }
  }
}

/** "My 2026 in photos": a slideshow video of a year's best camera photos with one of your songs. */
@Composable
private fun YearVideoCard(files: List<FileItem>, reload: Long) {
  val context = androidx.compose.ui.platform.LocalContext.current
  var years by remember { mutableStateOf<List<Int>>(emptyList()) }
  LaunchedEffect(reload) { years = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.storiq.app.data.YearPhotos.years(context) }.take(4) }
  if (years.isEmpty()) return
  var year by remember { mutableStateOf<Int?>(null) }
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  val making by com.storiq.app.data.TripVideo.progress.collectAsStateWithLifecycle()
  year?.let { y ->
    SongPickDialog(
      note = "A video of $y: two of your best camera photos from each month, with this song behind it.",
      onPick = { song ->
        year = null
        scope.launch {
          val photos = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.storiq.app.data.YearPhotos.forYear(context, y, files) }
          val uri = if (photos.isEmpty()) null else com.storiq.app.data.TripVideo.make(context, photos, "My $y in photos", song)
          if (uri == null) android.widget.Toast.makeText(context, "Couldn't make the video", android.widget.Toast.LENGTH_SHORT).show()
          else {
            android.widget.Toast.makeText(context, "Saved to Movies/StorIQ", android.widget.Toast.LENGTH_SHORT).show()
            runCatching {
              context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
          }
        }
      },
      onDismiss = { year = null }
    )
  }
  Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
  ) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
      Text("Year in photos", fontSize = 13.sp, fontWeight = FontWeight.Bold)
      Text(making?.let { "Making the video: ${(it * 100).toInt()}%" } ?: "A short video of a year's best camera photos with one of your songs.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        years.forEach { y -> SmallChip("$y", Icons.Default.Movie) { if (making == null) year = y } }
      }
    }
  }
}

/** This week's new junk (forwards, screenshots, extra copies): a minute of swiping. */
@Composable
private fun WeekSwipeCard(files: List<FileItem>, onSwipe: (String, List<FileItem>) -> Unit) {
  val week = remember(files) { com.storiq.app.data.CleanupReminder.weekItems(files) }
  if (week.size < 5) return
  Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
  ) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text("This week's new junk", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text("${week.size} forwards, screenshots and copies · ${Formatters.size(week.sumOf { it.fileSizeBytes })}. Swipe through them in a minute.",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Spacer(Modifier.width(8.dp))
      SmallChip("Swipe", Icons.Default.Swipe) { onSwipe("This week's new junk", week) }
    }
  }
}

/** "You always clear these. Clean them automatically?", once per kind, after three clean-ups. */
@Composable
private fun LearnedCleanCard(files: List<FileItem>) {
  val context = androidx.compose.ui.platform.LocalContext.current
  var kind by remember(files) { mutableStateOf(com.storiq.app.data.CleanLearning.suggestion(context)) }
  val k = kind ?: return
  val label = com.storiq.app.data.CleanLearning.LABELS[k] ?: return
  Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
  ) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
      Text("You always clear these", fontSize = 13.sp, fontWeight = FontWeight.Bold)
      Text("$label. Clear them for you each week? Only ones older than a month, and they wait in the Bin for 30 days. Needs All files access.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallChip("Yes, each week", Icons.Default.AutoMode) {
          com.storiq.app.data.CleanLearning.setRule(context, k, true)
          com.storiq.app.data.CleanupReminder.reschedule(context)
          kind = com.storiq.app.data.CleanLearning.suggestion(context)
        }
        SmallChip("No thanks", Icons.Default.Close) {
          com.storiq.app.data.CleanLearning.dismiss(context, k)
          kind = com.storiq.app.data.CleanLearning.suggestion(context)
        }
      }
    }
  }
}

/** "Need space?": 500 MB, 1, 2 or 5 GB, or as much as is safe; the safest files are picked for review. */
@Composable
private fun SpaceGoalCard(files: List<FileItem>, onGoal: (Long) -> Unit) {
  val most = remember(files) { com.storiq.app.data.SpaceGoal.most(files) }
  if (most < 50L * 1024 * 1024) return
  val gb = 1024L * 1024 * 1024
  val goals = listOf(gb / 2, gb, 2 * gb, 5 * gb).filter { it < most }
  Card(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
  ) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
      Text("Need space?", fontSize = 13.sp, fontWeight = FontWeight.Bold)
      Text("Pick how much. StorIQ chooses the safest files first (caches, old backups, copies) and shows them before anything is deleted.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        goals.forEach { g -> SmallChip(Formatters.size(g), Icons.Default.CleaningServices) { onGoal(g) } }
        SmallChip("All safe · ${Formatters.size(most)}", Icons.Default.DoneAll) { onGoal(Long.MAX_VALUE) }
      }
    }
  }
}

/** Pick a song (most played first, with search), or no music. */
@Composable
internal fun SongPickDialog(note: String, onPick: (FileItem?) -> Unit, onDismiss: () -> Unit) {
  val context = androidx.compose.ui.platform.LocalContext.current
  var songs by remember { mutableStateOf<List<FileItem>?>(null) }
  var query by remember { mutableStateOf("") }
  LaunchedEffect(Unit) {
    songs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      val plays = com.storiq.app.data.audio.MusicLibrary.plays.value
      runCatching { com.storiq.app.data.audio.BrowseTree(context).songs() }.getOrDefault(emptyList())
        .sortedWith(compareByDescending<FileItem> { plays[it.id]?.count ?: 0 }.thenBy { it.title.lowercase() })
    }
  }
  androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Pick a song", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Column {
        Text(note, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
          placeholder = { Text("Search songs", fontSize = 13.sp) }, textStyle = MaterialTheme.typography.bodySmall,
          modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        val list = songs
        if (list == null) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
          val q = query.trim().lowercase()
          val shown = (if (q.isEmpty()) list else list.filter { it.songTitle.lowercase().contains(q) || it.songArtist.lowercase().contains(q) }).take(150)
          androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
            items(shown.size) { i ->
              val f = shown[i]
              Column(Modifier.fillMaxWidth().clickable { onPick(f) }.padding(vertical = 7.dp)) {
                Text(f.songTitle, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(f.songArtist, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
              }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = { onPick(null) }) { Text("No music", fontSize = 13.sp, maxLines = 1, softWrap = false) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
  )
}
