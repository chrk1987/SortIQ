package com.storiq.app.data

import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.util.Log
import com.storiq.app.StorIQApp
import java.io.File

/** Apps with a launcher icon that haven't been opened for months, biggest first. Needs Usage access. */
object UnusedApps {
  const val UNUSED_DAYS = 90
  private const val DAY_MS = 24L * 60 * 60 * 1000

  /** [lastUsed] 0 = not opened in the time the phone keeps records for (about a year at most). */
  data class App(val packageName: String, val label: String, val bytes: Long, val lastUsed: Long)

  /** Blocking: call off the main thread. */
  fun find(context: Context, now: Long = System.currentTimeMillis()): List<App> = runCatching {
    if (!AppCaches.hasUsageAccess(context)) return emptyList()
    val pm = context.packageManager
    val usm = context.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
    val ssm = context.getSystemService(StorageStatsManager::class.java)
    val lastUsed = HashMap<String, Long>()
    usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - 365 * DAY_MS, now).forEach { s ->
      val t = maxOf(s.lastTimeUsed, if (Build.VERSION.SDK_INT >= 29) s.lastTimeVisible else 0L)
      if (t > (lastUsed[s.packageName] ?: 0L)) lastUsed[s.packageName] = t
    }
    val cutoff = now - UNUSED_DAYS * DAY_MS
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.distinct()
      .filter { it != context.packageName }
      .mapNotNull { pkg ->
        runCatching {
          val info = pm.getApplicationInfo(pkg, 0)
          // Built-in apps can't be uninstalled; skip them unless the user installed an update.
          if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0 && info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0) return@runCatching null
          val installed = pm.getPackageInfo(pkg, 0).firstInstallTime
          val used = lastUsed[pkg] ?: 0L
          if (!isUnused(used, installed, cutoff)) return@runCatching null
          val st = ssm?.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
          App(pkg, pm.getApplicationLabel(info).toString(), st?.let { it.appBytes + it.dataBytes + it.cacheBytes } ?: 0L, used)
        }.getOrNull()
      }
      .sortedByDescending { it.bytes }
  }.onFailure { Log.w("StorIQUnused", "Unused apps failed", it) }.getOrDefault(emptyList())

  /** Not opened since [cutoff], and installed before it (a new app nobody opened yet doesn't count). */
  internal fun isUnused(lastUsed: Long, installed: Long, cutoff: Long): Boolean = lastUsed < cutoff && installed < cutoff

  fun describe(app: App, now: Long = System.currentTimeMillis()): String =
    if (app.lastUsed <= 0) "Not opened in the last year"
    else "Last opened ${((now - app.lastUsed) / DAY_MS / 30).coerceAtLeast(3)} months ago"

  /** The system's uninstall prompt (falls back to the app's info page). */
  fun uninstall(context: Context, packageName: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
      .onFailure { AppCaches.openAppInfo(context, packageName) }
  }
}

/** Folder sizes on shared storage, for the space map. Needs All files access. */
object SpaceMap {
  data class Node(val name: String, val path: String, val bytes: Long, val isDir: Boolean)

  private val sizes = HashMap<String, Long>()

  fun root(): File = Environment.getExternalStorageDirectory()

  /** Biggest children of [dir], with everything past the top [max] folded into "Other". Blocking. */
  fun children(dir: File, max: Int = 12): List<Node> {
    val kids = dir.listFiles()?.map { f ->
      Node(f.name, f.absolutePath, if (f.isDirectory) size(f) else f.length(), f.isDirectory)
    }?.filter { it.bytes > 0 }?.sortedByDescending { it.bytes } ?: return emptyList()
    if (kids.size <= max) return kids
    val rest = kids.drop(max - 1)
    return kids.take(max - 1) + Node("${rest.size} more", "", rest.sumOf { it.bytes }, false)
  }

  @Synchronized private fun cached(path: String) = sizes[path]
  @Synchronized private fun store(path: String, b: Long) { sizes[path] = b }

