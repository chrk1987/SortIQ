package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun ScanProgressModal(
  onScanFinished: () -> Unit
) {
  var progressStep by remember { mutableIntStateOf(0) }
  val steps = listOf(
    "Scanning MediaStore and file directories...",
    "Analyzing exact duplicate photos with SHA-256...",
    "Comparing visual similarity & burst shots...",
    "Evaluating blur confidence scores...",
    "Scan complete! Found cleanup opportunities."
  )

  LaunchedEffect(Unit) {
    for (i in 0..4) {
      delay(700)
      progressStep = i
    }
    delay(500)
    onScanFinished()
  }

  AlertDialog(
    onDismissRequest = {},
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
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(
          text = steps[progressStep.coerceIn(0, steps.size - 1)],
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
    },
    confirmButton = {}
  )
}

@Composable
fun CleanupConfirmationModal(
  selectedCount: Int,
  estimatedSpace: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    icon = {
      Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.error)
    },
    title = { Text("Confirm Cleanup", fontWeight = FontWeight.Bold) },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Text("You have selected $selectedCount items.")
        Text("Estimated space to free: $estimatedSpace", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(
          text = "Warning: Permanent deletion may not be recoverable from trash in this prototype.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error
        )
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.testTag("confirm_delete_btn")
      ) {
        Text("Clean Selected")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel")
      }
    }
  )
}
