package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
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
import com.example.data.FileCategory
import com.example.data.FileItem
import com.example.data.StorageSummary

@Composable
fun HomeScreen(
  summary: StorageSummary,
  files: List<FileItem>,
  isScanning: Boolean,
  onStartScan: () -> Unit,
  onNavigateToCategory: (FileCategory) -> Unit,
  onNavigateToCloud: () -> Unit,
  onNavigateToCleanup: () -> Unit,
  onNavigateToAi: (String) -> Unit = {},
  onToggleSelection: (String) -> Unit
) {
  val selectedFiles = files.filter { it.isSelected }
  val totalSelectedSize = selectedFiles.sumOf { it.fileSizeBytes }
  val selectedSizeStr = if (totalSelectedSize >= 1024 * 1024 * 1024) {
    String.format("%.1f GB", totalSelectedSize.toDouble() / (1024 * 1024 * 1024))
  } else {
    "${totalSelectedSize / (1024 * 1024)} MB"
  }

  val usedPercent = (summary.usedGb / summary.totalGb).toFloat()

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
                Text("Analyzing...", fontSize = 12.sp)
              } else {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Scan Storage", fontWeight = FontWeight.Bold, fontSize = 13.sp)
              }
            }
          }
        }
      }

      // AI 10GB Recovery Plan Banner
      item {
        Card(
          shape = RoundedCornerShape(12.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
          modifier = Modifier
            .fillMaxWidth()
            .clickable { onNavigateToAi("Free 10GB safely") }
            .testTag("ai_10gb_banner")
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(32.dp)
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
              }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "⚡ AI 10GB Space Recovery",
                style = MaterialTheme.typography.titleSmall,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
              )
              Text(
                text = "Tap to calculate instant 10GB memory preservation plan",
                style = MaterialTheme.typography.bodySmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
              )
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
          }
        }
      }

      // Storage Health & Memory Vault Badge
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Card(
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            modifier = Modifier.weight(1f)
          ) {
            Row(
              modifier = Modifier.padding(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.Default.HealthAndSafety, contentDescription = null, tint = Color(0xFF4CAF50), modifier = Modifier.size(20.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Column {
                Text("Health Score", style = MaterialTheme.typography.labelSmall, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("74/100 (Fair)", style = MaterialTheme.typography.bodySmall, fontSize = 11.sp, fontWeight = FontWeight.Bold)
              }
            }
          }

          Card(
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
            modifier = Modifier.weight(1f)
          ) {
            Row(
              modifier = Modifier.padding(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Column {
                Text("Memory Vault", style = MaterialTheme.typography.labelSmall, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("4,120 Protected", style = MaterialTheme.typography.bodySmall, fontSize = 11.sp, fontWeight = FontWeight.Bold)
              }
            }
          }
        }
      }

      // Friendly memory message banner
      item {
        Card(
          shape = RoundedCornerShape(12.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              Icons.Default.Favorite,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text(
                text = "Protect Memories First",
                style = MaterialTheme.typography.titleSmall,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
              )
              Text(
                text = "Your memories matter. Let's make room for more.",
                style = MaterialTheme.typography.bodySmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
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

          val whatsappCount = files.count { it.category == FileCategory.WHATSAPP_MEDIA }
          val downloadsCount = files.count { it.category == FileCategory.DOWNLOADS_CACHE }

          CategoryCard(
            title = "Duplicate Photos",
            subtitle = "$duplicatesCount exact duplicate groups found",
            sizeText = "28.4 MB",
            icon = Icons.Default.FileCopy,
            accentColor = MaterialTheme.colorScheme.primary,
            onClick = { onNavigateToCategory(FileCategory.DUPLICATE) }
          )

          CategoryCard(
            title = "Similar Photos & Bursts",
            subtitle = "$similarCount burst & repeated shots",
            sizeText = "35.9 MB",
            icon = Icons.Default.BurstMode,
            accentColor = MaterialTheme.colorScheme.secondary,
            onClick = { onNavigateToCategory(FileCategory.SIMILAR) }
          )

          CategoryCard(
            title = "WhatsApp Media & Memes",
            subtitle = "$whatsappCount forwarded images & greetings",
            sizeText = "40.3 MB",
            icon = Icons.Default.Chat,
            accentColor = Color(0xFF25D366),
            onClick = { onNavigateToCategory(FileCategory.WHATSAPP_MEDIA) }
          )

          CategoryCard(
            title = "Downloads & Unused APKs",
            subtitle = "$downloadsCount leftover installer packages",
            sizeText = "205.2 MB",
            icon = Icons.Default.Download,
            accentColor = MaterialTheme.colorScheme.tertiary,
            onClick = { onNavigateToCategory(FileCategory.DOWNLOADS_CACHE) }
          )

          CategoryCard(
            title = "Blurry & Out of Focus",
            subtitle = "$blurryCount blurry images",
            sizeText = "20.6 MB",
            icon = Icons.Default.BlurOn,
            accentColor = MaterialTheme.colorScheme.tertiary,
            onClick = { onNavigateToCategory(FileCategory.BLURRY) }
          )

          CategoryCard(
            title = "Screenshots",
            subtitle = "$screenshotsCount old screenshots",
            sizeText = "7.4 MB",
            icon = Icons.Default.Screenshot,
            accentColor = MaterialTheme.colorScheme.primary,
            onClick = { onNavigateToCategory(FileCategory.SCREENSHOT) }
          )

          CategoryCard(
            title = "Large Videos",
            subtitle = "$largeVideosCount heavy video files (>100MB)",
            sizeText = "2.74 GB",
            icon = Icons.Default.VideoFile,
            accentColor = MaterialTheme.colorScheme.error,
            onClick = { onNavigateToCategory(FileCategory.LARGE_VIDEO) }
          )

          CategoryCard(
            title = "Storage Locations & Drive",
            subtitle = "Phone memory, SD Card & Google Drive",
            sizeText = "Manage",
            icon = Icons.Default.Cloud,
            accentColor = MaterialTheme.colorScheme.primary,
            onClick = onNavigateToCloud
          )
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
