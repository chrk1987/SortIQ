package com.storiq.desktop

import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Removed files are moved to "StorIQ Trash" inside the folder that was scanned, keeping their folder
 * path, so they can be put back. The system's own bin is not used: USB drives often have none, and
 * Windows then deletes for good without saying so.
 */
object StorIQTrash {
  const val FOLDER = "StorIQ Trash"
  private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss")

  /** One clean-up. [root] is the folder its files came from. */
  data class Batch(val dir: Path, val root: Path, val files: Int, val bytes: Long)

  data class Report(val done: Set<Path>, val bytes: Long, val failed: List<Pair<Path, String>>)

  /** Moves [selected]. [all] is the whole scan result, used to make sure a copy of every duplicate stays. */
  fun move(selected: Collection<FoundItem>, all: List<FoundItem>): Report {
    val done = LinkedHashSet<Path>()
    val failed = ArrayList<Pair<Path, String>>()
    var bytes = 0L
    val chosen = selected.map { it.path }.toSet()
    val keptByGroup = all.filter { it.group != null && it.path !in chosen }.groupBy { it.group }
    val batches = HashMap<Path, Path>()
    // The phone is asked once about all its files; asking one by one would take minutes.
    val groups = selected.mapNotNull { it.group }.toSet()
    val samePhoneFiles = Phones.unchanged(
      (selected + keptByGroup.filterKeys { it in groups }.values.flatten()).filter { Phones.isPhone(it.path) }
    )
    fun unchanged(item: FoundItem) = if (Phones.isPhone(item.path)) item.path in samePhoneFiles else unchangedOnDisk(item)
    val phoneItems = LinkedHashMap<Path, MutableList<FoundItem>>()
    for (item in selected) {
      try {
        val problem = when {
          item.category == Category.EMPTY_FOLDER -> if (Phones.isPhone(item.path)) null else if (isEmptyTree(item.path)) null else "No longer empty"
          !unchanged(item) -> "Changed since the scan"
          item.group != null && keptByGroup[item.group].orEmpty().none { unchanged(it) } -> "No other copy left to keep"
          else -> null
        }
        if (problem != null) { failed += item.path to problem; continue }
        if (Phones.isPhone(item.path)) { phoneItems.getOrPut(item.root) { ArrayList() } += item; continue }
        val batch = batches.getOrPut(item.root) { newBatch(item.root) }
        val target = batch.resolve(item.root.relativize(item.path))
        Files.createDirectories(target.parent)
        // Atomic: a rename on the same drive or nothing, never a half-finished copy.
        Files.move(item.path, target, StandardCopyOption.ATOMIC_MOVE)
        done.add(item.path)
        bytes += item.size
      } catch (e: IOException) {
        failed += item.path to explain(e)
      }
    }
    for ((root, items) in phoneItems) {
      val moved = try {
        Phones.moveToTrash(root, items, LocalDateTime.now().format(STAMP))
      } catch (e: IOException) {
        // Unknown how far it got, so say so instead of guessing.
        items.forEach { failed += it.path to "${explain(e)} Scan again to see what moved." }
        continue
      }
      for (item in items) {
        if (item.path in moved) { done.add(item.path); bytes += item.size } else failed += item.path to "The phone refused, or it changed since the scan"
      }
    }
    batches.values.forEach { dropEmptyFolders(it, keepLeaves = true) }
    return Report(done, bytes, failed)
  }

