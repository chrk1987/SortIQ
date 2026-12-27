package com.storiq.app.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File

/**
 * Photos of documents (bills, IDs, notes) into one PDF, one page per photo, saved to
 * Documents/StorIQ. The photos are left alone; you free them afterwards if the PDF looks right.
 */
object DocumentPdf {
  private const val TAG = "StorIQPdf"
  /** A4 in PDF points. */
  private const val PAGE_W = 595
  private const val PAGE_H = 842
  private const val MARGIN = 18f
  /** Pixels on the longest side: sharp enough to read, small enough to share. */
  private const val MAX_EDGE = 1800

  /** The PDF's location and how many pages it has, or null on failure. Blocking. */
  fun make(context: Context, photos: List<FileItem>, name: String): Pair<Uri, Int>? = runCatching {
    val doc = PdfDocument()
    var pages = 0
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    try {
      photos.sortedBy { it.dateMillis }.forEach { item ->
        val bmp = load(context, item.uri ?: return@forEach) ?: return@forEach
        // Landscape photos get a landscape page.
        val landscape = bmp.width > bmp.height
        val pw = if (landscape) PAGE_H else PAGE_W; val ph = if (landscape) PAGE_W else PAGE_H
        val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, ++pages).create())
        val c = page.canvas
        c.drawColor(Color.WHITE)
        val scale = minOf((pw - 2 * MARGIN) / bmp.width, (ph - 2 * MARGIN) / bmp.height)
        val w = bmp.width * scale; val h = bmp.height * scale
        c.drawBitmap(bmp, null, RectF((pw - w) / 2, (ph - h) / 2, (pw + w) / 2, (ph + h) / 2), paint)
        doc.finishPage(page)
        bmp.recycle()
      }
      if (pages == 0) return null
      val tmp = File(context.cacheDir, "doc_${System.nanoTime()}.pdf")
      tmp.outputStream().use { doc.writeTo(it) }
      val uri = save(context, tmp, name)
      tmp.delete()
      uri?.let { it to pages }
    } finally {
      doc.close()
    }
  }.onFailure { Log.w(TAG, "PDF failed", it) }.getOrNull()

  private fun load(context: Context, uri: Uri): Bitmap? {
    val r = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE) sample *= 2
    val bmp = r.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
    val deg = r.openInputStream(uri)?.use { s ->
      when (runCatching { ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrDefault(1)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90; ExifInterface.ORIENTATION_ROTATE_180 -> 180; ExifInterface.ORIENTATION_ROTATE_270 -> 270; else -> 0
      }
    } ?: 0
    if (deg == 0) return bmp
    val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
    if (out !== bmp) bmp.recycle()
    return out
  }

  @Suppress("DEPRECATION")
  private fun save(context: Context, tmp: File, name: String): Uri? {
    val file = name.replace(Regex("""[\\/:*?"<>|]"""), "_") + ".pdf"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, file)
        put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/StorIQ")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }
      val uri = context.contentResolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return null
      context.contentResolver.openOutputStream(uri)?.use { out -> tmp.inputStream().use { it.copyTo(out) } }
      context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
      return uri
    }
    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "StorIQ").apply { mkdirs() }
    val dest = File(dir, file)
    tmp.copyTo(dest, overwrite = true)
    android.media.MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("application/pdf"), null)
    return Uri.fromFile(dest)
  }
}
