package com.storiq.app.data

import android.content.ContentUris
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/**
 * Motion photos ("live" photos): a JPEG with a 2–3 second video appended after the picture
 * (Google's Motion Photo format, used by Pixel, OPPO, OnePlus, Xiaomi, newer Samsung and others).
 * Removing the video keeps the photo exactly as it is (same pixels, same file name and folder)
 * and saves the video's size. Results are cached per file.
 */
object MotionPhotos {
  private const val TAG = "StorIQMotion"
  private const val HEAD = 256 * 1024
  private const val CACHE = "motion_photos.json"

  data class Found(val item: FileItem, val path: String, val videoBytes: Long)

  /** Camera JPEGs with an embedded video. Blocking; reads the first 256 KB of files not seen before. */
  @Suppress("DEPRECATION")
  fun find(context: Context, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<Found> {
    val cacheFile = File(context.filesDir, CACHE)
    val cache = runCatching { JSONObject(cacheFile.readText()) }.getOrDefault(JSONObject())
    val fresh = JSONObject()
    val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val rows = ArrayList<Array<Any?>>()
    context.contentResolver.query(
      base,
      arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATA, MediaStore.Images.Media.SIZE,
        MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_TAKEN),
      "${MediaStore.Images.Media.MIME_TYPE} = ? AND ${MediaStore.Images.Media.DATA} LIKE ?", arrayOf("image/jpeg", "%/DCIM/%"), null
    )?.use { c -> while (c.moveToNext()) rows += arrayOf(c.getLong(0), c.getString(1), c.getLong(2), c.getLong(3), c.getString(4), c.getLong(5)) }
    val out = ArrayList<Found>()
    rows.forEachIndexed { i, r ->
      val id = r[0] as Long; val path = r[1] as String? ?: return@forEachIndexed
      val size = r[2] as Long; val mod = r[3] as Long
      val key = "$id"
      val stamp = "$size:$mod"
      val cached = cache.optString(key).takeIf { it.startsWith("$stamp:") }?.substringAfterLast(':')?.toLongOrNull()
      val video = cached ?: (videoLength(File(path)) ?: 0L)
      fresh.put(key, "$stamp:$video")
      if (video > 0) {
        val uri = ContentUris.withAppendedId(base, id)
        val taken = (r[5] as Long).takeIf { it > 0 } ?: mod * 1000
        out += Found(
          FileItem(
            id = uri.toString(), title = r[4] as String? ?: File(path).name, category = FileCategory.LARGE_PHOTO,
            fileSize = Formatters.size(size), fileSizeBytes = size, date = Formatters.date(taken), dateMillis = taken,
            uri = uri, filePath = path, mimeType = "image/jpeg", groupTag = "Motion photo"
          ), path, video
        )
      }
      if (i % 50 == 0) onProgress(i, rows.size)
    }
    runCatching { cacheFile.writeText(fresh.toString()) }
    return out.sortedByDescending { it.videoBytes }
  }

  /** Bytes of the video appended to [f], or null when it isn't a motion photo (checked: an MP4 really starts there). */
  internal fun videoLength(f: File): Long? = runCatching {
    RandomAccessFile(f, "r").use { raf ->
      val size = raf.length()
      val head = ByteArray(minOf(HEAD.toLong(), size).toInt())
      raf.readFully(head)
      val len = lengthFromXmp(String(head, Charsets.ISO_8859_1)) ?: return null
      if (len <= 0 || len >= size) return null
      val box = ByteArray(8)
      raf.seek(size - len)
      raf.readFully(box)
      if (String(box, 4, 4, Charsets.ISO_8859_1) != "ftyp") return null
      len
    }
  }.getOrNull()

  /** The video's length from the photo's XMP: Container item "MotionPhoto" length, or the older MicroVideoOffset. */
  internal fun lengthFromXmp(xmp: String): Long? {
    val flagged = Regex("""(MotionPhoto|MicroVideo)\s*=\s*"1"""").containsMatchIn(xmp) ||
      Regex("""<GCamera:(MotionPhoto|MicroVideo)>1<""").containsMatchIn(xmp)
    if (!flagged) return null
    // <Container:Item Item:Semantic="MotionPhoto" Item:Length="1234" …/> (attributes in any order)
    Regex("""<Container:Item\b[^>]*>""").findAll(xmp).forEach { m ->
      val tag = m.value
      if (Regex("""Item:Semantic\s*=\s*"MotionPhoto"""").containsMatchIn(tag)) {
        Regex("""Item:Length\s*=\s*"(\d+)"""").find(tag)?.let { return it.groupValues[1].toLong() }
      }
    }
    Regex("""MicroVideoOffset\s*=\s*"(\d+)"""").find(xmp)?.let { return it.groupValues[1].toLong() }
    Regex("""<GCamera:MicroVideoOffset>(\d+)<""").find(xmp)?.let { return it.groupValues[1].toLong() }
    return null
  }

  /** Same-length edits so the photo no longer claims a video (offsets in the file don't move). */
  internal fun unflag(xmp: String): String = xmp
    .replace(Regex("""(MotionPhoto|MicroVideo)(\s*=\s*)"1""""), "$1$2\"0\"")
    .replace(Regex("""<GCamera:(MotionPhoto|MicroVideo)>1<"""), "<GCamera:$1>0<")

  fun canWrite(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

  /**
   * Cuts the video off [f.path]: written next to it first, then put in its place, keeping the date.
   * Returns the bytes saved, or 0 on failure (the original is untouched then).
   */
  fun strip(context: Context, f: Found): Long {
    val src = File(f.path)
    val tmp = File(src.parentFile, ".${src.name}.storiq")
    return runCatching {
      val size = src.length()
      val len = videoLength(src) ?: return 0L
      val keep = size - len
      val modified = src.lastModified()
      RandomAccessFile(src, "r").use { raf ->
        tmp.outputStream().buffered().use { out ->
          val headLen = minOf(HEAD.toLong(), keep).toInt()
          val head = ByteArray(headLen)
          raf.readFully(head)
          val patched = unflag(String(head, Charsets.ISO_8859_1)).toByteArray(Charsets.ISO_8859_1)
          check(patched.size == head.size)
          out.write(patched)
          val buf = ByteArray(1 shl 16)
          var left = keep - headLen
          while (left > 0) {
            val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) break
            out.write(buf, 0, n); left -= n
          }
        }
      }
      check(tmp.length() == keep) { "short write" }
      tmp.setLastModified(modified)
      check(tmp.renameTo(src)) { "rename failed" }
      MediaScannerConnection.scanFile(context, arrayOf(src.absolutePath), arrayOf("image/jpeg"), null)
      len
    }.onFailure { Log.w(TAG, "Strip failed for ${src.name}: ${it.message}"); tmp.delete() }.getOrDefault(0L)
  }
}
