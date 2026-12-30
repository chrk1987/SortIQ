package com.storiq.app.data

import android.content.Context
import android.graphics.Bitmap
import android.media.ExifInterface
import androidx.core.content.FileProvider
import java.io.File

/**
 * Sends photos without where they were taken: a copy is made with the location details removed
 * (the photo itself is untouched). JPEGs keep everything else (date, camera, quality); other
 * formats with a location are saved again as JPEG without it. Copies are deleted next time.
 */
object PhotoPrivacy {
  private val GPS_TAGS = listOf(
    ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
    ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
    ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_AREA_INFORMATION, ExifInterface.TAG_GPS_SPEED, ExifInterface.TAG_GPS_SPEED_REF,
    ExifInterface.TAG_GPS_IMG_DIRECTION, ExifInterface.TAG_GPS_IMG_DIRECTION_REF, ExifInterface.TAG_GPS_DEST_LATITUDE, ExifInterface.TAG_GPS_DEST_LONGITUDE,
    ExifInterface.TAG_GPS_VERSION_ID, ExifInterface.TAG_GPS_MAP_DATUM, ExifInterface.TAG_GPS_DOP, ExifInterface.TAG_GPS_SATELLITES, ExifInterface.TAG_GPS_STATUS
  )

  private fun dir(context: Context) = File(context.cacheDir, "shared")

  /** Deletes copies made for earlier sends. */
  fun clear(context: Context) { dir(context).listFiles()?.forEach { it.delete() } }

  /**
   * [items] with every photo replaced by a copy without its location (others as they are).
   * Blocking. [progress] gets (done, total). A photo that can't be copied is left out, never sent with its location.
   */
  fun withoutLocation(context: Context, items: List<FileItem>, progress: (Int, Int) -> Unit = { _, _ -> }): List<FileItem> {
    val d = dir(context).apply { mkdirs() }
    val used = HashSet<String>()
    return items.mapIndexedNotNull { i, f ->
      progress(i, items.size)
      if (!f.isImage || f.uri == null) return@mapIndexedNotNull f
      runCatching { strip(context, f, d, used) }.getOrNull()
    }.also { progress(items.size, items.size) }
  }

  private fun strip(context: Context, f: FileItem, d: File, used: MutableSet<String>): FileItem? {
    val jpeg = f.mimeType == "image/jpeg" || f.title.endsWith(".jpg", true) || f.title.endsWith(".jpeg", true)
    var name = f.title.ifBlank { "photo.jpg" }
    if (!jpeg) name = name.substringBeforeLast('.') + ".jpg"
    var n = 1; val base = name
    while (!used.add(name.lowercase())) { name = base.substringBeforeLast('.') + " ($n)." + base.substringAfterLast('.'); n++ }
    val out = File(d, name)
    if (jpeg) {
      context.contentResolver.openInputStream(f.uri!!)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: return null
      val exif = ExifInterface(out.absolutePath)
      GPS_TAGS.forEach { exif.setAttribute(it, null) }
      exif.saveAttributes()
    } else {
      // Not a JPEG: no location inside? Send it as it is.
      val has = runCatching { context.contentResolver.openInputStream(f.uri!!)?.use { ExifInterface(it).getLatLong(FloatArray(2)) } }.getOrNull() ?: true
      if (!has) return f
      val bmp = ImageAnalyzer.loadThumbnail(context.contentResolver, f.uri!!, 4096) ?: return null
      try { out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) } } finally { bmp.recycle() }
    }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", out)
    return f.copy(id = uri.toString(), title = name, uri = uri, fileSizeBytes = out.length(), mimeType = "image/jpeg")
  }

  /** True when the photo says where it was taken (as StorIQ can read it). */
  fun hasLocation(context: Context, f: FileItem): Boolean = runCatching {
    context.contentResolver.openInputStream(f.uri ?: return false)?.use { ExifInterface(it).getLatLong(FloatArray(2)) } ?: false
  }.getOrDefault(false)
}
