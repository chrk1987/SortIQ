package com.storiq.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppState(private val scope: CoroutineScope, initial: List<Path> = emptyList()) {
  var folders by mutableStateOf(emptyList<Path>()); private set
  var progress by mutableStateOf<ScanProgress?>(null); private set
  var result by mutableStateOf<ScanResult?>(null); private set
  var selected by mutableStateOf(emptySet<Path>()); private set
  var category by mutableStateOf(Category.DUPLICATE)
  /** True while files are being moved, restored or deleted. */
  var working by mutableStateOf(false); private set
  var batches by mutableStateOf(emptyList<StorIQTrash.Batch>()); private set
  var message by mutableStateOf<String?>(null)
  var failures by mutableStateOf(emptyList<Pair<Path, String>>())

  /** Folders of the results on screen, which may since have been taken off the list. */
  private var scanned = emptyList<Path>()
  private var scanJob: Job? = null
  private var groups: Map<Int, List<FoundItem>> = emptyMap()
  val busy get() = progress != null || working

  init { initial.forEach(::addFolder) }

  fun addFolder(folder: Path) {
    val refused = Scanner.refusal(folder)
    if (refused != null) { message = "${folder.shown()}: $refused"; return }
    val real = if (Phones.isPhone(folder)) folder else folder.toRealPath()
    if (real !in folders) { folders = folders.plusElement(real); loadBatches() }
  }

  fun removeFolder(folder: Path) { folders = folders.minusElement(folder); loadBatches() }

  /** Makes [picked] the chosen folders. */
  fun choose(picked: Set<Path>) {
    folders = folders.filter { it in picked }
    scope.launch {
      val refusals = withContext(Dispatchers.IO) { picked.filter { it !in folders }.map { it to Scanner.refusal(it) } }
      folders = (folders + refusals.filter { it.second == null }.map { it.first }).distinct()
      refusals.firstOrNull { it.second != null }?.let { (path, why) -> message = "${path.shown()}: $why" }
      loadBatches()
    }
  }

  fun scan() {
    if (busy || folders.isEmpty()) return
    val chosen = folders
    scanned = chosen
    show(null)
    message = null
    progress = ScanProgress("Starting…")
    scanJob = scope.launch {
      try {
        val r = Scanner().scan(chosen) { p -> scope.launch { if (progress != null) progress = p } }
        show(r)
        category = Category.entries.firstOrNull { c -> r.items.any { it.category == c } } ?: Category.DUPLICATE
      } catch (e: CancellationException) {
        message = "Scan stopped."
        throw e
      } catch (e: Exception) {
        message = "The scan failed: ${e.message ?: e.javaClass.simpleName}"
      } finally {
        progress = null
      }
      loadBatches()
    }
  }

  fun stopScan() { scanJob?.cancel() }

  private fun show(r: ScanResult?) {
    result = r
    selected = emptySet()
    groups = r?.items.orEmpty().filter { it.group != null }.groupBy { it.group!! }
  }

  fun toggle(item: FoundItem) {
    if (item.path in selected) { selected = selected.minusElement(item.path); return }
    if (isLastCopy(item, selected)) { message = "One copy always stays. Untick another copy first."; return }
    selected = selected.plusElement(item.path)
  }

  fun isLastCopy(item: FoundItem, chosen: Set<Path>): Boolean =
    item.group != null && groups[item.group].orEmpty().none { it.path != item.path && it.path !in chosen }

  fun selectSuggested() = selectAll { it.suggested }

  /** Ticks matching items of the open category, but never the last copy of a duplicate. */
  fun selectAll(matching: (FoundItem) -> Boolean) {
    val chosen = selected.toHashSet()
    for (item in result?.items.orEmpty()) {
      if (item.category == category && matching(item) && !isLastCopy(item, chosen)) chosen.add(item.path)
    }
    selected = chosen
  }

  fun clearSelection() { selected = emptySet() }

  fun moveSelected() {
    val r = result ?: return
    val items = r.items.filter { it.path in selected }
    work {
      val report = withContext(Dispatchers.IO) { StorIQTrash.move(items, r.items) }
      var left = r.items.filter { it.path !in report.done }
      // A set with one file left is no longer a duplicate.
      val sizes = left.filter { it.group != null }.groupingBy { it.group }.eachCount()
      left = left.filter { it.group == null || sizes.getValue(it.group) > 1 }
      show(r.copy(items = left))
      message = "Moved ${count(report.done.size, "item")} (${formatBytes(report.bytes)}) to StorIQ Trash. " +
        "The space is freed when you empty it."
      failures = report.failed
    }
  }

  fun restore(batch: StorIQTrash.Batch) = work {
    val report = withContext(Dispatchers.IO) { StorIQTrash.restore(batch) }
    message = "Put back ${count(report.done.size, "file")}. Scan again to refresh the list."
    failures = report.failed
  }

  fun deleteForever(batch: StorIQTrash.Batch) = work {
    val report = withContext(Dispatchers.IO) { StorIQTrash.deleteForever(batch) }
    message = "Deleted ${count(report.done.size, "file")} and freed ${formatBytes(report.bytes)}."
    failures = report.failed
  }

  private fun work(block: suspend () -> Unit) {
    if (busy) return
    working = true
    scope.launch {
      try { block() } catch (e: java.io.IOException) { message = "Something went wrong: ${e.message}" } finally { working = false }
      loadBatches()
    }
  }

  private fun loadBatches() {
    val places = (folders + scanned).map { it.resolve(StorIQTrash.FOLDER) } + result?.trashFolders.orEmpty()
    scope.launch { batches = withContext(Dispatchers.IO) { StorIQTrash.batches(places) } }
  }
}

fun count(n: Int, noun: String) = "$n $noun${if (n == 1) "" else "s"}"
