package com.storiq.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

data class Drive(val path: Path, val name: String, val free: Long, val total: Long)

object Drives {
  private val isWindows = System.getProperty("os.name").startsWith("Windows")

  /** Mount points only, without touching the disks, so asking often does not keep them spinning. */
  fun paths(): List<Path> {
    val home = Path.of(System.getProperty("user.home"))
    if (isWindows) return listOf(home) + File.listRoots().map { it.toPath() }
    val mounts = runCatching { Files.readAllLines(Path.of("/proc/mounts")) }.getOrDefault(emptyList())
    return listOf(home) + mountPoints(mounts).map { Path.of(it) }
  }

  /** Disks from /proc/mounts lines, where spaces in names are written as \040. */
  internal fun mountPoints(lines: List<String>): List<String> = lines.mapNotNull { it.split(' ').getOrNull(1) }
    .map { m -> Regex("""\\([0-7]{3})""").replace(m) { it.groupValues[1].toInt(8).toChar().toString() } }
    .filter { m -> listOf("/media/", "/run/media/", "/mnt/").any { m.startsWith(it) } }
    .distinct()

  /** Folders worth offering in the picker: what a scan would enter. */
  fun subfolders(folder: Path): List<Path> {
    val all = if (Phones.isPhone(folder)) Phones.subfolders(folder)
    else Files.newDirectoryStream(folder).use { s -> s.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) } }
    return all.filter { p ->
      val hidden = if (Phones.isPhone(p)) Scanner.isHiddenName(p) else runCatching { Files.isHidden(p) }.getOrDefault(true)
      !Scanner.skipFolder(p, hidden)
    }.sortedBy { it.fileName.toString().lowercase() }
  }

  fun describe(path: Path): Drive? {
    val file = path.toFile()
    val total = file.totalSpace
    if (total <= 0) return null // an empty card reader or DVD drive
    val name = when {
      path == Path.of(System.getProperty("user.home")) -> "Home folder"
      isWindows -> "Drive ${path.toString().trimEnd('\\')}"
      else -> path.fileName.toString()
    }
    return Drive(path, name, file.usableSpace, total)
  }
}
