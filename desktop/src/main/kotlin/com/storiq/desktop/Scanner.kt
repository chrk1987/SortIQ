package com.storiq.desktop

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.DosFileAttributes
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class Category(val title: String, val hint: String) {
  DUPLICATE("Duplicates", "Files with exactly the same content. One copy of each is always kept."),
  TEMPORARY("Temporary files", "Leftover temp files, unfinished downloads, old logs and thumbnail caches."),
  INSTALLER("Installers", "Setup files that are usually not needed once the program is installed."),
  LARGE_OLD("Large & old", "Over 50 MB and not changed for 6 months. Check each one: these may be things you want."),
  EMPTY_FILE("Empty files", "Files with nothing in them. Some programs need them, so check first."),
  EMPTY_FOLDER("Empty folders", "Folders with nothing inside."),
}

data class FoundItem(
  val path: Path,
  /** The chosen folder it was found under; its StorIQ Trash is where the item goes. */
  val root: Path,
  val size: Long,
  val modified: Long,
  val category: Category,
  val reason: String,
  /** Picked by "Select suggested". Everything else needs the user's own tick. */
  val suggested: Boolean,
  /** Set of identical files this belongs to (duplicates only). */
  val group: Int? = null,
)

data class ScanResult(
  val items: List<FoundItem>,
  val filesSeen: Int,
  val bytesSeen: Long,
  /** Files and folders that could not be read. */
  val unreadable: Int,
  /** StorIQ Trash folders met on the way. */
  val trashFolders: List<Path>,
)

/** [fraction] is null while the total is not known yet. */
data class ScanProgress(val message: String, val fraction: Float? = null)

