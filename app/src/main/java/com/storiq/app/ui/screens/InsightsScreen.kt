package com.storiq.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.StorageScanner
import com.storiq.app.data.StorageSummary

@Composable
fun InsightsScreen(summary: StorageSummary, files: List<FileItem> = emptyList()) {
  fun frac(b: Long) = if (summary.totalBytes > 0) b.toDouble() / summary.totalBytes else 0.0
  fun cat(c: FileCategory) = files.filter { it.category == c }
  val recommendations = buildList {
    val dupCopies = cat(FileCategory.DUPLICATE).filter { !it.isOriginal }
    if (dupCopies.isNotEmpty()) add(Triple(Icons.Default.FileCopy, "Remove duplicate copies",
      "${dupCopies.size} exact copies use ${Formatters.size(dupCopies.sumOf { it.fileSizeBytes })}. Originals stay."))
    val similar = cat(FileCategory.SIMILAR).filter { !it.isOriginal }
    if (similar.isNotEmpty()) add(Triple(Icons.Default.BurstMode, "Clean similar photos",
      "${similar.size} near-identical shots (${Formatters.size(similar.sumOf { it.fileSizeBytes })}). The sharpest of each set is kept."))
    val videos = cat(FileCategory.LARGE_VIDEO)
    if (videos.isNotEmpty()) add(Triple(Icons.Default.VideoFile, "Back up large videos",
      "${videos.size} videos over 100 MB take ${Formatters.size(videos.sumOf { it.fileSizeBytes })}. Share them to Drive, then delete."))
    val wa = cat(FileCategory.WHATSAPP_MEDIA)
    if (wa.isNotEmpty()) add(Triple(Icons.Default.Forum, "Review WhatsApp media",
      "${wa.size} WhatsApp files use ${Formatters.size(wa.sumOf { it.fileSizeBytes })}. Forwards and old voice notes add up."))
    val oldShots = cat(FileCategory.SCREENSHOT).filter { StorageScanner.isSafeSuggestion(it) }
    if (oldShots.isNotEmpty()) add(Triple(Icons.Default.CleaningServices, "Clear old screenshots",
      "${oldShots.size} screenshots older than 30 days would free ${Formatters.size(oldShots.sumOf { it.fileSizeBytes })}."))
  }

  Column(modifier = Modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text("Storage Insights", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }

    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f)
        .padding(horizontal = 10.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.Insights, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "Detailed Breakdown",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
              )
            }
            Text(
              text = "${Formatters.gb(summary.usedBytes)} used of ${Formatters.gb(summary.totalBytes)}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))

            InsightBarRow("Photos (${summary.photosCount})", Formatters.size(summary.photosBytes), frac(summary.photosBytes), MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Videos (${summary.videosCount})", Formatters.size(summary.videosBytes), frac(summary.videosBytes), MaterialTheme.colorScheme.secondary)
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Audio", Formatters.size(summary.audioBytes), frac(summary.audioBytes), Color(0xFF4CAF50))
            if (summary.documentsBytes > 0) {
              Spacer(modifier = Modifier.height(6.dp))
              InsightBarRow("Documents & files", Formatters.size(summary.documentsBytes), frac(summary.documentsBytes), MaterialTheme.colorScheme.tertiary)
            }
            Spacer(modifier = Modifier.height(6.dp))
            InsightBarRow("Apps, system & other", Formatters.size(summary.otherBytes), frac(summary.otherBytes), Color(0xFF9E9E9E))
            if (summary.whatsappBytes > 0) {
              Spacer(modifier = Modifier.height(10.dp))
              Text(
                text = "WhatsApp media accounts for ${Formatters.size(summary.whatsappBytes)} of your photos, videos & audio.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }
      }

      item {
        Card(
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Text(
              text = "Smart Recommendations",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(10.dp))
            if (!summary.hasScanned) {
              Text("Run a scan from Home to get recommendations.", style = MaterialTheme.typography.bodySmall)
            } else if (recommendations.isEmpty()) {
              Text("Your storage looks clean. Nothing to recommend right now.", style = MaterialTheme.typography.bodySmall)
            }
            recommendations.forEachIndexed { i, (icon, title, desc) ->
              if (i > 0) Spacer(modifier = Modifier.height(10.dp))
              RecommendationItem(icon = icon, title = title, desc = desc)
            }
          }
        }
      }

      item {
        Spacer(modifier = Modifier.height(8.dp))
      }
    }
  }
}

@Composable
fun InsightBarRow(label: String, sizeStr: String, fraction: Double, color: Color) {
  Column {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Text(label, style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp, fontWeight = FontWeight.Medium)
      Text(sizeStr, style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
    Spacer(modifier = Modifier.height(3.dp))
    LinearProgressIndicator(
      progress = { fraction.toFloat().coerceIn(0f, 1f) },
      modifier = Modifier
        .fillMaxWidth()
        .height(6.dp)
        .clip(RoundedCornerShape(3.dp)),
      color = color,
      trackColor = MaterialTheme.colorScheme.surfaceVariant
    )
  }
}

@Composable
fun RecommendationItem(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  desc: String
) {
  Row(verticalAlignment = Alignment.Top) {
    Surface(
      shape = RoundedCornerShape(8.dp),
      color = MaterialTheme.colorScheme.primaryContainer,
      modifier = Modifier.size(32.dp)
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
      }
    }
    Spacer(modifier = Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleSmall, fontSize = 12.sp, fontWeight = FontWeight.Bold)
      Spacer(modifier = Modifier.height(1.dp))
      Text(desc, style = MaterialTheme.typography.bodySmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}
