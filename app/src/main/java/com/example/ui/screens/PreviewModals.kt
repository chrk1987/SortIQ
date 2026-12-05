package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.FileCategory
import com.example.data.FileItem
import kotlinx.coroutines.delay

@Composable
fun PhotoFullscreenPreview(
  currentFile: FileItem,
  allFiles: List<FileItem>,
  onToggleSelection: (String) -> Unit,
  onDismiss: () -> Unit
) {
  var currentIndex by remember {
    mutableIntStateOf(allFiles.indexOfFirst { it.id == currentFile.id }.coerceAtLeast(0))
  }
  val activeFile = allFiles.getOrNull(currentIndex) ?: currentFile

  BackHandler {
    onDismiss()
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black.copy(alpha = 0.95f))
    ) {
      // Top Bar: Back, Title, Index, Close
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 20.dp)
          .align(Alignment.TopCenter),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        IconButton(onClick = onDismiss) {
          Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(
            text = "${currentIndex + 1} of ${allFiles.size}",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 11.sp
          )
          Text(
            text = activeFile.title,
            style = MaterialTheme.typography.titleSmall,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            fontSize = 13.sp
          )
        }

        Surface(
          shape = RoundedCornerShape(6.dp),
          color = if (activeFile.isOriginal) Color(0xFF2E7D32) else Color(0xFFD32F2F)
        ) {
          Text(
            text = if (activeFile.isOriginal) "ORIGINAL" else "DUPLICATE",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            fontSize = 9.sp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
          )
        }
      }

      // Center High-Res Photo Canvas Representation
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(horizontal = 24.dp, vertical = 80.dp),
        contentAlignment = Alignment.Center
      ) {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E24)),
          modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
        ) {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
          ) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center
            ) {
              Icon(
                imageVector = when (activeFile.category) {
                  FileCategory.DUPLICATE -> Icons.Default.FileCopy
                  FileCategory.SIMILAR -> Icons.Default.BurstMode
                  FileCategory.BLURRY -> Icons.Default.BlurOn
                  FileCategory.WHATSAPP_MEDIA -> Icons.Default.Chat
                  else -> Icons.Default.PhotoLibrary
                },
                contentDescription = null,
                tint = if (activeFile.category == FileCategory.WHATSAPP_MEDIA) Color(0xFF25D366) else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(72.dp)
              )
              Spacer(modifier = Modifier.height(16.dp))
              Text(
                text = "Full Resolution Preview",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = "${activeFile.resolution} • ${activeFile.fileSize}",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 11.sp
              )
              if (activeFile.groupTag.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  text = activeFile.groupTag,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                  fontWeight = FontWeight.SemiBold,
                  fontSize = 11.sp
                )
              }
            }
          }
        }

        // Navigation Arrows for Multi-File Browsing
        if (allFiles.size > 1) {
          if (currentIndex > 0) {
            IconButton(
              onClick = { currentIndex-- },
              modifier = Modifier
                .align(Alignment.CenterStart)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
            ) {
              Icon(Icons.Default.ChevronLeft, contentDescription = "Previous", tint = Color.White)
            }
          }

          if (currentIndex < allFiles.size - 1) {
            IconButton(
              onClick = { currentIndex++ },
              modifier = Modifier
                .align(Alignment.CenterEnd)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
            ) {
              Icon(Icons.Default.ChevronRight, contentDescription = "Next", tint = Color.White)
            }
          }
        }
      }

      // Bottom Bar with Details & Select Action
      Surface(
        color = Color(0xFF1E1E24),
        modifier = Modifier
          .fillMaxWidth()
          .align(Alignment.BottomCenter),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text(
              text = if (activeFile.isSelected) "Marked for Cleanup" else "Preserved in Storage",
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.Bold,
              color = if (activeFile.isSelected) MaterialTheme.colorScheme.error else Color.White,
              fontSize = 13.sp
            )
            Text(
              text = "Free up ${activeFile.fileSize} on deletion",
              style = MaterialTheme.typography.bodySmall,
              color = Color.White.copy(alpha = 0.7f),
              fontSize = 10.sp
            )
          }

          Button(
            onClick = { onToggleSelection(activeFile.id) },
            colors = ButtonDefaults.buttonColors(
              containerColor = if (activeFile.isSelected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            ),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
          ) {
            Icon(
              if (activeFile.isSelected) Icons.Default.Check else Icons.Default.DeleteOutline,
              contentDescription = null,
              modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (activeFile.isSelected) "Selected" else "Select to Clean", fontSize = 11.sp)
          }
        }
      }
    }
  }
}

