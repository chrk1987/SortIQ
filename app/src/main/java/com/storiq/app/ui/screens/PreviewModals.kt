package com.storiq.app.ui.screens

import android.content.Context
import android.content.Intent
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.FileSource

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
  val context = LocalContext.current

  BackHandler { onDismiss() }

  Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black)
    ) {
      // Media
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(top = 72.dp, bottom = 96.dp),
        contentAlignment = Alignment.Center
      ) {
        when {
          activeFile.isVideo && activeFile.uri != null -> VideoPlayer(activeFile)
          activeFile.isImage && activeFile.uri != null -> AsyncImage(
            model = activeFile.uri,
            contentDescription = activeFile.title,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
          )
          else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FileThumbnail(activeFile, Modifier.size(96.dp))
            Spacer(Modifier.height(12.dp))
            Text(activeFile.title, color = Color.White, fontWeight = FontWeight.Bold)
            Text(activeFile.groupTag, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
          }
        }

        if (allFiles.size > 1) {
          if (currentIndex > 0) {
            IconButton(
              onClick = { currentIndex-- },
              modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
            ) { Icon(Icons.Default.ChevronLeft, contentDescription = "Previous", tint = Color.White) }
          }
          if (currentIndex < allFiles.size - 1) {
            IconButton(
              onClick = { currentIndex++ },
              modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
            ) { Icon(Icons.Default.ChevronRight, contentDescription = "Next", tint = Color.White) }
          }
        }
      }

      // Top bar
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .background(Color.Black.copy(alpha = 0.6f))
          .statusBarsPadding()
          .padding(horizontal = 8.dp, vertical = 8.dp)
          .align(Alignment.TopCenter),
        verticalAlignment = Alignment.CenterVertically
      ) {
        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White) }
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
          Text(
            text = "${currentIndex + 1} of ${allFiles.size} · ${activeFile.fileSize}",
            color = Color.White.copy(alpha = 0.7f),
            fontSize = 11.sp
          )
          Text(
            text = activeFile.title,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 13.sp
          )
        }
        if (activeFile.source == FileSource.MEDIA_STORE && activeFile.uri != null) {
          IconButton(onClick = { shareFile(context, activeFile) }) {
            Icon(Icons.Default.Share, contentDescription = "Share or back up", tint = Color.White)
          }
        }
        StatusChip(activeFile)
      }

      // Bottom bar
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
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = if (activeFile.isSelected) "Marked for cleanup" else "Kept",
              fontWeight = FontWeight.Bold,
              color = if (activeFile.isSelected) MaterialTheme.colorScheme.error else Color.White,
              fontSize = 13.sp
            )
            Text(
              text = listOf(activeFile.resolution, activeFile.date, activeFile.groupTag).filter { it.isNotBlank() }.joinToString(" · "),
              color = Color.White.copy(alpha = 0.7f),
              fontSize = 10.sp,
              maxLines = 2,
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
            Text(if (activeFile.isSelected) "Selected" else "Select to clean", fontSize = 11.sp, maxLines = 1, softWrap = false)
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
) = PhotoFullscreenPreview(
  currentFile = file,
  allFiles = allFiles.ifEmpty { listOf(file) },
  onToggleSelection = onToggleSelection,
  onDismiss = onDismiss
)

@Composable
private fun StatusChip(file: FileItem) {
  val (label, color) = when {
    file.isOriginal && file.category == FileCategory.SIMILAR -> "BEST SHOT" to Color(0xFF2E7D32)
    file.isOriginal -> "ORIGINAL" to Color(0xFF2E7D32)
    file.category == FileCategory.DUPLICATE -> "COPY" to Color(0xFFD32F2F)
    file.category == FileCategory.BLURRY -> "BLURRY ${(file.confidenceScore * 100).toInt()}%" to Color(0xFFEF6C00)
    file.category == FileCategory.LARGE_VIDEO -> "HEAVY" to Color(0xFFD32F2F)
    else -> return
  }
  Surface(shape = RoundedCornerShape(6.dp), color = color) {
    Text(label, color = Color.White, fontSize = 9.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
  }
}

@Composable
private fun VideoPlayer(file: FileItem) {
  key(file.id) {
    AndroidView(
      factory = { ctx ->
        VideoView(ctx).apply {
          val controller = MediaController(ctx)
          controller.setAnchorView(this)
          setMediaController(controller)
          setVideoURI(file.uri)
          setOnPreparedListener { it.isLooping = false; start() }
        }
      },
      onRelease = { it.stopPlayback() },
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(8.dp))
    )
  }
}

/** Opens the system share sheet so the user can back the file up (e.g. Google Drive) before deleting. */
fun shareFile(context: Context, file: FileItem) {
  val uri = file.uri ?: return
  val send = Intent(Intent.ACTION_SEND).apply {
    type = file.mimeType.ifBlank { "*/*" }
    putExtra(Intent.EXTRA_STREAM, uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  context.startActivity(Intent.createChooser(send, "Back up or share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Shares several media files at once (used for "back up large videos"). */
fun shareFiles(context: Context, files: List<FileItem>) {
  val uris = ArrayList(files.mapNotNull { it.uri }.filter { it.scheme == "content" })
  if (uris.isEmpty()) return
  val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
    type = if (files.all { it.isVideo }) "video/*" else "*/*"
    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  context.startActivity(Intent.createChooser(send, "Back up to…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
