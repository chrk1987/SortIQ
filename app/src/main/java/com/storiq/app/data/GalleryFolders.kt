package com.storiq.app.data

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Keeps whole folders out of the gallery (WhatsApp Images, Telegram, screenshots…) without moving
 * anything: a ".nomedia" file in the folder tells Android's gallery to skip it. Switch it back any
 * time. Hidden photos are still on the phone and still in StorIQ's All files. Needs All files access.
 */
object GalleryFolders {
  data class Folder(val path: String, val name: String, val where: String, val count: Int, val bytes: Long, val hidden: Boolean)

  /** Folders with photos or videos (shown or hidden), most files first. Blocking. */
  @Suppress("DEPRECATION")
  fun list(context: Context): List<Folder> {
    val root = Environment.getExternalStorageDirectory()
    val counts = HashMap<String, Pair<Int, Long>>()
    fun add(path: String, size: Long) { val p = counts[path]; counts[path] = ((p?.first ?: 0) + 1) to ((p?.second ?: 0L) + size) }
    // What the gallery shows now.
    listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).forEach { uri ->
      runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
          while (c.moveToNext()) { val d = c.getString(0) ?: continue; add(d.substringBeforeLast('/'), c.getLong(1)) }
        }
      }
    }
    // Folders already hidden by a .nomedia file (ours or an app's) in the usual places.
    val places = listOf("DCIM", "Pictures", "Movies", "Download", "Telegram", "Android/media/com.whatsapp/WhatsApp/Media",
      "Android/media/com.whatsapp.w4b/WhatsApp Business/Media", "Android/media/org.telegram.messenger/Telegram")
    places.map { File(root, it) }.filter { it.isDirectory }.forEach { top ->
      top.walkTopDown().maxDepth(3).filter { it.isDirectory && File(it, ".nomedia").exists() }.forEach { d ->
        if (!counts.containsKey(d.absolutePath)) {
          val media = d.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in MEDIA }
          if (media.isNotEmpty()) counts[d.absolutePath] = media.size to media.sumOf { it.length() }
        }
      }
    }
    return counts.map { (path, v) ->
      val f = File(path)
      Folder(path, f.name, f.parentFile?.relativeToOrNull(root)?.path.orEmpty().ifBlank { "Phone storage" }, v.first, v.second, File(f, ".nomedia").exists())
    }.filter { !it.path.contains("/.") }.sortedWith(compareByDescending<Folder> { it.hidden }.thenByDescending { it.count })
  }

  private val MEDIA = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "mp4", "mkv", "mov", "3gp", "webm")

  /** Hides or shows [path] in the gallery, then asks Android to look at its files again. */
  fun setHidden(context: Context, path: String, hide: Boolean): Boolean {
    val dir = File(path)
    if (!dir.isDirectory) return false
    val marker = File(dir, ".nomedia")
    val ok = runCatching { if (hide) (marker.exists() || marker.createNewFile()) else (!marker.exists() || marker.delete()) }.getOrDefault(false)
    if (ok) {
      val files = dir.listFiles().orEmpty().filter { it.isFile }.map { it.absolutePath }
      MediaScannerConnection.scanFile(context, (files + marker.absolutePath + dir.absolutePath).toTypedArray(), null, null)
    }
    return ok
  }
}
