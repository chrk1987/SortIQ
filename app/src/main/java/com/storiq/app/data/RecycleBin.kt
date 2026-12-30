package com.storiq.app.data

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Recently deleted documents and other files (Android's own trash covers gallery photos and
 * videos, not PDFs, ZIPs or files the gallery hides). Deleted files are moved into a hidden
 * folder on the same storage (instant, no copying) and can be put back for 30 days; after that,
 * or when you empty the bin, they're gone for good. Needs All files access.
 */
object RecycleBin {
  private const val TAG = "StorIQBin"
  const val KEEP_DAYS = 30
  private const val DAY_MS = 24L * 60 * 60 * 1000
  private const val INDEX = "index.json"

  data class Entry(val binName: String, val originalPath: String, val deletedAt: Long, val size: Long) {
    val name: String get() = originalPath.substringAfterLast('/')
    val folder: String get() = originalPath.substringBeforeLast('/').substringAfterLast('/')
    fun daysLeft(now: Long = System.currentTimeMillis()) = (KEEP_DAYS - ((now - deletedAt) / DAY_MS).toInt()).coerceAtLeast(0)
  }

  fun dir(): File = File(Environment.getExternalStorageDirectory(), ".StorIQ Bin")

  private val lock = Any()

  private fun read(): MutableList<Entry> = runCatching {
    val f = File(dir(), INDEX)
    if (!f.exists()) return mutableListOf()
    val a = JSONArray(f.readText())
    (0 until a.length()).map { a.getJSONObject(it) }.map {
      Entry(it.getString("b"), it.getString("p"), it.getLong("t"), it.optLong("s"))
    }.toMutableList()
  }.getOrDefault(mutableListOf())

  private fun write(list: List<Entry>) = runCatching {
    val a = JSONArray()
    list.forEach { a.put(JSONObject().put("b", it.binName).put("p", it.originalPath).put("t", it.deletedAt).put("s", it.size)) }
    File(dir(), INDEX).writeText(a.toString())
  }.onFailure { Log.w(TAG, "Index write failed", it) }

  /**
   * Moves [file] into the bin. False when it can't (another storage such as an SD card, or no
   * access); the caller then deletes it as before.
   */
  fun moveIn(file: File): Boolean = synchronized(lock) {
    runCatching {
      if (!file.isFile) return false
      val d = dir()
      if (!d.exists() && !d.mkdirs()) return false
      File(d, ".nomedia").takeIf { !it.exists() }?.createNewFile()
      val binName = "${System.currentTimeMillis()}_${file.name}"
      val size = file.length()
      if (!file.renameTo(File(d, binName))) return false
      write(read() + Entry(binName, file.absolutePath, System.currentTimeMillis(), size))
      true
    }.onFailure { Log.w(TAG, "Move to bin failed: ${file.name}", it) }.getOrDefault(false)
  }

  /** Newest first. Blocking. */
  fun list(): List<Entry> = synchronized(lock) { read().filter { File(dir(), it.binName).exists() }.sortedByDescending { it.deletedAt } }

  /** Puts files back where they were (renamed "name (1).ext" if something new is there). */
  fun restore(context: Context, entries: List<Entry>): Int = synchronized(lock) {
    val all = read()
    var n = 0
    val back = ArrayList<String>()
    entries.forEach { e ->
      val src = File(dir(), e.binName)
      var dst = File(e.originalPath)
      dst.parentFile?.mkdirs()
      var i = 1
      while (dst.exists()) {
        dst = File(File(e.originalPath).parentFile, "${e.name.substringBeforeLast('.')} ($i)" + e.name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" })
        i++
      }
      if (src.renameTo(dst)) { n++; back += dst.absolutePath; all.removeAll { it.binName == e.binName } }
    }
    write(all)
    if (back.isNotEmpty()) MediaScannerConnection.scanFile(context, back.toTypedArray(), null, null)
    n
  }

  /** Removes these for good; returns the bytes freed. */
  fun deleteForGood(entries: List<Entry>): Long = synchronized(lock) {
    val all = read()
    var freed = 0L
    entries.forEach { e ->
      val f = File(dir(), e.binName)
      val size = f.length()
      if (!f.exists() || f.delete()) { freed += size; all.removeAll { it.binName == e.binName } }
    }
    write(all)
    freed
  }

  /** Empties what has been in the bin longer than 30 days. */
  fun purgeOld(now: Long = System.currentTimeMillis()): Long =
    deleteForGood(synchronized(lock) { read() }.filter { now - it.deletedAt > KEEP_DAYS * DAY_MS })

  fun totalBytes(): Long = list().sumOf { it.size }
}
