package com.storiq.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import com.storiq.app.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storiq.app.data.Formatters
import com.storiq.app.data.GalleryFolders
import com.storiq.app.data.PhoneBrowser
import com.storiq.app.data.audio.PartyQueue
import com.storiq.app.ui.components.AppSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One switch per folder: shown in the gallery or not (nothing moves). */
@Composable
internal fun GalleryFoldersDialog(onDismiss: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var folders by remember { mutableStateOf<List<GalleryFolders.Folder>?>(null) }
  var hidden by remember { mutableStateOf(emptyMap<String, Boolean>()) }
  LaunchedEffect(Unit) {
    folders = withContext(Dispatchers.IO) { GalleryFolders.list(context) }
    hidden = folders.orEmpty().associate { it.path to it.hidden }
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Folders in the gallery", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Column {
        Text("Switch a folder off to keep it out of the gallery. Nothing is moved or deleted; switch it back any time. StorIQ still shows them in All files.",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val list = folders
        if (list == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
        else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(top = 8.dp)) {
          items(list, key = { it.path }) { f ->
            val isHidden = hidden[f.path] ?: f.hidden
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text(f.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${f.where} · ${f.count} · ${Formatters.size(f.bytes)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
              AppSwitch(checked = !isHidden, onCheckedChange = { show ->
                scope.launch {
                  val ok = withContext(Dispatchers.IO) { GalleryFolders.setHidden(context, f.path, !show) }
                  if (ok) hidden = hidden + (f.path to !show)
                  else android.widget.Toast.makeText(context, "Couldn't change this folder", android.widget.Toast.LENGTH_SHORT).show()
                }
              })
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Done", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
  )
}

/** The phone's files in a laptop's browser over Wi-Fi. Stops when closed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LaptopSheet(onClose: () -> Unit) {
  val context = LocalContext.current
  val st by PhoneBrowser.state.collectAsStateWithLifecycle()
  var noWifi by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) { noWifi = withContext(Dispatchers.IO) { runCatching { PhoneBrowser.start(context) }.getOrNull() } == null }
  androidx.compose.runtime.DisposableEffect(Unit) { onDispose { PhoneBrowser.stop() } }
  ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
      Text("Open on a laptop", fontSize = 15.sp, fontWeight = FontWeight.Bold)
      Text("On a laptop on the same Wi-Fi, type the address below in the browser (or scan the code with a phone). Open folders, download files or whole folders, and upload into any folder. To back up photos, press Back up photos on the laptop (Chrome or Edge) and pick a folder: only new ones are copied next time. Keep this open while you use it.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
      val s = st
      when {
        s != null -> {
          val qr = remember(s.qrUrl) { PartyQueue.qr(s.qrUrl) }
          Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(s.url, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Image(qr.asImageBitmap(), contentDescription = "QR code for the laptop", modifier = Modifier.size(180.dp).padding(top = 8.dp))
            if (s.pin.isNotEmpty()) PinNote(s.pin)
          }
          if (s.downloads + s.uploads > 0) Text("${s.downloads} downloaded · ${s.uploads} uploaded" + (if (s.last.isNotBlank()) " · last: ${s.last}" else ""),
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
          Spacer(Modifier.size(10.dp))
          OutlinedButton(onClick = onClose, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) { Text("Stop", fontSize = 13.sp, maxLines = 1, softWrap = false) }
        }
        noWifi -> Text("Connect to Wi-Fi first (the laptop on the same Wi-Fi), or turn on your hotspot and join it from the laptop.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        else -> Text("Starting…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}


/** Tidy Downloads: loose files into PDFs, Photos, Videos… folders; undo; every week. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TidyDownloadsSheet(onClose: () -> Unit) {
  val context = LocalContext.current
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  var plan by remember { mutableStateOf<List<com.storiq.app.data.TidyDownloads.Move>?>(null) }
  var note by remember { mutableStateOf<String?>(null) }
  var canUndo by remember { mutableStateOf(com.storiq.app.data.TidyDownloads.canUndo(context)) }
  var weekly by remember { mutableStateOf(com.storiq.app.data.TidyDownloads.isWeekly(context)) }
  var busy by remember { mutableStateOf(false) }
  suspend fun reload() { plan = withContext(Dispatchers.IO) { com.storiq.app.data.TidyDownloads.plan() } }
  LaunchedEffect(Unit) { reload() }
  ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
      Text("Tidy Downloads", fontSize = 15.sp, fontWeight = FontWeight.Bold)
      Text("Loose files in Download go into folders by type. Folders already there and files still downloading stay as they are. You can undo the last tidy.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
      val p = plan
      when {
        p == null -> Text("Looking…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p.isEmpty() -> Text("Download is already tidy.", fontSize = 13.sp)
        else -> p.groupBy { it.to.parentFile?.name.orEmpty() }.forEach { (folder, moves) ->
          Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(folder, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
            Text("${moves.size} · ${com.storiq.app.data.Formatters.size(moves.sumOf { it.from.length() })}", fontSize = 11.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
          }
        }
      }
      note?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp)) }
      Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text("Tidy every week", fontSize = 13.sp)
          Text("While the phone charges, with the weekly check.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        com.storiq.app.ui.components.AppSwitch(checked = weekly, onCheckedChange = { weekly = it; com.storiq.app.data.TidyDownloads.setWeekly(context, it) })
      }
      Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (canUndo) OutlinedButton(enabled = !busy, shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f), onClick = {
          busy = true
          scope.launch {
            val n = withContext(Dispatchers.IO) { com.storiq.app.data.TidyDownloads.undo(context) }
            note = "Put $n ${if (n == 1) "file" else "files"} back."; canUndo = false; busy = false; reload()
          }
        }) { Text("Undo last tidy", fontSize = 13.sp, maxLines = 1, softWrap = false) }
        Button(enabled = !busy && !p.isNullOrEmpty(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f), onClick = {
          busy = true
          scope.launch {
            val n = withContext(Dispatchers.IO) { com.storiq.app.data.TidyDownloads.apply(context, p.orEmpty()) }
            note = "Moved $n ${if (n == 1) "file" else "files"} into folders."; canUndo = n > 0 || canUndo; busy = false; reload()
          }
        }) { Text("Tidy now", fontSize = 13.sp, maxLines = 1, softWrap = false) }
      }
    }
  }
}
