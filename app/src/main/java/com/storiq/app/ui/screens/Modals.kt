package com.storiq.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.ScanProgress
import com.storiq.app.data.label

@Composable
fun ScanProgressModal(
  progress: ScanProgress,
  onHide: () -> Unit
) {
  AlertDialog(
    onDismissRequest = onHide,
    icon = {
      Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
    },
    title = { Text("Scanning Storage", fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
      ) {
        LinearProgressIndicator(
          progress = { progress.fraction.coerceIn(0f, 1f) },
          modifier = Modifier.fillMaxWidth()
        )
        Text(
          text = progress.stage.ifBlank { "Preparing…" },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
          text = "All analysis runs on your device. First scans take longer; later scans reuse cached results.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
    },
    confirmButton = {
      TextButton(onClick = onHide) { Text("Run in background", maxLines = 1, softWrap = false) }
    }
  )
}

@Composable
fun CleanupConfirmationModal(
  selectedFiles: List<FileItem>,
  estimatedSpace: String,
  moveToTrash: Boolean,
  trashSupported: Boolean,
  isDeleting: Boolean,
  onMoveToTrashChanged: (Boolean) -> Unit,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit
) {
  val originals = selectedFiles.count { it.isOriginal }
  val byCategory = selectedFiles.groupBy { it.category }

  AlertDialog(
    onDismissRequest = onDismiss,
    icon = {
      Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.error)
    },
    title = { Text("Confirm Cleanup", fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        if (selectedFiles.isEmpty()) {
          Text("Nothing is selected yet. Pick files to clean from Photos or Videos first.")
          return@Column
        }
        Text("${selectedFiles.size} items selected", fontWeight = FontWeight.SemiBold)
        byCategory.forEach { (cat, list) ->
          Text("• ${list.size} ${cat.label()}", style = MaterialTheme.typography.bodySmall)
        }
        Text(
          "Space to free: $estimatedSpace",
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.primary
        )
        if (originals > 0) {
          Text(
            "Heads up: $originals selected file(s) are marked as the original / best shot of their group.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
          )
        }
        // Songs the user marked as favourites or put in playlists: easy to delete by mistake.
        val favs by com.storiq.app.data.audio.MusicLibrary.favourites.collectAsState()
        val lists by com.storiq.app.data.audio.MusicLibrary.playlists.collectAsState()
        val keptSongs = selectedFiles.filter { f -> f.id in favs || lists.values.any { f.id in it } }
        if (keptSongs.isNotEmpty()) {
          Text(
            "Heads up: ${keptSongs.size} song(s) are in your favourites or playlists: " +
              keptSongs.take(3).joinToString(", ") { "\"${it.title}\"" } + if (keptSongs.size > 3) " and more." else ".",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
          )
        }
        if (trashSupported) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable { onMoveToTrashChanged(!moveToTrash) },
            verticalAlignment = Alignment.CenterVertically
          ) {
            Checkbox(checked = moveToTrash, onCheckedChange = onMoveToTrashChanged)
            Column {
              Text("Move to trash instead", style = MaterialTheme.typography.bodyMedium)
              Text(
                "Recoverable for 30 days, but space is only freed when the trash is emptied.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }
        Text(
          text = if (moveToTrash && trashSupported) "Android will ask you to confirm moving these files to the trash."
          else "Android will ask you to confirm. Deleted files cannot be recovered.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        enabled = selectedFiles.isNotEmpty() && !isDeleting,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.testTag("confirm_delete_btn")
      ) {
        Text(if (moveToTrash && trashSupported) "Move to Trash" else "Delete")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel", maxLines = 1, softWrap = false)
      }
    }
  )
}

/** Small shared helper so "select all" bars behave the same on every screen. */
@Composable
fun SelectAllRow(
  label: String,
  allSelected: Boolean,
  onSelectAll: (Boolean) -> Unit,
  modifier: Modifier = Modifier
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween
  ) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(
      onClick = { onSelectAll(!allSelected) },
      contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
      modifier = Modifier.height(32.dp)
    ) {
      Text(if (allSelected) "Clear" else "Select all", fontSize = 13.sp)
    }
  }
}

internal val FileCategory.selectAllHint: String
  get() = when (this) {
    FileCategory.DUPLICATE -> "Select all copies (camera copy kept)"
    FileCategory.SIMILAR -> "Select all but the sharpest shot of each set"
    else -> "Select every file in this list"
  }
