package com.storiq.app.data

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Sorts the loose files at the top of Download into folders by type (PDFs, Documents, Photos,
 * Videos, Music, Apps, Archives). Folders already there and files still downloading are left
 * alone. The last tidy can be undone. Needs All files access.
 */
object TidyDownloads {
  private const val LOG = "tidy_last.json"
  private const val PREFS = "storiq_tidy"
  /** Files changed this recently may still be downloading. */
  private const val SETTLE_MS = 10 * 60 * 1000L

  data class Move(val from: File, val to: File)

  private val KINDS = linkedMapOf(
    "PDFs" to setOf("pdf"),
    "Documents" to setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "txt", "rtf", "csv", "epub", "md", "vcf", "ics"),
    "Photos" to setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp"),
    "Videos" to setOf("mp4", "mkv", "mov", "avi", "webm", "3gp", "m4v"),
    "Music" to setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "amr"),
    "Apps" to setOf("apk", "xapk", "apks", "apkm"),
    "Archives" to setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz")
  )
  private val DOWNLOADING = setOf("crdownload", "part", "partial", "tmp", "download", "opdownload")

  /** The folder a file goes to, or null to leave it where it is. */
  internal fun folderFor(name: String): String? {
    val ext = name.substringAfterLast('.', "").lowercase()
    return KINDS.entries.firstOrNull { ext in it.value }?.key
  }

  @Suppress("DEPRECATION")
  fun downloadDir(): File = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

  /** What a tidy would move now. */
  internal fun plan(dir: File = downloadDir(), now: Long = System.currentTimeMillis()): List<Move> {
    val taken = HashSet<String>()
    return dir.listFiles().orEmpty()
      .filter { it.isFile && !it.name.startsWith('.') && it.extension.lowercase() !in DOWNLOADING && now - it.lastModified() > SETTLE_MS }
      .sortedBy { it.name.lowercase() }
      .mapNotNull { f ->
        val folder = folderFor(f.name) ?: return@mapNotNull null
        val target = File(dir, folder)
        var to = File(target, f.name); var n = 1
        while (to.exists() || !taken.add(to.path.lowercase())) {
          to = File(target, f.nameWithoutExtension + " ($n)" + (if (f.extension.isNotEmpty()) "." + f.extension else "")); n++
        }
        Move(f, to)
      }
  }

  /** Moves the files; returns how many moved. Blocking. */
  fun apply(context: Context, moves: List<Move>): Int {
    val done = moves.filter { m -> m.to.parentFile?.mkdirs(); m.from.renameTo(m.to) }
    if (done.isEmpty()) return 0
    val log = JSONArray()
    done.forEach { log.put(JSONObject().put("from", it.from.path).put("to", it.to.path)) }
    File(context.filesDir, LOG).writeText(log.toString())
    scan(context, done.flatMap { listOf(it.from.path, it.to.path) })
    return done.size
  }

  fun canUndo(context: Context) = File(context.filesDir, LOG).exists()

  /** Puts the files of the last tidy back; returns how many. Blocking. */
  fun undo(context: Context): Int {
    val f = File(context.filesDir, LOG)
    val log = runCatching { JSONArray(f.readText()) }.getOrNull() ?: return 0
    val back = (0 until log.length()).map { log.getJSONObject(it) }.map { Move(File(it.getString("to")), File(it.getString("from"))) }
      .filter { it.from.exists() && !it.to.exists() && it.from.renameTo(it.to) }
    f.delete()
    // Folders the tidy made and left empty go too.
    back.mapNotNull { it.from.parentFile }.distinct().filter { it.list()?.isEmpty() == true }.forEach { it.delete() }
    scan(context, back.flatMap { listOf(it.from.path, it.to.path) })
    return back.size
  }

  private fun scan(context: Context, paths: List<String>) {
    if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
  }

  fun isWeekly(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("weekly", false)
  fun setWeekly(context: Context, on: Boolean) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("weekly", on).apply()
    CleanupReminder.reschedule(context)
  }
}
