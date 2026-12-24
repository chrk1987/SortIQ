package com.storiq.desktop

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.awt.Component
import java.awt.Desktop
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.swing.JFileChooser
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun StorIQScreen(state: AppState, window: Component) {
  var showTrash by remember { mutableStateOf(false) }
  Surface(color = MaterialTheme.colorScheme.background) {
    Row(Modifier.fillMaxSize()) {
      Sidebar(state, window, onTrash = { showTrash = true })
      VerticalDivider()
      Column(Modifier.weight(1f).fillMaxHeight()) {
        state.message?.let { Notice(it) { state.message = null } }
        val progress = state.progress
        val result = state.result
        when {
          progress != null -> Scanning(progress, state::stopScan)
          result != null -> Results(state, result)
          else -> Welcome()
        }
      }
    }
  }
  if (showTrash) TrashDialog(state) { showTrash = false }
  if (state.failures.isNotEmpty()) FailuresDialog(state.failures) { state.failures = emptyList() }
}

// -------------------------------------------------------------- left side

@Composable
private fun Sidebar(state: AppState, window: Component, onTrash: () -> Unit) {
  var drives by remember { mutableStateOf(emptyList<Drive>()) }
  LaunchedEffect(state.result) {
    var known: List<Path>? = null
    while (true) { // a disk plugged in while the app is open shows up by itself
      val now = withContext(Dispatchers.IO) { Drives.paths() }
      if (now != known) {
        known = now
        drives = withContext(Dispatchers.IO) { now.mapNotNull(Drives::describe) }
      }
      delay(3000)
    }
  }
  Column(Modifier.width(300.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
    Text("StorIQ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
      SectionTitle("Drives")
      drives.forEach { DriveRow(it, chosen = it.path in state.folders, enabled = !state.busy) { state.addFolder(it.path) } }
      SectionTitle("Folders to scan")
      if (state.folders.isEmpty()) Muted("Click a drive above, or add a folder.")
      state.folders.forEach { folder ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(folder.toString(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
          TextButton({ state.removeFolder(folder) }, enabled = !state.busy) { Text("Remove") }
        }
      }
      OutlinedButton({ chooseFolders(window).forEach(state::addFolder) }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !state.busy) {
        Text("Add folder…")
      }
    }
    TextButton(onTrash, Modifier.fillMaxWidth(), enabled = !state.busy) {
      Text("StorIQ Trash (${formatBytes(state.batches.sumOf { it.bytes })})")
    }
    Button(state::scan, Modifier.fillMaxWidth(), enabled = !state.busy && state.folders.isNotEmpty()) { Text("Scan") }
  }
}

@Composable
private fun DriveRow(drive: Drive, chosen: Boolean, enabled: Boolean, onClick: () -> Unit) {
  Column(
    Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp))
      .background(if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.background)
      .clickable(enabled = enabled && !chosen, onClick = onClick).padding(10.dp)
  ) {
    Text(drive.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    LinearProgressIndicator({ 1f - drive.free.toFloat() / drive.total }, Modifier.fillMaxWidth().padding(vertical = 5.dp))
    Muted("${formatBytes(drive.free)} free of ${formatBytes(drive.total)}")
  }
}

private fun chooseFolders(parent: Component): List<Path> {
  val chooser = JFileChooser().apply {
    dialogTitle = "Choose folders to scan"
    fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    isMultiSelectionEnabled = true
  }
  return if (chooser.showDialog(parent, "Choose") == JFileChooser.APPROVE_OPTION) chooser.selectedFiles.map { it.toPath() } else emptyList()
}

// -------------------------------------------------------------- right side

@Composable
private fun Welcome() = Centered {
  Text("Find duplicate and unwanted files", style = MaterialTheme.typography.headlineSmall)
  Spacer(Modifier.height(8.dp))
  Text(
    "Choose a drive or folder on the left, then press Scan. Scanning changes nothing.\n" +
      "Files you remove go to StorIQ Trash on the same drive, so you can put them back.\n" +
      "Hidden folders and system folders are skipped.",
    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@Composable
private fun Scanning(progress: ScanProgress, onStop: () -> Unit) = Centered {
  val bar = Modifier.width(420.dp)
  if (progress.fraction == null) LinearProgressIndicator(bar) else LinearProgressIndicator({ progress.fraction }, bar)
  Text(progress.message, Modifier.padding(16.dp), textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
  OutlinedButton(onStop) { Text("Stop") }
}

@Composable
private fun ColumnScope.Results(state: AppState, result: ScanResult) {
  val byCategory = remember(result) { result.items.groupBy { it.category } }
  val shown = byCategory[state.category].orEmpty()
  val chosen = remember(result, state.selected) { result.items.filter { it.path in state.selected } }

  Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
    Muted(
      "Scanned ${count(result.filesSeen, "file")}, ${formatBytes(result.bytesSeen)}." +
        if (result.unreadable > 0) " ${count(result.unreadable, "file or folder").replace("folders", "folder")} could not be read." else ""
    )
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Category.entries.forEach { c ->
        val items = byCategory[c].orEmpty()
        FilterChip(state.category == c, { state.category = c }, { Text("${c.title} (${items.size})") }, enabled = items.isNotEmpty())
      }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Muted(state.category.hint)
        if (state.category == Category.DUPLICATE && shown.isNotEmpty()) {
          val extra = remember(shown) { shown.groupBy { it.group }.values.sumOf { it[0].size * (it.size - 1) } }
          Text("${formatBytes(extra)} is used by extra copies", fontWeight = FontWeight.Medium)
        }
      }
      if (shown.any { it.suggested }) TextButton(state::selectSuggested, enabled = !state.busy) { Text("Select suggested") }
      if (state.category != Category.DUPLICATE && shown.isNotEmpty()) {
        TextButton({ state.selectAll { true } }, enabled = !state.busy) { Text("Select all") }
      }
      TextButton(state::clearSelection, enabled = !state.busy && chosen.isNotEmpty()) { Text("Clear") }
    }
  }
  HorizontalDivider()
  Box(Modifier.weight(1f).fillMaxWidth()) {
    if (shown.isEmpty()) Centered { Text(if (result.items.isEmpty()) "Nothing to clean up here." else "Nothing left in this list.") }
    else key(state.category) {
      val list = rememberLazyListState()
      LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), list) {
        items(shown, key = { it.path.toString() }) { item ->
          ItemRow(item, item.path in state.selected, first = item.reason == "Keep", enabled = !state.busy) { state.toggle(item) }
        }
      }
      VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
  }
  HorizontalDivider()
  Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("${chosen.size} selected, ${formatBytes(chosen.sumOf { it.size })}", Modifier.weight(1f))
    Button(state::moveSelected, enabled = chosen.isNotEmpty() && !state.busy) { Text(if (state.working) "Working…" else "Move to StorIQ Trash") }
  }
}

