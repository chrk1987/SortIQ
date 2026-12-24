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
import androidx.compose.ui.window.Dialog
import java.awt.Desktop
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun StorIQScreen(state: AppState) {
  var showTrash by remember { mutableStateOf(false) }
  Surface(color = MaterialTheme.colorScheme.background) {
    Row(Modifier.fillMaxSize()) {
      Sidebar(state, onTrash = { showTrash = true })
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
private fun Sidebar(state: AppState, onTrash: () -> Unit) {
  var drives by remember { mutableStateOf(emptyList<Drive>()) }
  var phones by remember { mutableStateOf(emptyList<Drive>()) }
  var phoneStatus by remember { mutableStateOf(Phones.Status.NONE) }
  var picking by remember { mutableStateOf(false) }
  var pickFrom by remember { mutableStateOf<Drive?>(null) } // null = start from the list of drives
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
  LaunchedEffect(state.result) { // separate, so a slow phone never holds up the disks
    var known: List<String>? = null
    while (true) {
      val now = withContext(Dispatchers.IO) { Phones.find() }
      if (now.serials != known) {
        try {
          phones = withContext(Dispatchers.IO) { now.serials.flatMap(Phones::drives) }
          known = now.serials
        } catch (_: java.io.IOException) { phones = emptyList() } // unplugged meanwhile: ask again
      }
      phoneStatus = now.status
      delay(3000)
    }
  }
  if (picking) FolderPicker(drives + phones, pickFrom, state) { picking = false }
  Column(Modifier.width(300.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
    Text("StorIQ", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
      SectionTitle("Drives")
      drives.forEach { d -> DriveRow(d, chosen = state.folders.any { it.startsWith(d.path) }, enabled = !state.busy) { pickFrom = d; picking = true } }
      SectionTitle("Phone")
      phones.forEach { d -> DriveRow(d, chosen = state.folders.any { it.startsWith(d.path) }, enabled = !state.busy) { pickFrom = d; picking = true } }
      when (phoneStatus) {
        Phones.Status.NONE -> Muted("Connect it by USB, with USB debugging turned on in the phone's Developer options.")
        Phones.Status.NOT_ALLOWED -> Muted("Unlock the phone and tap Allow.")
        Phones.Status.NO_ADB -> Muted("To scan a phone, install Google's Platform-Tools (adb) on this computer.")
        Phones.Status.READY -> {}
      }
      SectionTitle("Folders to scan")
      if (state.folders.isEmpty()) Muted("Click a drive or phone above to pick folders.")
      state.folders.forEach { folder ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(folder.shown(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
          TextButton({ state.removeFolder(folder) }, enabled = !state.busy) { Text("Remove") }
        }
      }
      OutlinedButton({ pickFrom = null; picking = true }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !state.busy) {
        Text("Add folder…")
      }
      SectionTitle("What to scan")
      Muted("Good: Downloads, Pictures, Videos, Music, Documents, phone backups and external disks.")
      Spacer(Modifier.height(6.dp))
      Muted("Avoid: code projects and program folders. They need their identical files, so removing copies can break them.")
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
      .clickable(enabled = enabled, onClick = onClick).padding(10.dp)
  ) {
    Text(drive.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    LinearProgressIndicator({ 1f - drive.free.toFloat() / drive.total }, Modifier.fillMaxWidth().padding(vertical = 5.dp))
    Muted("${formatBytes(drive.free)} free of ${formatBytes(drive.total)}")
  }
}

/** Walks through the folders of all drives and phones, starting in [start]; ticks are kept while moving between folders. */
@Composable
private fun FolderPicker(drives: List<Drive>, start: Drive?, state: AppState, onClose: () -> Unit) {
  var drive by remember { mutableStateOf(start) }
  var here by remember { mutableStateOf(start?.path) } // null = the list of drives
  var picked by remember { mutableStateOf(state.folders.toSet()) }
  var inside by remember { mutableStateOf<List<Path>?>(null) }
  var problem by remember { mutableStateOf(false) }
  LaunchedEffect(here) {
    inside = null
    problem = false
    val folder = here ?: return@LaunchedEffect
    inside = try { withContext(Dispatchers.IO) { Drives.subfolders(folder) } } catch (_: java.io.IOException) { problem = true; emptyList() }
  }
  fun toggle(p: Path) { picked = if (p in picked) picked.minusElement(p) else picked.plusElement(p) }

  @Composable
  fun FolderRow(p: Path, label: String, open: (() -> Unit)?) {
    val covered = picked.any { it != p && p.startsWith(it) } // its parent is ticked, so it is included
    Row(Modifier.fillMaxWidth().clickable { if (open != null) open() else toggle(p) }, verticalAlignment = Alignment.CenterVertically) {
      Checkbox(p in picked || covered, { toggle(p) }, enabled = !covered)
      Text(label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (open != null) Text("›", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
    }
  }

  Dialog(onDismissRequest = onClose) {
    Surface(Modifier.size(620.dp, 560.dp), shape = RoundedCornerShape(20.dp)) {
      Column(Modifier.padding(20.dp)) {
        Text("Choose folders to scan", style = MaterialTheme.typography.titleLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
          TextButton({ if (here == drive?.path) here = null else here = here?.parent }, enabled = here != null) { Text("‹ Back") }
          Text(here?.shown() ?: "This computer, external disks and phones", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        here?.let { FolderRow(it, if (it == drive?.path) "Everything on ${drive?.name}" else "Everything in ${it.fileName}", null) }
        HorizontalDivider()
        val list = inside
        Box(Modifier.weight(1f).fillMaxWidth()) {
          when {
            here == null -> LazyColumn(Modifier.fillMaxSize()) {
              items(drives, key = { it.path.toString() }) { d -> FolderRow(d.path, d.name) { drive = d; here = d.path } }
            }
            list == null -> Centered { CircularProgressIndicator() }
            problem -> Centered { Text("This folder can't be opened.") }
            list.isEmpty() -> Centered { Text("No folders in here.") }
            else -> {
              val scroll = rememberLazyListState()
              LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), scroll) {
                items(list, key = { it.toString() }) { p -> FolderRow(p, p.fileName.toString()) { here = p } }
              }
              VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
          }
        }
        HorizontalDivider()
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
          Text("${count(picked.size, "folder")} chosen", Modifier.weight(1f))
          TextButton(onClose) { Text("Cancel") }
          Button({ state.choose(picked); onClose() }) { Text("Done") }
        }
      }
    }
  }
}

// -------------------------------------------------------------- right side

@Composable
private fun Welcome() = Centered {
  Text("Find duplicate and unwanted files", style = MaterialTheme.typography.headlineSmall)
  Spacer(Modifier.height(8.dp))
  Text(
    "Click a drive or phone on the left, tick its folders, then press Scan. Scanning changes nothing.\n" +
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
        item.path.parent.shown(), maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        "${item.reason} · changed ${DATE.format(Instant.ofEpochMilli(item.modified))}", style = MaterialTheme.typography.bodySmall,
        color = if (first) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (item.category != Category.EMPTY_FOLDER) Text(formatBytes(item.size), Modifier.padding(horizontal = 8.dp))
    if (Phones.isPhone(item.path)) return@Row // look at these on the phone itself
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
          Muted("${count(b.files, "file")}, ${formatBytes(b.bytes)}, from ${b.root.shown()}")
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
      text = { Text("This frees ${formatBytes(b.bytes)} on ${b.root.shown()}. The files can't be put back afterwards.") },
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
      failures.take(100).forEach { (path, why) -> Text(why, fontWeight = FontWeight.Medium); Muted(path.shown()) }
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
