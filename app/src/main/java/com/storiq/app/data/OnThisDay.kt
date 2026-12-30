package com.storiq.app.data

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import java.util.Calendar

/** Camera photos taken on today's date in earlier years: a little memory on the Home screen. */
object OnThisDay {
  data class Memory(val item: FileItem, val year: Int)

  /** Blocking. Newest year first, at most [max]. */
  @Suppress("DEPRECATION")
  fun load(context: Context, now: Long = System.currentTimeMillis(), max: Int = 30): List<Memory> = runCatching {
    val today = Calendar.getInstance().apply { timeInMillis = now }
    val month = today.get(Calendar.MONTH); val day = today.get(Calendar.DAY_OF_MONTH); val year = today.get(Calendar.YEAR)
    val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DISPLAY_NAME,
      MediaStore.Images.Media.SIZE, MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.DATA)
    val out = ArrayList<Memory>()
    val cal = Calendar.getInstance()
    context.contentResolver.query(uri, cols, "${MediaStore.Images.Media.DATE_TAKEN} > 0", null, "${MediaStore.Images.Media.DATE_TAKEN} DESC")?.use { c ->
      while (c.moveToNext()) {
        val path = c.getString(5).orEmpty()
        // The camera's own photos: not screenshots, downloads or what apps saved.
        if (!path.contains("/DCIM/", ignoreCase = true) || path.contains("/.") || path.contains("screenshot", true)) continue
        val taken = c.getLong(1)
        cal.timeInMillis = taken
        if (cal.get(Calendar.MONTH) != month || cal.get(Calendar.DAY_OF_MONTH) != day || cal.get(Calendar.YEAR) >= year) continue
        val size = c.getLong(3)
        out += Memory(FileItem(
          id = ContentUris.withAppendedId(uri, c.getLong(0)).toString(), title = c.getString(2).orEmpty(), category = FileCategory.ALL_FILES,
          fileSize = Formatters.size(size), fileSizeBytes = size, date = Formatters.date(taken), dateMillis = taken,
          uri = ContentUris.withAppendedId(uri, c.getLong(0)), mimeType = c.getString(4).orEmpty().ifBlank { "image/jpeg" }, origin = "Camera"
        ), cal.get(Calendar.YEAR))
        if (out.size >= max) break
      }
    }
    out
  }.getOrDefault(emptyList())
}