@Composable
private fun ItemRow(item: FoundItem, checked: Boolean, first: Boolean, enabled: Boolean, onToggle: () -> Unit) {
  if (first) HorizontalDivider(thickness = 3.dp)
  Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onToggle).padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    Checkbox(checked, { onToggle() }, enabled = enabled)
    Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
      Text(item.path.fileName.toString(), maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(
        item.path.parent.toString(), maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        "${item.reason} · changed ${DATE.format(Instant.ofEpochMilli(item.modified))}", style = MaterialTheme.typography.bodySmall,
        color = if (first) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (item.category != Category.EMPTY_FOLDER) Text(formatBytes(item.size), Modifier.padding(horizontal = 8.dp))
    if (item.category != Category.INSTALLER && item.category != Category.EMPTY_FOLDER) TextButton({ open(item.path) }) { Text("Open") }
    TextButton({ open(item.path.parent) }) { Text("Folder") }
  }
}

// -------------------------------------------------------------- dialogs

@Composable
private fun TrashDialog(state: AppState, onClose: () -> Unit) {
  var confirm by remember { mutableStateOf<StorIQTrash.Batch?>(null) }
  AlertDialog(
    onDismissRequest = onClose,
    title = { Text("StorIQ Trash") },
    text = {
      Column(Modifier.widthIn(min = 460.dp).heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
        if (state.batches.isEmpty()) Text("Nothing in the trash of the folders you have chosen.")
        state.batches.forEach { b ->
          Text(b.dir.fileName.toString(), fontWeight = FontWeight.Medium)
          Muted("${count(b.files, "file")}, ${formatBytes(b.bytes)}, from ${b.root}")
          Row {
            TextButton({ state.restore(b) }, enabled = !state.busy) { Text("Put back") }
            TextButton({ confirm = b }, enabled = !state.busy) { Text("Delete forever", color = MaterialTheme.colorScheme.error) }
          }
        }
      }
    },
    confirmButton = { TextButton(onClose) { Text("Close") } },
  )
  confirm?.let { b ->
    AlertDialog(
      onDismissRequest = { confirm = null },
      title = { Text("Delete ${count(b.files, "file")} forever?") },
      text = { Text("This frees ${formatBytes(b.bytes)} on ${b.root}. The files can't be put back afterwards.") },
      confirmButton = { TextButton({ confirm = null; state.deleteForever(b) }) { Text("Delete forever", color = MaterialTheme.colorScheme.error) } },
      dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
    )
  }
}

@Composable
private fun FailuresDialog(failures: List<Pair<Path, String>>, onClose: () -> Unit) = AlertDialog(
  onDismissRequest = onClose,
  title = { Text("${count(failures.size, "item")} left where ${if (failures.size == 1) "it was" else "they were"}") },
  text = {
    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
      failures.take(100).forEach { (path, why) -> Text(why, fontWeight = FontWeight.Medium); Muted(path.toString()) }
      if (failures.size > 100) Text("…and ${failures.size - 100} more")
    }
  },
  confirmButton = { TextButton(onClose) { Text("Close") } },
)

// -------------------------------------------------------------- small pieces

@Composable
private fun Notice(text: String, onClose: () -> Unit) =
  Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSecondaryContainer)
    TextButton(onClose) { Text("OK") }
  }

@Composable
private fun SectionTitle(text: String) =
  Text(text, Modifier.padding(top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall)

@Composable
private fun Muted(text: String) =
  Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Centered(content: @Composable ColumnScope.() -> Unit) =
  Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally, content)

private val DATE = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())

/** Off the UI thread: the system may take seconds to start the other program. */
private fun open(path: Path) {
  thread(isDaemon = true) { runCatching { Desktop.getDesktop().open(path.toFile()) } }
}
