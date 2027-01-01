package com.storiq.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.CleanupHistoryEntry
import com.storiq.app.data.Formatters
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Timeline of past cleanups, newest first, grouped by month, with the running total freed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupHistoryScreen(
  history: List<CleanupHistoryEntry>,
  onBack: () -> Unit,
  onClear: () -> Unit = {}
) {
  BackHandler { onBack() }
  var confirmClear by remember { mutableStateOf(false) }
  // Running total up to and including each cleanup (counted from the oldest).
  val runningTotal = remember(history) {
    var sum = 0L
    history.sortedBy { it.timestampMillis }.associate { e -> sum += e.bytesFreed; e.id to sum }
  }
  val totalBytes = history.sumOf { it.bytesFreed }
  val totalItems = history.sumOf { it.itemsCount }
  val monthFmt = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }
  val byMonth = remember(history) {
    history.sortedByDescending { it.timestampMillis }.groupBy { monthFmt.format(Date(it.timestampMillis)) }
  }

  Scaffold(
    topBar = {
      if (LocalCleanUi.current) CleanBackBar("Cleanup history", onBack) {
        if (history.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear", maxLines = 1, softWrap = false) }
      } else TopAppBar(
        title = { Text("Cleanup History", fontWeight = FontWeight.Bold) },
        navigationIcon = {
          IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        },
        actions = { if (history.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear", maxLines = 1, softWrap = false) } }
      )
    }
  ) { pad ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp),
      contentPadding = PaddingValues(vertical = 12.dp)
    ) {
      if (history.isEmpty()) {
        item {
          Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
              Spacer(Modifier.height(12.dp))
              Text("No cleanup history yet", style = MaterialTheme.typography.titleMedium)
            }
          }
        }
        return@LazyColumn
      }

      item {
        Card(
          shape = RoundedCornerShape(16.dp),
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
          modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
        ) {
          Column(Modifier.padding(16.dp)) {
            Text("Total freed with StorIQ", fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(Formatters.size(totalBytes), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
              "$totalItems items in ${history.size} cleanup${if (history.size == 1) "" else "s"}",
              fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer
            )
          }
        }
      }

      byMonth.forEach { (month, entries) ->
        item(key = "m_$month") {
          Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(month, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.weight(1f))
            Text(Formatters.size(entries.sumOf { it.bytesFreed }), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
          }
        }
        items(entries, key = { it.id }) { entry ->
          TimelineRow(entry, runningTotal[entry.id] ?: entry.bytesFreed, isLast = entry == entries.last())
        }
      }
    }
  }

  if (confirmClear) {
    AlertDialog(
      onDismissRequest = { confirmClear = false },
      title = { Text("Clear cleanup history?") },
      text = { Text("This only removes the log. Nothing else changes.") },
      confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text("Clear", maxLines = 1, softWrap = false) } },
      dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel", maxLines = 1, softWrap = false) } }
    )
  }
}

@Composable
private fun TimelineRow(entry: CleanupHistoryEntry, totalSoFar: Long, isLast: Boolean) {
  val line = MaterialTheme.colorScheme.outlineVariant
  val dot = MaterialTheme.colorScheme.primary
  Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
    // Dot and connecting line.
    Canvas(Modifier.width(24.dp).fillMaxHeight()) {
      val x = size.width / 2
      val y = 18.dp.toPx()
      drawLine(line, Offset(x, 0f), Offset(x, if (isLast) y else size.height), strokeWidth = 2.dp.toPx())
      drawCircle(dot, radius = 6.dp.toPx(), center = Offset(x, y))
    }
    Spacer(Modifier.width(8.dp))
    Card(shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).padding(bottom = 8.dp)) {
      Column(Modifier.fillMaxWidth().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text("Freed ${entry.spaceFreed}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 15.sp)
          Spacer(Modifier.weight(1f))
          Text(entry.timestamp, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("${entry.itemsCount} items · ${entry.description}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Total so far: ${Formatters.size(totalSoFar)}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
      }
    }
  }
}
