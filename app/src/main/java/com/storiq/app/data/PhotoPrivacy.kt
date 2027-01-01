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
  fun withoutLocation(context: Context, items: List<FileItem>, progress: (Int, Int) -> Unit = { _, _ -> }): List<FileItem> =
    forSending(context, items, removeLocation = true, heicAsJpg = false, progress = progress)

  /** HEIC/HEIF photos: many phones (and Windows PCs) can't open them. */
  internal fun isHeic(f: FileItem): Boolean =
    f.mimeType.lowercase() in setOf("image/heic", "image/heif", "image/heic-sequence", "image/heif-sequence") ||
      f.title.substringAfterLast('.', "").lowercase() in setOf("heic", "heif")

  /** True when sending [items] needs copies made first. */
  internal fun needsCopies(items: List<FileItem>, removeLocation: Boolean, heicAsJpg: Boolean): Boolean =
    items.any { it.isImage && (removeLocation || (heicAsJpg && isHeic(it))) }

  /**
   * [items] ready to send: photos without their location ([removeLocation]) and HEIC photos as JPG
   * ([heicAsJpg]); everything else as it is. Blocking. A photo that can't be copied is left out
   * rather than sent with its location.
   */
  fun forSending(context: Context, items: List<FileItem>, removeLocation: Boolean, heicAsJpg: Boolean, progress: (Int, Int) -> Unit = { _, _ -> }): List<FileItem> {
    val d = dir(context).apply { mkdirs() }
    val used = HashSet<String>()
    return items.mapIndexedNotNull { i, f ->
      progress(i, items.size)
      if (!f.isImage || f.uri == null) return@mapIndexedNotNull f
      val heic = heicAsJpg && isHeic(f)
      when {
        removeLocation -> runCatching { strip(context, f, d, used, forceJpg = heic) }.getOrNull()
        heic -> runCatching { toJpg(context, f, d, used) }.getOrNull() ?: f
        else -> f
      }
    }.also { progress(items.size, items.size) }
  }

  private fun uniqueName(f: FileItem, used: MutableSet<String>): String {
    var name = f.title.ifBlank { "photo.jpg" }.substringBeforeLast('.') + ".jpg"
    var n = 1; val base = name
    while (!used.add(name.lowercase())) { name = base.substringBeforeLast('.') + " ($n).jpg"; n++ }
    return name
  }

  /** A JPG copy of a HEIC photo (full size, turned the right way, location removed too). */
  private fun toJpg(context: Context, f: FileItem, d: File, used: MutableSet<String>): FileItem? {
    val name = uniqueName(f, used)
    val out = File(d, name)
    val bmp = ImageAnalyzer.loadThumbnail(context.contentResolver, f.uri!!, 4096) ?: return null
    try { out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) } } finally { bmp.recycle() }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", out)
    return f.copy(id = uri.toString(), title = name, uri = uri, fileSizeBytes = out.length(), mimeType = "image/jpeg")
  }

  private fun strip(context: Context, f: FileItem, d: File, used: MutableSet<String>, forceJpg: Boolean = false): FileItem? {
    if (forceJpg) return toJpg(context, f, d, used)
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
