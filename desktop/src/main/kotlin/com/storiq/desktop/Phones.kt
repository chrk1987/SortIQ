package com.storiq.desktop

import java.io.File
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Android phones connected by USB with USB debugging on, reached through Google's `adb` tool.
 * The phone lists and compares its own files, so nothing is copied to the computer.
 *
 * A phone file is written as the path /StorIQ-phone/<serial>/storage/emulated/0/DCIM/x.jpg. It exists only
 * inside StorIQ: every use of a path that may be a phone's must ask [isPhone] before touching the disk.
 */
object Phones {
  private const val PREFIX = "StorIQ-phone"
  private const val INTERNAL = "/storage/emulated/0"
  private val CARD = Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")

  enum class Status { NO_ADB, NONE, NOT_ALLOWED, READY }
  data class Found(val status: Status, val serials: List<String> = emptyList())
  class Entry(val path: Path, val isFolder: Boolean, val isFile: Boolean, val size: Long, val modified: Long)
  class Listing(val entries: List<Entry>, val unreadable: Set<Path>, val failures: Int)

  private val names = java.util.concurrent.ConcurrentHashMap<String, String>()

  // ------------------------------------------------------------ paths

  fun isPhone(path: Path) = path.nameCount > 2 && path.getName(0).toString() == PREFIX

  internal fun pathOf(serial: String, onPhone: String): Path =
    Path.of("/$PREFIX/${serial.replace(":", "%3A")}$onPhone")

  private fun serialOf(path: Path) = path.getName(1).toString().replace("%3A", ":")

  /** The path as the phone knows it. Built from the parts, because Windows writes paths with backslashes. */
  internal fun onPhone(path: Path) = path.drop(2).joinToString("") { "/$it" }

  /** /storage/emulated/0 or /storage/<card>. */
  private fun volumeParts(path: Path) = if (path.nameCount > 3 && path.getName(3).toString() == "emulated") 5 else 4
  fun volumeOf(path: Path): String = path.take(volumeParts(path)).joinToString("/")

  fun display(path: Path): String {
    val phone = names[serialOf(path)] ?: "Phone"
    val volume = if (volumeParts(path) == 5) "Internal storage" else "SD card"
    return (listOf(phone, volume) + path.drop(volumeParts(path)).map { it.toString() }).joinToString(" / ")
  }

  // ------------------------------------------------------------ talking to the phone

  private val adb: String? by lazy {
    val exe = if (System.getProperty("os.name").startsWith("Windows")) "adb.exe" else "adb"
    val env = System.getenv()
    val home = System.getProperty("user.home")
    val folders = env["PATH"].orEmpty().split(File.pathSeparator) + listOfNotNull(
      env["ANDROID_HOME"]?.let { "$it/platform-tools" }, env["LOCALAPPDATA"]?.let { "$it/Android/Sdk/platform-tools" },
      "$home/Android/Sdk/platform-tools", "$home/platform-tools",
    )
    System.getProperty("storiq.adb") ?: folders.filter { it.isNotBlank() }.map { File(it, exe) }.firstOrNull { it.isFile }?.path
  }

  fun find(): Found {
    val tool = adb ?: return Found(Status.NO_ADB)
    val lines = try {
      val p = ProcessBuilder(tool, "devices").redirectErrorStream(true).start()
      p.outputStream.close()
      val text = p.inputStream.bufferedReader().readLines()
      p.waitFor(10, TimeUnit.SECONDS)
      text
    } catch (_: IOException) { return Found(Status.NO_ADB) }
    val devices = lines.mapNotNull { l -> l.split('\t').takeIf { it.size == 2 } }
    val ready = devices.filter { it[1].trim() == "device" }.map { it[0] }
    return Found(if (ready.isNotEmpty()) Status.READY else if (devices.isNotEmpty()) Status.NOT_ALLOWED else Status.NONE, ready)
  }

  fun drives(serial: String): List<Drive> {
    names[serial] = shell(serial, "getprop ro.product.marketname; getprop ro.product.model").firstOrNull { it.isNotBlank() }?.trim() ?: "Phone"
    val cards = shell(serial, "ls /storage").map { it.trim() }.filter { CARD.matches(it) }.map { "/storage/$it" }
    return (listOf(INTERNAL) + cards).mapNotNull { volume ->
      // Filesystem, total, used, available… in KB
      val df = shell(serial, "df -k ${quote(volume)}").lastOrNull()?.trim()?.split(Regex("\\s+")).orEmpty()
      val total = df.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
      val path = pathOf(serial, volume)
      Drive(path, display(path), (df.getOrNull(3)?.toLongOrNull() ?: 0) * 1024, total * 1024)
    }
  }

  private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
  private fun quote(p: Path) = quote(onPhone(p))

