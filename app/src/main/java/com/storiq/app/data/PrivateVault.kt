package com.storiq.app.data

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * Private vault: photos and videos moved into a hidden folder (Pictures/.StorIQ Vault, with a
 * .nomedia marker) so the gallery and photo pickers don't show them. Opened only after the screen
 * lock in StorIQ. Files stay on the phone's shared storage, so they survive reinstalling StorIQ;
 * they aren't encrypted, and a file manager can still see the folder.
 */
object PrivateVault {
  private const val TAG = "StorIQVault"
  private const val INDEX = ".index.json"

  fun dir(): File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ".StorIQ Vault")

  fun canUse(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

  private fun index(): JSONObject = runCatching { JSONObject(File(dir(), INDEX).readText()) }.getOrDefault(JSONObject())
  private fun saveIndex(o: JSONObject) { runCatching { File(dir(), INDEX).writeText(o.toString()) } }

  /** Files in the vault, newest first. */
  fun list(): List<File> =
    dir().listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.sortedByDescending { it.lastModified() } ?: emptyList()

  /** Moves [items] into the vault; returns the ids moved. Blocking. */
  @Suppress("DEPRECATION")
  fun hide(context: Context, items: List<FileItem>): List<String> {
    val d = dir().apply { mkdirs() }
    File(d, ".nomedia").let { if (!it.exists()) runCatching { it.createNewFile() } }
    val idx = index()
    val moved = mutableListOf<String>()
    val scan = mutableListOf<String>()
    items.forEach { item ->
      val path = item.filePath ?: item.uri?.let { pathOf(context, it) } ?: return@forEach
      val src = File(path)
      if (!src.exists()) return@forEach
      var dest = File(d, src.name)
      var n = 1
      while (dest.exists()) dest = File(d, "${src.nameWithoutExtension} ($n).${src.extension}").also { n++ }
      val ok = runCatching { src.renameTo(dest) || (src.copyTo(dest).length() == src.length() && src.delete()) }.getOrDefault(false)
      if (ok) {
        dest.setLastModified(item.dateMillis.takeIf { it > 0 } ?: dest.lastModified())
        idx.put(dest.name, src.absolutePath)
        moved += item.id
        scan += src.absolutePath
      } else Log.w(TAG, "Couldn't move ${src.name}")
    }
    saveIndex(idx)
    // The gallery forgets the old places.
    if (scan.isNotEmpty()) MediaScannerConnection.scanFile(context, scan.toTypedArray(), null, null)
    return moved
  }

  /** Puts files back where they came from (or Pictures/Restored when that folder is gone). Returns how many. */
  fun restore(context: Context, files: List<File>): Int {
    val idx = index()
    val scan = mutableListOf<String>()
    files.forEach { f ->
      val original = idx.optString(f.name).takeIf { it.isNotEmpty() }?.let(::File)
        ?: File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Restored/${f.name}")
      var dest = original
      var n = 1
      while (dest.exists()) dest = File(original.parentFile, "${original.nameWithoutExtension} ($n).${original.extension}").also { n++ }
      dest.parentFile?.mkdirs()
      val ok = runCatching { f.renameTo(dest) || (f.copyTo(dest).length() == f.length() && f.delete()) }.getOrDefault(false)
      if (ok) { idx.remove(f.name); scan += dest.absolutePath }
    }
    saveIndex(idx)
    if (scan.isNotEmpty()) MediaScannerConnection.scanFile(context, scan.toTypedArray(), null, null)
    return scan.size
  }

  @Suppress("DEPRECATION")
  private fun pathOf(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
  }.getOrNull()
}
