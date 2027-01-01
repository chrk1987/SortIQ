package com.storiq.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.Formatters
import com.storiq.app.data.RecycleBin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Files deleted from All files in the last 30 days: put them back, or remove them for good. */
@Composable
internal fun RecentlyDeletedDialog(onDismiss: () -> Unit, onChanged: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var reload by remember { mutableIntStateOf(0) }
  var entries by remember { mutableStateOf<List<RecycleBin.Entry>?>(null) }
  var selected by remember { mutableStateOf(emptySet<String>()) }
  var confirmEmpty by remember { mutableStateOf(false) }
  LaunchedEffect(reload) {
    entries = withContext(Dispatchers.IO) { RecycleBin.purgeOld(); RecycleBin.list() }
    selected = selected.filter { s -> entries.orEmpty().any { it.binName == s } }.toSet()
  }
  val list = entries.orEmpty()
  val picked = list.filter { it.binName in selected }

  fun act(restore: Boolean, which: List<RecycleBin.Entry>) = scope.launch {
    val msg = withContext(Dispatchers.IO) {
      if (restore) RecycleBin.restore(context, which).let { "Put back $it ${if (it == 1) "file" else "files"}" }
      else "Freed ${Formatters.size(RecycleBin.deleteForGood(which))}"
    }
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    selected = emptySet(); reload++; onChanged()
  }

  FullScreenDialog(onDismissRequest = onDismiss) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
          Text("Recently deleted", fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
          if (list.isNotEmpty()) TextButton(onClick = { confirmEmpty = true }) { Text("Empty", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        }
        Text(
          "Documents and other files you delete in All files stay here for ${RecycleBin.KEEP_DAYS} days, then go for good. " +
            "They still use space until then: ${Formatters.size(list.sumOf { it.size })}.",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
        )
        if (entries != null && list.isEmpty()) Box(Modifier.fillMaxWidth().padding(top = 60.dp), contentAlignment = Alignment.Center) {
          Text("Nothing here", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.weight(1f)) {
          items(list, key = { it.binName }) { e ->
            val on = e.binName in selected
            Row(
              Modifier.fillMaxWidth().clickable { selected = if (on) selected - e.binName else selected + e.binName }.padding(horizontal = 18.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
              Spacer(Modifier.width(12.dp))
              Column(Modifier.weight(1f)) {
                Text(e.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                  "${Formatters.size(e.size)} · from ${e.folder.ifBlank { "Phone" }} · ${e.daysLeft()} days left",
                  fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
              }
              Icon(
                if (on) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, Modifier.size(20.dp),
                tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            HorizontalDivider(Modifier.padding(start = 52.dp))
          }
        }
        if (picked.isNotEmpty()) Surface(tonalElevation = 6.dp, color = MaterialTheme.colorScheme.primaryContainer) {
          Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).navigationBarsPadding(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${picked.size} selected · ${Formatters.size(picked.sumOf { it.size })}", fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { act(false, picked) }) { Text("Delete now", fontSize = 11.sp, maxLines = 1, softWrap = false) }
            TextButton(onClick = { act(true, picked) }) { Text("Put back", fontSize = 11.sp, maxLines = 1, softWrap = false) }
          }
        }
      }
    }
    if (confirmEmpty) AlertDialog(
      onDismissRequest = { confirmEmpty = false },
      title = { Text("Empty the bin?", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
      text = { Text("${list.size} files (${Formatters.size(list.sumOf { it.size })}) are removed for good. This can't be undone.", fontSize = 13.sp) },
      confirmButton = { TextButton(onClick = { confirmEmpty = false; act(false, list) }) { Text("Empty", fontSize = 13.sp, maxLines = 1, softWrap = false) } },
      dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
    )
  }
}