  /** Runs [script] in the phone's shell. It goes in through stdin, so its length and quoting are not limited by Windows. */
  private fun shell(serial: String, script: String, onError: (String) -> Unit = {}, onLine: ((String) -> Unit)? = null): List<String> {
    val p = ProcessBuilder(adb ?: throw IOException("adb is not installed"), "-s", serial, "shell", "-T", "sh").start()
    try {
      val errors = java.util.Collections.synchronizedList(ArrayList<String>())
      val readErrors = thread(isDaemon = true) { runCatching { p.errorStream.bufferedReader().forEachLine { errors += it } } }
      // Written from its own thread: a long script and long answers would otherwise block each other.
      thread(isDaemon = true) {
        runCatching { p.outputStream.use { it.write((script + "\necho StorIQ-end\n").toByteArray()) } }
      }
      val lines = ArrayList<String>()
      var ended = false
      p.inputStream.bufferedReader().forEachLine { raw ->
        val line = raw.removeSuffix("\r")
        if (line == "StorIQ-end") ended = true else if (onLine != null) onLine(line) else lines += line
      }
      p.waitFor()
      readErrors.join(2000)
      if (!ended) throw IOException("The phone was disconnected. ${errors.firstOrNull().orEmpty()}".trim())
      errors.toList().forEach(onError)
      return lines
    } finally {
      p.destroy()
    }
  }

  // ------------------------------------------------------------ reading

  fun folderExists(path: Path): Boolean = try {
    "yes" in shell(serialOf(path), "[ -d ${quote(path)} ] && echo yes")
  } catch (_: IOException) { false }

  fun subfolders(path: Path): List<Path> =
    shell(serialOf(path), "find ${quote(path)}/ -maxdepth 1 -mindepth 1 -type d").mapNotNull { child(path, it.substringAfterLast('/')) }

  private fun child(parent: Path, name: String): Path? =
    try { parent.resolve(name) } catch (_: InvalidPathException) { null } // a name Windows can't write

  /** Everything below [root]. Apps' private folders are closed to USB debugging and left out. */
  fun list(root: Path): Listing {
    val serial = serialOf(root)
    val android = "/" + onPhone(root).split('/').filter { it.isNotEmpty() }.take(volumeParts(root) - 2).joinToString("/") + "/Android"
    val entries = ArrayList<Entry>()
    val unreadable = HashSet<Path>()
    var failures = 0
    // Small batches: Android's own "find -exec … +" builds commands that Android then refuses as too long.
    val script = "find ${quote(root)} \\( -path ${quote("$android/data")} -o -path ${quote("$android/obb")} \\) -prune " +
      "-o -print0 | xargs -0 -n 200 stat -c '%F|%s|%Y|%n'"
    shell(serial, script, onError = { line ->
      failures++
      // find: '/storage/…': Permission denied
      val at = line.indexOf("/storage/")
      if (at >= 0) runCatching { unreadable += listOf(pathOf(serial, line.substring(at).substringBeforeLast(": ").trimEnd('\'', '’', '"'))) }
    }) { line ->
      val f = line.split('|', limit = 4)
      val size = f.getOrNull(1)?.toLongOrNull()
      val seconds = f.getOrNull(2)?.toLongOrNull()
      val path = f.getOrNull(3)?.takeIf { it.startsWith("/storage/") }?.let { runCatching { pathOf(serial, it) }.getOrNull() }
      if (size == null || seconds == null || path == null) failures++
      else if (path != root) entries += Entry(path, f[0] == "directory", f[0].startsWith("regular"), size, seconds * 1000)
    }
    return Listing(entries, unreadable, failures)
  }

  /** SHA-256 worked out by the phone; [edges] reads only the first and last 64 KB, like Scanner.edgeHash. */
  fun hashes(files: List<Path>, edges: Boolean, onDone: (Path) -> Unit): Map<Path, String> {
    val out = HashMap<Path, String>()
    files.groupBy(::serialOf).forEach { (serial, group) ->
      val script = buildString {
        group.forEachIndexed { i, f ->
          val q = quote(f)
          append("echo \"$i \$(")
          append(if (edges) "{ head -c 65536 $q && tail -c 65536 $q; } | sha256sum" else "sha256sum < $q").append(")\"\n")
        }
      }
      shell(serial, script) { line ->
        val parts = line.split(' ')
        val file = parts[0].toIntOrNull()?.let(group::getOrNull) ?: return@shell
        parts.getOrNull(1)?.takeIf { it.length == 64 }?.let { out[file] = it }
        onDone(file)
      }
    }
    return out
  }

  /** Those of [items] whose size and time are still what the scan saw. */
  fun unchanged(items: Collection<FoundItem>): Set<Path> {
    val ok = HashSet<Path>()
    items.groupBy { serialOf(it.path) }.forEach { (serial, group) ->
      val script = group.withIndex().joinToString("\n") { (i, it) -> "[ ${same(it)} ] && echo $i" }
      try { shell(serial, script).forEach { l -> l.toIntOrNull()?.let { ok.add(group[it].path) } } } catch (_: IOException) {}
    }
    return ok
  }

