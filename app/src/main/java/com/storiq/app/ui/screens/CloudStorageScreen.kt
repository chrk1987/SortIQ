package com.storiq.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.StorageSummary
import com.storiq.app.data.StorageVolumeInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudStorageScreen(
  volumes: List<StorageVolumeInfo>,
  summary: StorageSummary,
  files: List<FileItem>,
  onOpenCategory: (FileCategory) -> Unit,
  onOpenDrive: () -> Unit = {},
  onBack: () -> Unit
) {
  val context = LocalContext.current
  val largeVideos = files.filter { it.category == FileCategory.LARGE_VIDEO }
  val whatsapp = files.filter { it.category == FileCategory.WHATSAPP_MEDIA }

  BackHandler { onBack() }

  Scaffold(
    topBar = {
      if (LocalCleanUi.current) CleanBackBar("Storage & Drives", onBack) else TopAppBar(
        title = {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Storage & Drives", fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
          }
        }
      )
    }
  ) { paddingVals ->
    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(paddingVals)
        .padding(horizontal = 10.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      items(volumes) { vol ->
        val used = (vol.totalBytes - vol.freeBytes).coerceAtLeast(0)
        StorageCard(
          icon = when (vol.kind) {
            com.storiq.app.data.VolumeKind.INTERNAL -> Icons.Default.PhoneAndroid
            com.storiq.app.data.VolumeKind.SD_CARD -> Icons.Default.SdStorage
            com.storiq.app.data.VolumeKind.USB -> Icons.Default.Usb
          },
          iconTint = if (vol.isRemovable) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
          title = vol.label,
          subtitle = "${Formatters.gb(vol.totalBytes)} total · ${Formatters.gb(vol.freeBytes)} free" +
            (vol.mediaVolume?.let { summary.mediaBytesByVolume[it] }?.takeIf { it > 0 }?.let { " · ${Formatters.size(it)} media" } ?: ""),
          progress = if (vol.totalBytes > 0) used.toFloat() / vol.totalBytes else 0f
        )
      }

      item {
        StorageCard(
          icon = Icons.AutoMirrored.Filled.Chat,
          iconTint = Color(0xFF25D366),
          title = "WhatsApp Media",
          subtitle = "${Formatters.size(summary.whatsappBytes)} total · ${whatsapp.size} files to review",
          progress = if (summary.usedBytes > 0) summary.whatsappBytes.toFloat() / summary.usedBytes else 0f,
          actionLabel = "Review",
          onAction = { onOpenCategory(FileCategory.WHATSAPP_MEDIA) }
        )
      }

      item {
        StorageCard(
          icon = Icons.Default.CloudQueue,
          iconTint = com.storiq.app.ui.theme.ServiceColors.GoogleDrive,
          title = "Google Drive",
          subtitle = "Find duplicates & large files in your Drive",
          progress = 0f,
          actionLabel = "Open",
          onAction = onOpenDrive
        )
      }

      item {
        Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconBadge(Icons.Default.CloudUpload, com.storiq.app.ui.theme.ServiceColors.GoogleDrive)
              Spacer(modifier = Modifier.width(8.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text("Offload large videos", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                  if (largeVideos.isEmpty()) "No videos over 100 MB found"
                  else "${largeVideos.size} videos · ${Formatters.size(largeVideos.sumOf { it.fileSizeBytes })}",
                  style = MaterialTheme.typography.bodySmall,
                  fontSize = 10.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              "Back them up to Google Drive (or any app) using the share sheet. Once the upload finishes, delete them here to free space.",
              style = MaterialTheme.typography.bodySmall,
              fontSize = 10.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = { shareFiles(context, largeVideos) },
                enabled = largeVideos.isNotEmpty(),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
              ) { Text("Back up all", fontSize = 12.sp, maxLines = 1, softWrap = false) }
              OutlinedButton(
                onClick = { onOpenCategory(FileCategory.LARGE_VIDEO) },
                enabled = largeVideos.isNotEmpty(),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
              ) { Text("Review & delete", fontSize = 12.sp, maxLines = 1, softWrap = false) }
            }
          }
        }
      }

      item {
        Card(
          shape = RoundedCornerShape(12.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text("100% private, on-device", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
              Text(
                "StorIQ never uploads your files. Backups go only where you send them.",
                style = MaterialTheme.typography.bodySmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }
      }

      item { Spacer(modifier = Modifier.height(12.dp)) }
    }
  }
}

@Composable
private fun IconBadge(icon: ImageVector, tint: Color) {
  Surface(shape = RoundedCornerShape(8.dp), color = tint.copy(alpha = 0.15f), modifier = Modifier.size(34.dp)) {
    Box(contentAlignment = Alignment.Center) {
      Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
  }
}

@Composable
private fun StorageCard(
  icon: ImageVector,
  iconTint: Color,
  title: String,
  subtitle: String,
  progress: Float,
  actionLabel: String? = null,
  onAction: () -> Unit = {}
) {
  Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, iconTint)
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(title, fontWeight = FontWeight.Bold, fontSize = 13.sp)
          Text(subtitle, style = MaterialTheme.typography.bodySmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (actionLabel != null) {
          Button(
            onClick = onAction,
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            modifier = Modifier.height(30.dp)
          ) { Text(actionLabel, fontSize = 11.sp, maxLines = 1, softWrap = false) }
        }
      }
      Spacer(modifier = Modifier.height(6.dp))
      LinearProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) },
        modifier = Modifier
          .fillMaxWidth()
          .height(5.dp)
          .clip(RoundedCornerShape(3.dp)),
        color = iconTint,
        trackColor = MaterialTheme.colorScheme.surfaceVariant
      )
    }
  }
}