  fun size(dir: File): Long = cached(dir.absolutePath) ?: run {
    var total = 0L
    // Android/data and Android/obb can't be listed on newer Android: they simply count as empty here.
    dir.walkTopDown().onFail { _, _ -> }.forEach { if (it.isFile) total += it.length() }
    total.also { store(dir.absolutePath, it) }
  }

  @Synchronized fun clear() = sizes.clear()

  /**
   * Squarified treemap: rectangles (x, y, w, h) for [values] (largest first) filling a [w]×[h] box,
   * kept as close to square as possible.
   */
  fun layout(values: List<Double>, w: Float, h: Float): List<FloatArray> {
    val out = MutableList(values.size) { FloatArray(4) }
    val total = values.sum()
    if (total <= 0 || w <= 0 || h <= 0) return out
    val scale = w * h / total
    val areas = values.map { it * scale }
    var x = 0f; var y = 0f; var rw = w; var rh = h
    var i = 0
    while (i < areas.size) {
      val side = minOf(rw, rh)
      var j = i
      var row = 0.0
      var best = Double.MAX_VALUE
      // Grow the row while the worst aspect ratio improves.
      while (j < areas.size) {
        val next = row + areas[j]
        val worst = worst(areas.subList(i, j + 1), next, side.toDouble())
        if (worst > best) break
        best = worst; row = next; j++
      }
      val thick = (row / side).toFloat()
      var off = 0f
      for (k in i until j) {
        val len = (areas[k] / thick).toFloat()
        out[k] = if (rw >= rh) floatArrayOf(x, y + off, thick, len) else floatArrayOf(x + off, y, len, thick)
        off += len
      }
      if (rw >= rh) { x += thick; rw -= thick } else { y += thick; rh -= thick }
      i = j
    }
    return out
  }

  private fun worst(row: List<Double>, sum: Double, side: Double): Double {
    val mx = row.max(); val mn = row.min()
    val s2 = sum * sum; val w2 = side * side
    return maxOf(w2 * mx / s2, s2 / (w2 * mn))
  }
}

/** Moving big videos and old photos from the phone to an SD card. Android 11+ with All files access. */
object SdCard {
  private const val TAG = "StorIQSd"
  private const val DAY_MS = 24L * 60 * 60 * 1000

  /** The SD card's root folder, if one is mounted and writable. */
  fun root(context: Context): File? = runCatching {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !Environment.isExternalStorageManager()) return null
    context.getSystemService(StorageManager::class.java).storageVolumes
      .firstOrNull { it.isRemovable && it.state == Environment.MEDIA_MOUNTED && it.directory?.canWrite() == true }
      ?.directory
  }.getOrNull()

  /** Whether an SD card is in, even when StorIQ can't write to it yet. */
  fun present(context: Context): Boolean = runCatching {
    context.getSystemService(StorageManager::class.java).storageVolumes.any { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }
  }.getOrDefault(false)

  /** Phone files worth moving: large videos, and camera photos older than a year. */
  fun candidates(files: List<FileItem>, now: Long = System.currentTimeMillis()): List<FileItem> =
    files.filter { f ->
      f.storage == "Phone" && f.source == FileSource.MEDIA_STORE && f.filePath != null &&
        (f.category == FileCategory.LARGE_VIDEO || (f.category == FileCategory.LARGE_OLD_FILE && (f.isImage || f.isVideo)) ||
          (f.isImage && f.origin == "Camera" && now - f.dateMillis > 365 * DAY_MS && f.category == FileCategory.LARGE_PHOTO))
    }.distinctBy { it.id }

  /**
   * Copies each file to the same folder on the SD card (DCIM/Camera → SD/DCIM/Camera), checks the
   * size, then deletes the phone copy. Returns the moved items. Blocking.
   */
  fun move(context: Context, items: List<FileItem>, onEach: (Int) -> Unit = {}): List<FileItem> {
    val sd = root(context) ?: return emptyList()
    val phone = Environment.getExternalStorageDirectory()
    val moved = mutableListOf<FileItem>()
    val scan = mutableListOf<String>()
    items.forEachIndexed { i, item ->
      onEach(i)
      val src = item.filePath?.let(::File)?.takeIf { it.isFile } ?: return@forEachIndexed
      val rel = runCatching { src.relativeTo(phone).path }.getOrNull()?.takeIf { !it.startsWith("..") } ?: "StorIQ moved/${src.name}"
      var dest = File(sd, rel)
      var n = 1
      while (dest.exists()) dest = File(dest.parentFile, "${src.nameWithoutExtension} ($n).${src.extension}").also { n++ }
      if (sd.usableSpace < src.length() + 50L * 1024 * 1024) { Log.w(TAG, "SD card full"); return@forEachIndexed }
      val ok = runCatching {
        dest.parentFile?.mkdirs()
        src.copyTo(dest)
        dest.setLastModified(src.lastModified())
        dest.length() == src.length() && src.delete()
      }.getOrDefault(false)
      if (ok) { moved += item; scan += src.absolutePath; scan += dest.absolutePath }
      else { Log.w(TAG, "Couldn't move ${src.name}"); if (src.exists()) dest.delete() }
    }
    if (scan.isNotEmpty()) MediaScannerConnection.scanFile(context, scan.toTypedArray(), null, null)
    return moved
  }
}

