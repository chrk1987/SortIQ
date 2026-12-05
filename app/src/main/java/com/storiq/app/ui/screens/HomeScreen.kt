package com.storiq.app.ui.screens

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
  optimizableCount: Int = 0,
  driveLinked: Boolean = false,
  volumes: List<com.storiq.app.data.StorageVolumeInfo> = emptyList(),
  onNavigateToVolume: (com.storiq.app.data.StorageVolumeInfo) -> Unit = {},
  onNavigateToCleanup: () -> Unit,
  onNavigateToAi: (String) -> Unit = {},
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
    "other apps" to listOf(FileCategory.OTHER_APPS_MEDIA),
    "short clips" to listOf(FileCategory.SHORT_VIDEO, FileCategory.SCREEN_RECORDING)
  ).filter { !shows(it.second) }.map { it.first }

  Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      item {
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

      // Storage Overview Card (Compact)
      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(10.dp)
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column {
                Text(
                  text = "Total Storage",
                  style = MaterialTheme.typography.labelSmall,
                  fontSize = 10.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                  text = "${summary.totalGb.toInt()} GB",
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.Bold
                )
              }
              // Progress visual indicator (compact)
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(60.dp)
              ) {
                CircularProgressIndicator(
                  progress = { 1f },
                  modifier = Modifier.fillMaxSize(),
                  color = MaterialTheme.colorScheme.surfaceVariant,
                  strokeWidth = 6.dp,
                )
                CircularProgressIndicator(
                  progress = { usedPercent },
                  modifier = Modifier.fillMaxSize(),
                  color = MaterialTheme.colorScheme.primary,
                  strokeWidth = 6.dp,
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                  Text(
                    text = "${(usedPercent * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold
                  )
                  Text(
                    text = "Used",
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 8.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                  )
                }
              }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              StorageMetricItem("Used", "${summary.usedGb} GB", MaterialTheme.colorScheme.primary)
              StorageMetricItem("Available", "${summary.availableGb} GB", MaterialTheme.colorScheme.tertiary)
              StorageMetricItem("Potential Cleanup", "${summary.potentialCleanupGb} GB", MaterialTheme.colorScheme.secondary)
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Scan Storage Button (Compact height: 40dp)
            Button(
              onClick = onStartScan,
              enabled = !isScanning,
              modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .testTag("scan_storage_btn"),
              shape = RoundedCornerShape(10.dp),
              contentPadding = PaddingValues(vertical = 6.dp)
            ) {
              if (isScanning) {
                CircularProgressIndicator(
                  modifier = Modifier.size(18.dp),
                  color = MaterialTheme.colorScheme.onPrimary,
                  strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Analyzing… ${(scanProgress.fraction * 100).toInt()}%", fontSize = 12.sp)
              } else {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (summary.hasScanned) "Scan Again" else "Scan Storage", fontWeight = FontWeight.Bold, fontSize = 13.sp)
              }
            }
            if (summary.hasScanned && !isScanning) {
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = "Last scanned ${Formatters.dateTime(summary.lastScanMillis)}",
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }
      }

      if (mediaAccess == MediaAccess.PARTIAL) {
        item {
          AccessBanner(
            title = "Limited photo access",
            body = "StorIQ can only see the photos you selected. Allow full access to find all duplicates.",
            action = "Allow all",
            onClick = onRequestFullAccess
          )
        }
      }

      // Category breakdown header
      item {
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
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          val duplicatesCount = files.count { it.category == FileCategory.DUPLICATE }
          val similarCount = files.count { it.category == FileCategory.SIMILAR }
          val blurryCount = files.count { it.category == FileCategory.BLURRY }
          val screenshotsCount = files.count { it.category == FileCategory.SCREENSHOT }
          val largeVideosCount = files.count { it.category == FileCategory.LARGE_VIDEO }

          val downloadsCount = files.count { it.category == FileCategory.DOWNLOADS_CACHE }

          // Unique services keep their own brand colour; storage locations appear only while mounted.
          CategoryCard(
            title = "WhatsApp Media",
            subtitle = "${catFiles(FileCategory.WHATSAPP_MEDIA).size} photos, videos & voice notes",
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

          volumes.forEach { v ->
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
              modifier = Modifier.padding(horizontal = 4.dp)
            )
          }


        }
      }

      // Trust note: sits after the cleanup list, where users decide what to delete.
      if (summary.hasScanned) {
        item {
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
        }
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
            Text("Review & Clean", fontSize = 12.sp)
          }
        }
      }
    }
  }
}

@Composable
fun StorageMetricItem(label: String, value: String, color: Color) {
  Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(
        modifier = Modifier
          .size(5.dp)
          .clip(CircleShape)
          .background(color)
      )
      Spacer(modifier = Modifier.width(3.dp))
      Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        fontSize = 9.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
    Spacer(modifier = Modifier.height(1.dp))
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall,
      fontSize = 11.sp,
      fontWeight = FontWeight.Bold
    )
  }
}

@Composable
fun CategoryCard(
  title: String,
  subtitle: String,
  sizeText: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  accentColor: Color,
  onClick: () -> Unit
) {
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