  private fun same(i: FoundItem) = "\"\$(stat -c '%s|%Y' ${quote(i.path)} 2>/dev/null)\" = '${i.size}|${i.modified / 1000}'"

  // ------------------------------------------------------------ StorIQ Trash on the phone

  /** Moves [items], all found under [root], into a new batch. Returns what moved. */
  fun moveToTrash(root: Path, items: List<FoundItem>, stamp: String): Set<Path> {
    val trash = root.resolve(StorIQTrash.FOLDER)
    val batch = trash.resolve(stamp)
    val moved = HashSet<Path>()
    val script = buildString {
      // .nomedia keeps removed photos out of the gallery. mkdir without -p: a batch is never reused.
      append("mkdir -p ${quote(trash)} && : > ${quote(trash.resolve(".nomedia"))}; mkdir ${quote(batch)} || { echo StorIQ-end; exit; }\n")
      items.forEachIndexed { i, item ->
        val from = quote(item.path)
        val to = batch.resolve(root.relativize(item.path))
        val check = if (item.category == Category.EMPTY_FOLDER) "[ -d $from ] && [ -z \"\$(find $from ! -type d 2>&1)\" ]" else "[ ${same(item)} ]"
        append("$check && mkdir -p ${quote(to.parent)} && mv -n $from ${quote(to)} && [ ! -e $from ] && [ -e ${quote(to)} ] && echo $i\n")
      }
      append(tidy(batch))
    }
    shell(serialOf(root), script).forEach { l -> l.toIntOrNull()?.let { moved.add(items[it].path) } }
    return moved
  }

  /** Drops an empty batch, then the trash folder when only its .nomedia is left. rmdir refuses anything else. */
  private fun tidy(batch: Path): String {
    val trash = quote(batch.parent)
    return "rmdir ${quote(batch)} 2>/dev/null\n[ \"\$(ls -A $trash)\" = .nomedia ] && rm ${quote(batch.parent.resolve(".nomedia"))} && rmdir $trash\n"
  }

  fun batches(trash: Path): List<StorIQTrash.Batch> = try {
    if (!folderExists(trash)) emptyList()
    else {
      val entries = list(trash).entries
      entries.filter { it.isFolder && it.path.parent == trash }.map { b ->
        val files = entries.filter { !it.isFolder && it.path.startsWith(b.path) }
        StorIQTrash.Batch(b.path, trash.parent, files.size, files.sumOf { it.size })
      }
    }
  } catch (_: IOException) { emptyList() }

  fun restore(batch: StorIQTrash.Batch): StorIQTrash.Report {
    val entries = list(batch.dir).entries
    fun original(p: Path) = batch.root.resolve(batch.dir.relativize(p))
    val files = entries.filter { !it.isFolder }
    val folders = entries.filter { it.isFolder }.sortedBy { it.path.nameCount }
    val script = buildString {
      folders.forEach { append("mkdir -p ${quote(original(it.path))}\n") }
      files.forEachIndexed { i, f ->
        val to = quote(original(f.path))
        append("[ ! -e $to ] && mv -n ${quote(f.path)} $to && [ ! -e ${quote(f.path)} ] && echo $i\n")
      }
      folders.reversed().forEach { append("rmdir ${quote(it.path)} 2>/dev/null\n") }
      append(tidy(batch.dir))
    }
    val back = shell(serialOf(batch.dir), script).mapNotNull { it.toIntOrNull() }.toSet()
    val (done, left) = files.withIndex().partition { it.index in back }
    return StorIQTrash.Report(
      done.map { original(it.value.path) }.toSet(), done.sumOf { it.value.size },
      left.map { original(it.value.path) to "Something else is in its old place, or the phone refused" },
    )
  }

  fun deleteForever(batch: StorIQTrash.Batch): StorIQTrash.Report {
    require(batch.dir.parent.fileName.toString() == StorIQTrash.FOLDER)
    val files = list(batch.dir).entries.filter { !it.isFolder }
    shell(serialOf(batch.dir), "rm -rf ${quote(batch.dir)}\n${tidy(batch.dir)}")
    val left = if (folderExists(batch.dir)) list(batch.dir).entries.map { it.path }.toSet() else emptySet()
    val done = files.filter { it.path !in left }
    return StorIQTrash.Report(done.map { it.path }.toSet(), done.sumOf { it.size }, files.filter { it.path in left }.map { it.path to "The phone refused" })
  }
}

/** How a path is shown to the user. */
fun Path.shown(): String = if (Phones.isPhone(this)) Phones.display(this) else toString()
