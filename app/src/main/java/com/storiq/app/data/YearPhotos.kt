package com.storiq.app.data

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.util.Calendar

/**
 * Picks a year's best camera photos for a "My 2026 in photos" video: two from each month,
 * spread through the month, leaving out the ones StorIQ found blurry, dark, duplicated and the like.
 */
object YearPhotos {
  private val NOT_NICE = setOf(
    FileCategory.BLURRY, FileCategory.DARK_PHOTO, FileCategory.OVEREXPOSED, FileCategory.FINGER_PHOTO, FileCategory.HAZY_PHOTO,
    FileCategory.EYES_CLOSED, FileCategory.FLOOR_SHOT, FileCategory.SCREEN_PHOTO, FileCategory.DOCUMENT_PHOTO, FileCategory.GRAINY_PHOTO,
    FileCategory.LOW_RES, FileCategory.ID_PHOTO, FileCategory.RESIZED_COPY, FileCategory.EXPIRED_TICKET, FileCategory.TILTED_PHOTO
  )

  /** Photos StorIQ thinks aren't worth showing (by their address). */
  internal fun notNice(files: List<FileItem>): Set<String> =
    files.filter { it.category in NOT_NICE || ((it.category == FileCategory.DUPLICATE || it.category == FileCategory.SIMILAR) && !it.isOriginal) }
      .mapNotNull { it.uri?.toString() }.toSet()

  /** Camera photos with when they were taken. Blocking. */
  private fun cameraPhotos(context: Context): List<FileItem> {
    val out = ArrayList<FileItem>()
    val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val (where, args) = if (Build.VERSION.SDK_INT >= 29) "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?" to arrayOf("DCIM/Camera%")
    else @Suppress("DEPRECATION") "${MediaStore.Images.Media.DATA} LIKE ?" to arrayOf("%/DCIM/Camera/%")
    context.contentResolver.query(
      uri, arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.SIZE),
      where, args, null
    )?.use { c ->
      while (c.moveToNext()) {
        val taken = c.getLong(2).takeIf { it > 0 } ?: (c.getLong(3) * 1000)
        val u = ContentUris.withAppendedId(uri, c.getLong(0))
        out += FileItem(id = u.toString(), title = c.getString(1) ?: "", category = FileCategory.ALL_FILES, fileSize = "",
          fileSizeBytes = c.getLong(4), date = "", dateMillis = taken, uri = u, mimeType = "image/jpeg")
      }
    }
    return out
  }

  private fun yearOf(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.YEAR)
  private fun monthOf(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.MONTH)

  /** Years with at least 20 camera photos, newest first. Blocking. */
  fun years(context: Context): List<Int> = runCatching {
    cameraPhotos(context).groupingBy { yearOf(it.dateMillis) }.eachCount().filter { it.value >= 20 }.keys.sortedDescending()
  }.getOrDefault(emptyList())

  /** Up to [perMonth] photos per month, evenly spread through each month, in time order. */
  internal fun pick(photos: List<FileItem>, perMonth: Int = 2): List<FileItem> =
    photos.sortedBy { it.dateMillis }.groupBy { monthOf(it.dateMillis) }.toSortedMap().values.flatMap { month ->
      if (month.size <= perMonth) month
      else (0 until perMonth).map { month[((it + 0.5) * month.size / perMonth).toInt().coerceAtMost(month.size - 1)] }
    }

  /** The year's photos for the video. Blocking. */
  fun forYear(context: Context, year: Int, files: List<FileItem>): List<FileItem> {
    val skip = notNice(files)
    return pick(cameraPhotos(context).filter { yearOf(it.dateMillis) == year && it.uri.toString() !in skip })
  }
}