class Scanner(
  private val now: Long = System.currentTimeMillis(),
  /** Which drive a folder is on. */
  private val driveOf: (Path) -> Any = { Files.getFileStore(it) },
) {

  private class Seen(val path: Path, val root: Path, val size: Long, val modified: Long, val inProject: Boolean)

  private class Folder(val path: Path, val inProject: Boolean) {
    var hasContent = false
    val emptyChildren = mutableListOf<Path>()
  }

  suspend fun scan(chosen: List<Path>, onProgress: (ScanProgress) -> Unit): ScanResult = withContext(Dispatchers.IO) {
    val files = ArrayList<Seen>()
    val emptyFolders = ArrayList<Pair<Path, Path>>()
    val trash = ArrayList<Path>()
    var unreadable = 0
    val context = coroutineContext
    for (root in independentRoots(chosen)) {
      val out = Collector(root, files, emptyFolders, trash, onProgress)
      if (Phones.isPhone(root)) walkPhone(out, context) else walk(out, context)
      unreadable += out.unreadable
    }

    val items = ArrayList<FoundItem>()
    val rest = ArrayList<Seen>()
    for (f in files) {
      val temporary = temporaryReason(f)
      when {
        temporary != null -> items += f.item(Category.TEMPORARY, temporary.first, temporary.second && !f.inProject)
        f.size == 0L -> if (!f.inProject) items += f.item(Category.EMPTY_FILE, "Empty file", false)
        else -> rest += f
      }
    }

    val hashFailures = AtomicLong()
    val groups = findDuplicates(rest, hashFailures, onProgress)
    val claimed = HashSet<Path>()
    groups.forEachIndexed { i, group ->
      items += describeGroup(i, group)
      group.forEach { claimed.add(it.path) }
    }
    for (f in rest) {
      if (f.path in claimed) continue
      val installer = installerSuggested(f)
      when {
        installer != null -> items += f.item(Category.INSTALLER, "Installer", installer && !f.inProject)
        f.size >= LARGE_BYTES && now - f.modified > OLD_MS ->
          items += f.item(Category.LARGE_OLD, "Not changed for ${(now - f.modified) / MONTH_MS} months", false)
      }
    }
    for ((path, root) in emptyFolders) {
      items += FoundItem(path, root, 0, modifiedOf(path), Category.EMPTY_FOLDER, "Empty folder", false)
    }

    // Duplicate sets stay together, the set that frees most first.
    val order = items.filter { it.category != Category.DUPLICATE }.sortedByDescending { it.size }
    ScanResult(
      items = items.filter { it.category == Category.DUPLICATE } + order,
      filesSeen = files.size,
      bytesSeen = files.sumOf { it.size },
      unreadable = unreadable + hashFailures.get().toInt(),
      trashFolders = trash.distinct(),
    )
  }

  private fun Seen.item(category: Category, reason: String, suggested: Boolean, group: Int? = null) =
    FoundItem(path, root, size, modified, category, reason, suggested, group)

  // ------------------------------------------------------------ walking

  /** Builds the lists while something walks through folders: this computer's disk or a phone's listing. */
  private inner class Collector(
    val root: Path, val files: MutableList<Seen>, val emptyFolders: MutableList<Pair<Path, Path>>, val trash: MutableList<Path>,
    val onProgress: (ScanProgress) -> Unit,
  ) {
    var unreadable = 0
    private var lastReport = 0L
    private val stack = ArrayDeque<Folder>()

    /** False when the folder is to be skipped. */
    fun enter(dir: Path, skip: Boolean, hasGit: () -> Boolean): Boolean {
      if (dir != root && skip) {
        if (dir.fileName.toString() == StorIQTrash.FOLDER) trash.add(dir)
        stack.last().hasContent = true
        return false
      }
      stack.addLast(Folder(dir, stack.lastOrNull()?.inProject == true || hasGit()))
      val t = System.nanoTime()
      if (t - lastReport > REPORT_NANOS) {
        lastReport = t
        onProgress(ScanProgress("Looking through folders… ${files.size} files\n${dir.shown()}"))
      }
      return true
    }

    fun file(path: Path, wanted: Boolean, size: Long, modified: Long) {
      val folder = stack.last()
      folder.hasContent = true
      if (wanted) files += Seen(path, root, size, modified, folder.inProject)
    }

    fun failed() { unreadable++; stack.lastOrNull()?.hasContent = true }

    fun leave() {
      val folder = stack.removeLast()
      val dir = folder.path
      val parent = stack.lastOrNull()
      when {
        parent == null -> folder.emptyChildren.forEach { emptyFolders += it to root }
        !folder.hasContent && !folder.inProject && dir.fileName.toString().lowercase() !in KEEP_FOLDERS ->
          parent.emptyChildren.add(dir) // reported once, as the topmost empty folder
        else -> {
          parent.hasContent = true
          if (!folder.inProject) folder.emptyChildren.forEach { emptyFolders += it to root }
        }
      }
    }
  }

  private fun walk(out: Collector, context: CoroutineContext) {
    Files.walkFileTree(out.root, object : SimpleFileVisitor<Path>() {
      override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
        context.ensureActive()
        val entered = out.enter(dir, skipFolder(dir, attrs.isOther || isHidden(dir, attrs))) { Files.exists(dir.resolve(".git")) }
        return if (entered) FileVisitResult.CONTINUE else FileVisitResult.SKIP_SUBTREE
      }

      override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
        context.ensureActive()
        // Links, junctions and cloud-only placeholders are never followed or listed.
        val wanted = attrs.isRegularFile && !attrs.isOther && (!isHidden(file, attrs) || isCacheName(file))
        out.file(file, wanted, attrs.size(), attrs.lastModifiedTime().toMillis())
        return FileVisitResult.CONTINUE
      }

      override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
        out.failed()
        return FileVisitResult.CONTINUE
      }

      override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
        if (exc != null) out.failed()
        out.leave()
        return FileVisitResult.CONTINUE
      }
    })
  }

  private fun walkPhone(out: Collector, context: CoroutineContext) {
    out.onProgress(ScanProgress("Asking the phone for its files…\n${out.root.shown()}"))
    val listing = Phones.list(out.root)
    val children = listing.entries.groupBy { it.path.parent }
    out.unreadable += (listing.failures - listing.unreadable.size).coerceAtLeast(0)
    fun visit(dir: Path) {
      context.ensureActive()
      val inside = children[dir].orEmpty()
      val entered = out.enter(dir, skipFolder(dir, isHiddenName(dir))) { inside.any { it.path.fileName.toString() == ".git" } }
      if (!entered) return
      if (dir in listing.unreadable) out.failed()
      for (e in inside) {
        if (e.isFolder) visit(e.path) else out.file(e.path, e.isFile && (!isHiddenName(e.path) || isCacheName(e.path)), e.size, e.modified)
      }
      out.leave()
    }
    val before = out.emptyFolders.size
    visit(out.root)
    // Something was not listed, so a folder that looks empty may not be.
    if (listing.failures > 0) while (out.emptyFolders.size > before) out.emptyFolders.removeAt(out.emptyFolders.lastIndex)
  }

  // ------------------------------------------------------------ duplicates

  /** Same size, then same first and last part, then the same SHA-256 of every byte. */
  private suspend fun findDuplicates(
    files: List<Seen>, failures: AtomicLong, onProgress: (ScanProgress) -> Unit,
  ): List<List<Seen>> = coroutineScope {
    val stores = StoreCache()
    val sameSize = files.filter { it.size >= MIN_DUPLICATE }.groupBy { it.size }.values.filter { it.size > 1 }
      .flatMap { distinctFiles(it) }
    onProgress(ScanProgress("Comparing ${sameSize.size} files of equal size…", 0f))

    val quick = hashAll(sameSize, stores, failures, { minOf(it.size, 2L * EDGE) }, edges = true) {
      onProgress(ScanProgress("Comparing files of equal size…", it * 0.1f))
    }
    val likely = quick.entries.groupBy({ it.key.size to it.value }, { it.key }).values.filter { it.size > 1 }.flatten()

    val total = likely.sumOf { it.size }
    val full = hashAll(likely, stores, failures, { it.size }, edges = false) {
      onProgress(ScanProgress("Checking every byte of ${likely.size} files (${formatBytes(total)})…", 0.1f + it * 0.9f))
    }
    full.entries.groupBy({ it.key.size to it.value }, { it.key }).values.filter { it.size > 1 }
      .sortedByDescending { it[0].size * (it.size - 1) }
  }

  /** One reader per drive: reading a hard disk in several places at once makes it far slower. */
  private suspend fun hashAll(
    files: List<Seen>, stores: StoreCache, failures: AtomicLong, cost: (Seen) -> Long,
    edges: Boolean, onFraction: (Float) -> Unit,
  ): Map<Seen, String> = coroutineScope {
    val total = files.sumOf(cost).coerceAtLeast(1)
    val done = AtomicLong()
    val lastReport = AtomicLong()
    val context = coroutineContext
    fun advance(bytes: Long) {
      context.ensureActive()
      val d = done.addAndGet(bytes)
      val t = System.nanoTime()
      val last = lastReport.get()
      if (t - last > REPORT_NANOS && lastReport.compareAndSet(last, t)) onFraction((d.toFloat() / total).coerceAtMost(1f))
    }
    files.groupBy { stores.of(it.path) }.values.map { onStore ->
      async(Dispatchers.IO) {
        if (Phones.isPhone(onStore[0].path)) {
          val byPath = onStore.associateBy { it.path }
          val hashes = Phones.hashes(onStore.map { it.path }, edges) { advance(cost(byPath.getValue(it))) }
          failures.addAndGet((onStore.size - hashes.size).toLong())
          hashes.map { (path, hash) -> byPath.getValue(path) to hash }
        } else onStore.mapNotNull { f ->
          try {
            val hash = if (edges) edgeHash(f.path, f.size).also { advance(cost(f)) } else fullHash(f.path, ::advance)
            f to hash
          } catch (_: IOException) {
            failures.incrementAndGet()
            null
          }
        }
      }
    }.awaitAll().flatten().toMap()
  }

  /** Two names for one file on disk (hard links) are not copies: removing one frees nothing. */
  private fun distinctFiles(sameSize: List<Seen>): List<Seen> {
    // Hard links share their modified time, so only those need the slower check.
    return sameSize.groupBy { it.modified }.values.flatMap { sameTime ->
      val kept = ArrayList<Seen>()
      val keys = HashSet<Any>()
      for (f in sameTime) {
        val key = if (Phones.isPhone(f.path)) f.path else try {
          Files.readAttributes(f.path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).fileKey()
        } catch (_: IOException) { null }
        val isNew = if (key != null) keys.add(key)
        else kept.none { k -> runCatching { Files.isSameFile(k.path, f.path) }.getOrDefault(false) }
        if (isNew) kept += f
      }
      kept
    }
  }

  private fun describeGroup(index: Int, group: List<Seen>): List<FoundItem> {
    val stores = StoreCache()
    val ranked = group.sortedWith(KEEP_ORDER)
    val best = ranked.first()
    val bestOnStore = HashMap<Any, Seen>()
    ranked.forEach { bestOnStore.putIfAbsent(stores.of(it.path), it) }
    return ranked.map { f ->
      when {
        f === best -> f.item(Category.DUPLICATE, "Keep", false, index)
        // The same file on another drive is probably a backup.
        bestOnStore[stores.of(f.path)] === f -> f.item(Category.DUPLICATE, "Copy on another drive (backup?)", false, index)
        else -> f.item(Category.DUPLICATE, "Extra copy", !f.inProject && extension(f.path) in PERSONAL_EXT, index)
      }
    }
  }

  // ------------------------------------------------------------ unwanted files

  /** Why a file is temporary, and whether it is safe to suggest. Recent files may still be in use. */
  private fun temporaryReason(f: Seen): Pair<String, Boolean>? {
    val name = f.path.fileName.toString()
    val age = now - f.modified
    return when {
      isCacheName(f.path) -> "Thumbnail cache" to true
      age < DAY_MS -> null
      extension(f.path) in PARTIAL_EXT -> "Unfinished download" to true
      name.startsWith("~$") -> "Office lock file" to true
      extension(f.path) in TEMP_EXT -> "Temporary file" to true
      extension(f.path) in DUMP_EXT -> "Crash dump" to false
      extension(f.path) == "log" && age > 30 * DAY_MS -> "Old log" to false
      else -> null
    }
  }

  /** null = not an installer. Programs that run in place (exe, AppImage) count only in Downloads, and are never suggested. */
  private fun installerSuggested(f: Seen): Boolean? {
    val ext = extension(f.path)
    val inDownloads = f.path.any { it.toString().lowercase() in DOWNLOAD_FOLDERS }
    return when {
      ext in INSTALLER_EXT -> inDownloads && now - f.modified > 30 * DAY_MS
      ext in MAYBE_INSTALLER_EXT && inDownloads -> false
      else -> null
    }
  }

  private inner class StoreCache {
    private val byFolder = HashMap<Path, Any>()
    @Synchronized fun of(path: Path): Any = if (Phones.isPhone(path)) Phones.volumeOf(path) else byFolder.getOrPut(path.parent) {
      try {
        driveOf(path.parent)
      } catch (_: IOException) { path.root }
    }
  }

  companion object {
    private const val DAY_MS = 86_400_000L
    private const val MONTH_MS = 30 * DAY_MS
    private const val OLD_MS = 180 * DAY_MS
    private const val LARGE_BYTES = 50L * 1024 * 1024
    private const val MIN_DUPLICATE = 1024L
    private const val EDGE = 64 * 1024
    private const val REPORT_NANOS = 100_000_000L

    private val PARTIAL_EXT = setOf("part", "partial", "crdownload", "opdownload")
    private val TEMP_EXT = setOf("tmp", "temp")
    private val DUMP_EXT = setOf("dmp", "mdmp")
    private val INSTALLER_EXT = setOf("msi", "deb", "rpm", "apk", "xapk", "dmg", "pkg")
    private val MAYBE_INSTALLER_EXT = setOf("exe", "appimage", "iso", "run")
    private val CACHE_NAMES = setOf("thumbs.db", "ehthumbs.db", ".ds_store")
    private val DOWNLOAD_FOLDERS = setOf("downloads", "download")
    /** Kinds of file people make and copy. Copies of anything else (.dll, .json…) are often needed by a program. */
    private val PERSONAL_EXT = setOf(
      "jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp", "tif", "tiff", "dng", "raw", "cr2", "cr3", "nef", "arw",
      "mp4", "mkv", "mov", "avi", "3gp", "webm", "m4v", "wmv", "flv", "mpg", "mpeg", "mts",
      "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "amr", "wma",
      "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "epub", "rtf",
      "zip", "rar", "7z", "msi", "deb", "rpm", "apk", "dmg", "iso",
    )
    /** Standard folders the system or a camera recreates or expects. */
    private val KEEP_FOLDERS = setOf(
      "desktop", "documents", "downloads", "download", "music", "pictures", "videos", "movies", "public", "templates",
      "dcim", "android", "snap", "alarms", "ringtones", "notifications", "podcasts", "audiobooks", "recordings",
    )
    /** Never entered at any depth: system bins, and folders whose copies and leftovers belong to programs. */
    private val SKIP_ANYWHERE = setOf(
      "\$recycle.bin", "system volume information", "lost+found", "appdata", "node_modules", "__pycache__",
      StorIQTrash.FOLDER.lowercase(),
    )
    /** Never entered at the top of a drive (also a second disk that has Windows on it). */
    private val SKIP_AT_TOP = setOf(
      "windows", "windows.old", "program files", "program files (x86)", "programdata", "recovery", "perflogs", "msocache",
    )
    private val LINUX_SYSTEM = listOf(
      "/bin", "/boot", "/dev", "/etc", "/lib", "/lib32", "/lib64", "/opt", "/proc", "/root", "/run", "/sbin", "/snap",
      "/srv", "/sys", "/usr", "/var",
    ).map { Path.of(it) }
    private val MOUNTS = listOf("/run/media").map { Path.of(it) }

    private val COPY_MARK = Regex("""( - copy|\(\d+\)|\bcopy( \d+)?)$""", RegexOption.IGNORE_CASE)

    /** Best copy first: not in a dumping-ground folder, no "copy" or "(1)" in its name, oldest, shortest path. */
    private val KEEP_ORDER = compareBy<Seen>(
      { f -> f.path.parent.any { p -> p.toString().lowercase().let { it in DOWNLOAD_FOLDERS || it == "desktop" || "whatsapp" in it || it == "temp" || it == "tmp" } } },
      { f -> COPY_MARK.containsMatchIn(f.path.fileName.toString().substringBeforeLast('.').trim()) },
      { it.modified },
      { it.path.nameCount },
      { it.path.toString() },
    )

    /** Why a folder may not be scanned, or null when it is fine. */
    fun refusal(folder: Path): String? {
      if (Phones.isPhone(folder)) return when {
        folder.any { it.toString().equals(StorIQTrash.FOLDER, ignoreCase = true) } -> "This is StorIQ's own trash folder."
        !Phones.folderExists(folder) -> "This folder can't be opened on the phone."
        else -> null
      }
      if (!Files.isDirectory(folder)) return "This folder can't be opened."
      val real = runCatching { folder.toRealPath() }.getOrDefault(folder)
      val windows = real.root?.toString()?.contains(':') == true
      return when {
        real.any { it.toString().equals(StorIQTrash.FOLDER, ignoreCase = true) } -> "This is StorIQ's own trash folder."
        !windows && real.parent == null -> "Pick your home folder or an external disk instead of the whole system."
        !windows && MOUNTS.none { real.startsWith(it) } && LINUX_SYSTEM.any { real.startsWith(it) } -> "System folders can't be cleaned."
        windows && real.nameCount > 0 && real.getName(0).toString().lowercase() in SKIP_AT_TOP -> "System folders can't be cleaned."
        else -> null
      }
    }

    /** Real paths, without folders already covered by another chosen folder (their files would look like duplicates). */
    fun independentRoots(chosen: List<Path>): List<Path> {
      val real = chosen.filter { refusal(it) == null }.map { if (Phones.isPhone(it)) it else it.toRealPath() }.distinct()
      return real.filter { p -> real.none { it != p && p.startsWith(it) } }
    }

    internal fun skipFolder(dir: Path, hidden: Boolean): Boolean {
      val name = dir.fileName.toString().lowercase()
      return hidden || name in SKIP_ANYWHERE ||
        (dir.parent?.parent == null || isDriveTop(dir.parent)) && name in SKIP_AT_TOP
    }

    /** The top of an external disk mounted on Linux: /media/user/disk or /run/media/user/disk. */
    private fun isDriveTop(p: Path): Boolean =
      p.startsWith("/media") && p.nameCount == 3 || p.startsWith("/run/media") && p.nameCount == 4 ||
        p.startsWith("/mnt") && p.nameCount <= 2

    private fun isHidden(p: Path, attrs: BasicFileAttributes): Boolean =
      isHiddenName(p) || attrs is DosFileAttributes && (attrs.isHidden || attrs.isSystem)

    internal fun isHiddenName(p: Path) = p.fileName.toString().startsWith(".")

    private fun isCacheName(p: Path) = p.fileName.toString().lowercase() in CACHE_NAMES

    private fun extension(p: Path) = p.fileName.toString().substringAfterLast('.', "").lowercase()

    private fun modifiedOf(p: Path) = if (Phones.isPhone(p)) 0L else runCatching { Files.getLastModifiedTime(p).toMillis() }.getOrDefault(0L)

    private fun edgeHash(path: Path, size: Long): String {
      val digest = MessageDigest.getInstance("SHA-256")
      FileChannel.open(path, StandardOpenOption.READ).use { ch ->
        val buf = ByteBuffer.allocate(EDGE)
        for (offset in longArrayOf(0L, (size - EDGE).coerceAtLeast(0L))) {
          buf.clear()
          var at = offset
          while (buf.hasRemaining()) {
            val n = ch.read(buf, at)
            if (n < 0) break
            at += n
          }
          buf.flip()
          digest.update(buf)
        }
      }
      return digest.hex()
    }

    private fun fullHash(path: Path, onRead: (Long) -> Unit): String {
      val digest = MessageDigest.getInstance("SHA-256")
      Files.newInputStream(path).use { input ->
        val buf = ByteArray(1024 * 1024)
        while (true) {
          val n = input.read(buf)
          if (n < 0) break
          digest.update(buf, 0, n)
          onRead(n.toLong())
        }
      }
      return digest.hex()
    }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it) }
  }
}

fun formatBytes(bytes: Long): String {
  if (bytes < 1024) return "$bytes B"
  var v = bytes.toDouble()
  var unit = -1
  while (v >= 1024 && unit < 3) { v /= 1024; unit++ }
  return "%.1f %s".format(v, listOf("KB", "MB", "GB", "TB")[unit])
}
