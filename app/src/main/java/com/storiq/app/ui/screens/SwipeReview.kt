package com.storiq.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import kotlinx.coroutines.launch
import kotlin.math.abs

/** One decision per file: delete (swiped left) or keep (swiped right). */
internal object SwipeDecisions {
  /** Files marked to delete, in the order they were swiped; undo takes the last one back. */
  fun toDelete(items: List<FileItem>, deleteIds: Set<String>) = items.filter { it.id in deleteIds }
  fun bytes(items: List<FileItem>, deleteIds: Set<String>) = toDelete(items, deleteIds).sumOf { it.fileSizeBytes }
}

/**
 * Review files one at a time: swipe left (or tap the bin) to delete, right (or tap the tick) to
 * keep. Nothing is deleted until you finish and confirm; then the files go through the normal
 * clean-up (Bin or the phone's own confirmation).
 */
@Composable
fun SwipeReviewScreen(title: String, items: List<FileItem>, onDelete: (List<FileItem>) -> Unit, onDismiss: () -> Unit) {
  var index by remember(items) { mutableIntStateOf(0) }
  val history = remember(items) { mutableStateListOf<Pair<String, Boolean>>() } // (id, deleted)
  val deleteIds = history.filter { it.second }.map { it.first }.toSet()
  val offset = remember { Animatable(0f) }
  val scope = rememberCoroutineScope()
  var confirm by remember { mutableStateOf(false) }
  var askLeave by remember { mutableStateOf(false) }
  val bytes = SwipeDecisions.bytes(items, deleteIds)

  fun decide(delete: Boolean) {
    val f = items.getOrNull(index) ?: return
    scope.launch {
      offset.animateTo(if (delete) -1400f else 1400f)
      history += f.id to delete
      index++
      offset.snapTo(0f)
      if (index >= items.size && deleteIds.size + (if (delete) 1 else 0) > 0) confirm = true
    }
  }
  fun undo() {
    if (history.isEmpty()) return
    history.removeAt(history.lastIndex)
    index = (index - 1).coerceAtLeast(0)
  }
  fun leave() { if (deleteIds.isEmpty()) onDismiss() else askLeave = true }

  BackHandler { leave() }
  FullScreenDialog(onDismissRequest = { leave() }) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().widthIn(max = 720.dp).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = { leave() }) { Icon(Icons.Default.Close, "Close") }
          Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${(index + 1).coerceAtMost(items.size)} of ${items.size} · ${deleteIds.size} to delete · ${Formatters.size(bytes)}",
              fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          IconButton(onClick = { undo() }, enabled = history.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
          TextButton(onClick = { if (deleteIds.isEmpty()) onDismiss() else confirm = true }) { Text("Done", fontSize = 13.sp, maxLines = 1, softWrap = false) }
        }
        Text("Swipe left to delete · right to keep", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Box(Modifier.weight(1f).fillMaxWidth().widthIn(max = 720.dp).padding(18.dp), contentAlignment = Alignment.Center) {
          val f = items.getOrNull(index)
          if (f == null) {
            Text(if (deleteIds.isEmpty()) "All reviewed. Nothing marked to delete." else "All reviewed.", fontSize = 13.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant)
          } else {
            // The next card peeks from behind.
            items.getOrNull(index + 1)?.let { next -> SwipeCard(next, Modifier.fillMaxSize().graphicsLayer { scaleX = 0.94f; scaleY = 0.94f; alpha = 0.6f }) }
            val x = offset.value
            SwipeCard(
              f,
              Modifier.fillMaxSize()
                .graphicsLayer { translationX = x; rotationZ = x / 60f }
                .pointerInput(f.id) {
                  detectDragGestures(
                    onDragEnd = {
                      val v = offset.value
                      when {
                        v < -size.width * 0.28f -> decide(true)
                        v > size.width * 0.28f -> decide(false)
                        else -> scope.launch { offset.animateTo(0f) }
                      }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f) } }
                  ) { change, drag -> change.consume(); scope.launch { offset.snapTo(offset.value + drag.x) } }
                }
            )
            // What letting go now would do.
            if (abs(x) > 40f) {
              val delete = x < 0
              Surface(
                color = (if (delete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary).copy(alpha = 0.9f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.align(if (delete) Alignment.TopEnd else Alignment.TopStart).padding(16.dp)
              ) { Text(if (delete) "Delete" else "Keep", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) }
            }
          }
        }
        items.getOrNull(index)?.let { f ->
          Text(f.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 18.dp))
          Text(listOf(f.fileSize, f.date, f.groupTag).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 18.dp))
        }
        Row(Modifier.fillMaxWidth().widthIn(max = 720.dp).padding(18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          OutlinedButton(onClick = { decide(true) }, enabled = index < items.size, shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Delete", fontSize = 13.sp, maxLines = 1, softWrap = false)
          }
          Button(onClick = { decide(false) }, enabled = index < items.size, shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.Check, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Keep", fontSize = 13.sp, maxLines = 1, softWrap = false)
          }
        }
      }
    }
  }

  if (confirm) {
    val list = SwipeDecisions.toDelete(items, deleteIds)
    AlertDialog(
      onDismissRequest = { confirm = false },
      title = { Text("Delete ${list.size} ${if (list.size == 1) "file" else "files"}?", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
      text = { Text("Frees ${Formatters.size(list.sumOf { it.fileSizeBytes })}. The rest stay as they are.", fontSize = 13.sp) },
      confirmButton = {
        Button(onClick = { confirm = false; onDelete(list); onDismiss() }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
          Text("Delete", fontSize = 13.sp, maxLines = 1, softWrap = false)
        }
      },
      dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep reviewing", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
    )
  }
  if (askLeave) AlertDialog(
    onDismissRequest = { askLeave = false },
    title = { Text("Leave without deleting?", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = { Text("${deleteIds.size} marked files stay on the phone.", fontSize = 13.sp) },
    confirmButton = { TextButton(onClick = { askLeave = false; confirm = true }) { Text("Delete them", fontSize = 13.sp, maxLines = 1, softWrap = false) } },
    dismissButton = { TextButton(onClick = { askLeave = false; onDismiss() }) { Text("Leave", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
  )
}

@Composable
private fun SwipeCard(f: FileItem, modifier: Modifier) {
  Box(modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
    val fallback: @Composable () -> Unit = {
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.InsertDriveFile, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text(f.title, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 18.dp))
      }
    }
    if ((f.isImage || f.isVideo) && f.uri != null) {
      SubcomposeAsyncImage(model = f.uri, contentDescription = f.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(),
        loading = { fallback() }, error = { fallback() })
      if (f.isVideo) Icon(Icons.Default.PlayCircle, null, Modifier.size(56.dp), tint = Color.White.copy(alpha = 0.85f))
    } else fallback()
  }
}