  fun batches(trashFolders: Collection<Path>): List<Batch> = trashFolders.distinct()
    .filter { Phones.isPhone(it) || Files.isDirectory(it, NOFOLLOW_LINKS) }
    .flatMap { trash ->
      if (Phones.isPhone(trash)) return@flatMap Phones.batches(trash)
      val dirs = try {
        Files.newDirectoryStream(trash).use { s -> s.filter { Files.isDirectory(it, NOFOLLOW_LINKS) } }
      } catch (_: IOException) { emptyList() }
      dirs.map { dir ->
        var count = 0
        var bytes = 0L
        Files.walkFileTree(dir, object : SimpleFileVisitor<Path>() {
          override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            count++; bytes += attrs.size(); return FileVisitResult.CONTINUE
          }
          override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
        })
        Batch(dir, trash.parent, count, bytes)
      }
    }.sortedByDescending { it.dir.fileName.toString() }

  /** Puts everything back where it was. A file whose old place is taken stays in the trash. */
  fun restore(batch: Batch): Report {
    if (Phones.isPhone(batch.dir)) return Phones.restore(batch)
    val done = LinkedHashSet<Path>()
    val failed = ArrayList<Pair<Path, String>>()
    var bytes = 0L
    Files.walkFileTree(batch.dir, object : SimpleFileVisitor<Path>() {
      fun original(p: Path) = batch.root.resolve(batch.dir.relativize(p))
      override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
        if (dir != batch.dir) try {
          Files.createDirectories(original(dir))
        } catch (e: IOException) {
          failed += original(dir) to explain(e)
          return FileVisitResult.SKIP_SUBTREE
        }
        return FileVisitResult.CONTINUE
      }
      override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
        try {
          Files.move(file, original(file)) // refuses to overwrite
          done.add(original(file))
          bytes += attrs.size()
        } catch (e: IOException) {
          failed += original(file) to explain(e)
        }
        return FileVisitResult.CONTINUE
      }
      override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
        failed += original(file) to explain(exc); return FileVisitResult.CONTINUE
      }
    })
    if (failed.isEmpty()) dropEmptyFolders(batch.dir, keepLeaves = false)
    dropIfEmpty(batch.dir.parent)
    return Report(done, bytes, failed)
  }

  /** Deletes a batch for good. */
  fun deleteForever(batch: Batch): Report {
    require(batch.dir.parent.fileName.toString() == FOLDER)
    if (Phones.isPhone(batch.dir)) return Phones.deleteForever(batch)
    val done = LinkedHashSet<Path>()
    val failed = ArrayList<Pair<Path, String>>()
    var bytes = 0L
    Files.walkFileTree(batch.dir, object : SimpleFileVisitor<Path>() {
      override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
        try { Files.delete(file); done.add(file); bytes += attrs.size() } catch (e: IOException) { failed += file to explain(e) }
        return FileVisitResult.CONTINUE
      }
      override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
        failed += file to explain(exc); return FileVisitResult.CONTINUE
      }
      override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
        dropIfEmpty(dir); return FileVisitResult.CONTINUE
      }
    })
    dropIfEmpty(batch.dir.parent)
    return Report(done, bytes, failed)
  }

  private fun newBatch(root: Path): Path {
    val trash = Files.createDirectories(root.resolve(FOLDER))
    val stamp = LocalDateTime.now().format(STAMP)
    var n = 1
    while (true) {
      val dir = trash.resolve(if (n == 1) stamp else "$stamp ($n)")
      try { return Files.createDirectory(dir) } catch (_: FileAlreadyExistsException) { n++ }
    }
  }

  private fun unchangedOnDisk(item: FoundItem): Boolean = try {
    val a = Files.readAttributes(item.path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    a.isRegularFile && a.size() == item.size && a.lastModifiedTime().toMillis() == item.modified
  } catch (_: IOException) { false }

  private fun isEmptyTree(dir: Path): Boolean = try {
    Files.isDirectory(dir, NOFOLLOW_LINKS) && Files.walk(dir).use { s -> s.allMatch { Files.isDirectory(it, NOFOLLOW_LINKS) } }
  } catch (_: java.io.UncheckedIOException) { false }

  /** After a move, drops a batch that received nothing; after a restore, the emptied folders. */
  private fun dropEmptyFolders(dir: Path, keepLeaves: Boolean) {
    if (keepLeaves) { dropIfEmpty(dir); dropIfEmpty(dir.parent); return }
    Files.walkFileTree(dir, object : SimpleFileVisitor<Path>() {
      override fun postVisitDirectory(d: Path, exc: IOException?): FileVisitResult { dropIfEmpty(d); return FileVisitResult.CONTINUE }
    })
  }

  /** Files.delete refuses a folder that still has something in it. */
  private fun dropIfEmpty(dir: Path) { try { Files.delete(dir) } catch (_: IOException) {} }

  private fun explain(e: IOException): String = when (e) {
    is java.nio.file.AccessDeniedException -> "No permission, or in use by another program"
    is java.nio.file.NoSuchFileException -> "No longer there"
    is FileAlreadyExistsException -> "Something else is already in its old place"
    is java.nio.file.AtomicMoveNotSupportedException -> "On a different drive from the chosen folder; choose that drive itself"
    else -> (e as? java.nio.file.FileSystemException)?.reason ?: e.message ?: "Unknown error"
  }
}
