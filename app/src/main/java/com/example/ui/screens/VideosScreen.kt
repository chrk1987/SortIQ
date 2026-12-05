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
fun VideosScreen(
  files: List<FileItem>,
  onToggleSelection: (String) -> Unit,
  onNavigateToCleanup: () -> Unit
) {
  val videoFiles = files.filter { it.category == FileCategory.LARGE_VIDEO }
  val selectedCount = files.count { it.isSelected && it.category == FileCategory.LARGE_VIDEO }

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
        Text("Large Videos", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (selectedCount > 0) {
          Badge(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
          ) {
            Text("$selectedCount selected", modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 11.sp)
          }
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
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
          ) {
            Row(
              modifier = Modifier.padding(10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "Tap any video to play and inspect before deleting. Large videos consume gigabytes.",
                style = MaterialTheme.typography.bodySmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onErrorContainer
              )
            }
          }
        }

        items(videoFiles, key = { it.id }) { file ->
          VideoFileCard(
            file = file,
            onToggle = { onToggleSelection(file.id) },
            onPreview = { previewVideo = file }
          )
        }

        item {
          Spacer(modifier = Modifier.height(if (selectedCount > 0) 56.dp else 8.dp))
        }
      }
    }

    if (selectedCount > 0) {
      Surface(
        tonalElevation = 6.dp,
        color = MaterialTheme.colorScheme.errorContainer,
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
            text = "$selectedCount large videos selected",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onErrorContainer
          )
          Button(
            onClick = onNavigateToCleanup,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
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
fun VideoFileCard(
  file: FileItem,
  onToggle: () -> Unit,
  onPreview: () -> Unit
) {
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (file.isSelected) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
      else MaterialTheme.colorScheme.surface
    ),
    border = if (file.isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.error) else null,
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
        Icon(
          Icons.Default.PlayCircle,
          contentDescription = "Play Preview",
          tint = MaterialTheme.colorScheme.error,
          modifier = Modifier.size(28.dp)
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
          color = MaterialTheme.colorScheme.error,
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
            color = MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.SemiBold
          )
        }
      }

      Checkbox(
        checked = file.isSelected,
        onCheckedChange = { onToggle() },
        colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.error)
      )
    }
  }
}