@Composable
fun VideoFullscreenPreview(
  file: FileItem,
  allFiles: List<FileItem> = emptyList(),
  onToggleSelection: (String) -> Unit,
  onDismiss: () -> Unit
) {
  var currentIndex by remember {
    mutableIntStateOf(if (allFiles.isNotEmpty()) allFiles.indexOfFirst { it.id == file.id }.coerceAtLeast(0) else 0)
  }
  val activeFile = if (allFiles.isNotEmpty()) (allFiles.getOrNull(currentIndex) ?: file) else file

  var isPlaying by remember { mutableStateOf(true) }
  var progress by remember { mutableFloatStateOf(0.15f) }

  BackHandler {
    onDismiss()
  }

  // Simulating video playback timer
  LaunchedEffect(isPlaying, currentIndex) {
    progress = 0.05f
    while (isPlaying) {
      delay(400)
      progress = (progress + 0.05f).coerceIn(0f, 1f)
      if (progress >= 1f) {
        progress = 0f
      }
    }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black)
    ) {
      // Top Bar: Back, Video Title, Close
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 20.dp)
          .align(Alignment.TopCenter),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        IconButton(onClick = onDismiss) {
          Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(
            text = if (allFiles.size > 1) "${currentIndex + 1} of ${allFiles.size} • Video Player" else "Video Player Preview",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 11.sp
          )
          Text(
            text = activeFile.title,
            style = MaterialTheme.typography.titleSmall,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 13.sp
          )
        }

        Surface(
          shape = RoundedCornerShape(6.dp),
          color = MaterialTheme.colorScheme.error
        ) {
          Text(
            text = "HEAVY VIDEO",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            fontSize = 9.sp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
          )
        }
      }

      // Center Video Playback Canvas
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(horizontal = 16.dp, vertical = 80.dp),
        contentAlignment = Alignment.Center
      ) {
        Card(
          shape = RoundedCornerShape(14.dp),
          colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E24)),
          modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clickable { isPlaying = !isPlaying }
        ) {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Icon(
                Icons.Default.VideoFile,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(56.dp)
              )
              Spacer(modifier = Modifier.height(8.dp))
              Text(
                text = activeFile.resolution,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = "File Size: ${activeFile.fileSize}",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 11.sp
              )
            }

            // Big Play/Pause overlay button
            Surface(
              shape = CircleShape,
              color = Color.Black.copy(alpha = 0.6f),
              modifier = Modifier
                .size(56.dp)
                .clickable { isPlaying = !isPlaying }
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                  contentDescription = if (isPlaying) "Pause" else "Play",
                  tint = Color.White,
                  modifier = Modifier.size(32.dp)
                )
              }
            }
          }
        }

        // Multi-Video Navigation Arrows
        if (allFiles.size > 1) {
          if (currentIndex > 0) {
            IconButton(
              onClick = { currentIndex-- },
              modifier = Modifier
                .align(Alignment.CenterStart)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
            ) {
              Icon(Icons.Default.ChevronLeft, contentDescription = "Previous", tint = Color.White)
            }
          }

          if (currentIndex < allFiles.size - 1) {
            IconButton(
              onClick = { currentIndex++ },
              modifier = Modifier
                .align(Alignment.CenterEnd)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
            ) {
              Icon(Icons.Default.ChevronRight, contentDescription = "Next", tint = Color.White)
            }
          }
        }
      }

      // Bottom Video Controls & Safe Cleanup Selection
      Surface(
        color = Color(0xFF1E1E24),
        modifier = Modifier
          .fillMaxWidth()
          .align(Alignment.BottomCenter),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
      ) {
        Column(modifier = Modifier.padding(14.dp)) {
          // Playback Scrubber Bar
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(
              text = "01:12",
              style = MaterialTheme.typography.labelSmall,
              color = Color.White.copy(alpha = 0.7f),
              fontSize = 10.sp
            )
            Text(
              text = activeFile.duration,
              style = MaterialTheme.typography.labelSmall,
              color = Color.White.copy(alpha = 0.7f),
              fontSize = 10.sp
            )
          }
          Spacer(modifier = Modifier.height(4.dp))
          LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
              .fillMaxWidth()
              .height(4.dp)
              .clip(RoundedCornerShape(2.dp)),
            color = MaterialTheme.colorScheme.error
          )

          Spacer(modifier = Modifier.height(12.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
              Text(
                text = if (activeFile.isSelected) "Selected for Deletion" else "Currently Preserved",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = if (activeFile.isSelected) MaterialTheme.colorScheme.error else Color.White,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              Text(
                text = "Recovers ${activeFile.fileSize} instantly",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }

            Button(
              onClick = { onToggleSelection(activeFile.id) },
              colors = ButtonDefaults.buttonColors(
                containerColor = if (activeFile.isSelected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
              ),
              shape = RoundedCornerShape(8.dp),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
              Icon(
                if (activeFile.isSelected) Icons.Default.Check else Icons.Default.DeleteOutline,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(if (activeFile.isSelected) "Selected" else "Select to Clean", fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
          }
        }
      }
    }
  }
}
