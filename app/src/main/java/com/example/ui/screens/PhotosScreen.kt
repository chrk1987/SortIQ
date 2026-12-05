package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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

@Composable
fun PhotosScreen(
  files: List<FileItem>,
  initialCategory: FileCategory = FileCategory.DUPLICATE,
  onToggleSelection: (String) -> Unit,
  onNavigateToCleanup: () -> Unit
) {
  var selectedTab by remember {
    mutableStateOf(
      when (initialCategory) {
        FileCategory.SIMILAR -> 1
        FileCategory.BLURRY -> 2
        FileCategory.SCREENSHOT -> 3
        FileCategory.WHATSAPP_MEDIA -> 4
        FileCategory.DOWNLOADS_CACHE -> 5
        else -> 0
      }
    )
  }

  val categories = listOf(
    "Duplicates" to FileCategory.DUPLICATE,
    "Similar" to FileCategory.SIMILAR,
    "Blurry" to FileCategory.BLURRY,
    "Screenshots" to FileCategory.SCREENSHOT,
    "WhatsApp" to FileCategory.WHATSAPP_MEDIA,
    "Downloads" to FileCategory.DOWNLOADS_CACHE
  )

  val activeCategory = categories[selectedTab].second
  val filteredFiles = files.filter { it.category == activeCategory }
  val selectedCount = files.count { it.isSelected }

  var previewFile by remember { mutableStateOf<FileItem?>(null) }
  val currentPreviewFile = files.find { it.id == previewFile?.id } ?: previewFile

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
        Text("Photos Cleanup", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (selectedCount > 0) {
          Badge(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
          ) {
            Text("$selectedCount selected", modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 11.sp)
          }
        }
      }

      // Tabs
      ScrollableTabRow(
        selectedTabIndex = selectedTab,
        edgePadding = 12.dp,
        modifier = Modifier.fillMaxWidth()
      ) {
        categories.forEachIndexed { index, (title, _) ->
          Tab(
            selected = selectedTab == index,
            onClick = { selectedTab = index },
            text = { Text(title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp) }
          )
        }
      }

      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
          .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        if (filteredFiles.isEmpty()) {
          item {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
              contentAlignment = Alignment.Center
            ) {
              Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                  Icons.Default.CheckCircle,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text("No items found in this category!", style = MaterialTheme.typography.titleSmall)
                Text("Your storage is clean here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        } else {
          item {
            Text(
              text = "Tap any photo to view in fullscreen preview. Originals are preserved.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              fontSize = 10.sp
            )
          }

          items(filteredFiles, key = { it.id }) { file ->
            PhotoFileCard(
              file = file,
              onToggle = { onToggleSelection(file.id) },
              onPreview = { previewFile = file }
            )
          }
        }

        item {
          Spacer(modifier = Modifier.height(if (selectedCount > 0) 56.dp else 8.dp))
        }
      }
    }

    // Clean Action Bar at bottom if selected
    if (selectedCount > 0) {
      Surface(
        tonalElevation = 6.dp,
        color = MaterialTheme.colorScheme.primaryContainer,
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
            text = "$selectedCount photos selected",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
          )
          Button(
            onClick = onNavigateToCleanup,
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            modifier = Modifier.testTag("photos_clean_btn")
          ) {
            Text("Clean Selected", fontSize = 11.sp)
          }
        }
      }
    }

    // Fullscreen Preview Modal
    if (previewFile != null && currentPreviewFile != null) {
      PhotoFullscreenPreview(
        currentFile = currentPreviewFile,
        allFiles = filteredFiles,
        onToggleSelection = onToggleSelection,
        onDismiss = { previewFile = null }
      )
    }
  }
}

val MaterialMatrixColorPrimaryContainer: Color
  @Composable get() = MaterialTheme.colorScheme.primaryContainer

@Composable
fun PhotoFileCard(
  file: FileItem,
  onToggle: () -> Unit,
  onPreview: () -> Unit
) {
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (file.isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
      else MaterialTheme.colorScheme.surface
    ),
    border = if (file.isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onPreview)
      .testTag("file_card_${file.id}")
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Box(
        modifier = Modifier
          .size(56.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
      ) {
        Icon(
          imageVector = when (file.category) {
            FileCategory.DUPLICATE -> Icons.Default.FileCopy
            FileCategory.SIMILAR -> Icons.Default.BurstMode
            FileCategory.BLURRY -> Icons.Default.BlurOn
            FileCategory.WHATSAPP_MEDIA -> Icons.Default.Chat
            FileCategory.DOWNLOADS_CACHE -> Icons.Default.Download
            else -> Icons.Default.Screenshot
          },
          contentDescription = null,
          tint = if (file.category == FileCategory.WHATSAPP_MEDIA) Color(0xFF25D366) else MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(24.dp)
        )
        if (file.isOriginal) {
          Surface(
            color = MaterialTheme.colorScheme.primary,
            shape = RoundedCornerShape(bottomEnd = 6.dp),
            modifier = Modifier.align(Alignment.TopStart)
          ) {
            Text(
              text = "ORIGINAL",
              style = MaterialTheme.typography.labelSmall,
              fontSize = 7.sp,
              color = Color.White,
              modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
            )
          }
        }
        Surface(
          color = Color.Black.copy(alpha = 0.6f),
          shape = RoundedCornerShape(topStart = 6.dp),
          modifier = Modifier.align(Alignment.BottomEnd)
        ) {
          Icon(
            Icons.Default.ZoomIn,
            contentDescription = "Tap to preview",
            tint = Color.White,
            modifier = Modifier
              .size(14.dp)
              .padding(1.dp)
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
          fontSize = 10.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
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
          if (file.groupTag.isNotEmpty()) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = file.groupTag,
              style = MaterialTheme.typography.labelSmall,
              fontSize = 9.sp,
              color = MaterialTheme.colorScheme.secondary,
              fontWeight = FontWeight.SemiBold
            )
          }
          if (file.confidenceScore < 1.0f) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = "Blur: ${(file.confidenceScore * 100).toInt()}%",
              style = MaterialTheme.typography.labelSmall,
              fontSize = 9.sp,
              color = MaterialTheme.colorScheme.error,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      }

      Checkbox(
        checked = file.isSelected,
        onCheckedChange = { onToggle() },
        modifier = Modifier.testTag("checkbox_${file.id}")
      )
    }
  }
}