/** This month at a glance: space freed, how much fuller the phone got, and the app that grew most. */
object MonthlyReport {
  private const val PREFS = "storiq_monthly"

  data class Report(
    val monthName: String,
    val freedBytes: Long,
    val cleanups: Int,
    /** Change in used space since the first reading this month (null = no reading yet). */
    val grewBytes: Long?,
    val topApp: AppGrowth.Growing?
  )

  fun monthStart(now: Long = System.currentTimeMillis(), monthsBack: Int = 0): Long =
    java.util.Calendar.getInstance().apply {
      timeInMillis = now
      set(java.util.Calendar.DAY_OF_MONTH, 1)
      set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
      set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
      add(java.util.Calendar.MONTH, -monthsBack)
    }.timeInMillis

  /** The report for the month starting at [from] (up to [to]). Blocking. */
  suspend fun build(context: Context, from: Long, to: Long): Report {
    val app = context.applicationContext as StorIQApp
    val history = app.database.historyDao().between(from, to)
    val trend = StorageTrend.history(context).filter { StorageTrend.dayMillis(it.day) in from until to }
    val name = java.text.SimpleDateFormat("MMMM", java.util.Locale.getDefault()).format(java.util.Date(from))
    return Report(
      monthName = name,
      freedBytes = history.sumOf { it.bytesFreed },
      cleanups = history.size,
      grewBytes = if (trend.size >= 2) trend.last().usedBytes - trend.first().usedBytes else null,
      topApp = AppGrowth.growing(context).firstOrNull()
    )
  }

  fun describe(r: Report): String = buildString {
    append(if (r.freedBytes > 0) "Freed ${Formatters.size(r.freedBytes)} in ${r.cleanups} ${if (r.cleanups == 1) "cleanup" else "cleanups"}" else "No cleanups")
    r.grewBytes?.let { g -> append(if (g >= 0) " · phone ${Formatters.size(g)} fuller" else " · phone ${Formatters.size(-g)} emptier") }
    r.topApp?.let { append(" · ${it.label} grew ${Formatters.size(it.grewBytes)}") }
  }

  /** True once per month, for the notification about the month just ended. */
  fun dueForLastMonth(context: Context, now: Long = System.currentTimeMillis()): Boolean {
    val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val start = monthStart(now)
    if (sp.getLong("sent_for", 0L) >= start) return false
    sp.edit().putLong("sent_for", start).apply()
    // Nothing to say on the first month StorIQ is used.
    return sp.getBoolean("seen_before", false).also { sp.edit().putBoolean("seen_before", true).apply() }
  }
}
