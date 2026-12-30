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
    val turned = if (deg == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
    if (turned !== bmp) bmp.recycle()
    return scanLook(turned)
  }

  /** The photo as a scan: cut to the page and with a clean white background and dark text. */
  private fun scanLook(src: Bitmap): Bitmap = runCatching {
    val w = src.width; val h = src.height
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val (out, ow, oh) = scanPixels(px, w, h)
    Bitmap.createBitmap(out, ow, oh, Bitmap.Config.ARGB_8888).also { src.recycle() }
  }.getOrDefault(src)

  /**
   * The page found in a photo (the biggest light block: paper against a table or a hand), cut
   * out when it's clearly smaller than the photo; then the levels stretched so the paper turns
   * white and the ink dark. Colour stays (stamps, signatures). Pure, for tests.
   */
  internal fun scanPixels(px: IntArray, w: Int, h: Int): Triple<IntArray, Int, Int> {
    fun luma(c: Int) = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
    val l = IntArray(w * h) { luma(px[it]) }
    // Otsu's threshold between paper and background.
    val hist = IntArray(256); l.forEach { hist[it]++ }
    val total = l.size.toDouble()
    var sum = 0.0; for (i in 0..255) sum += i * hist[i].toDouble()
    var sumB = 0.0; var wB = 0.0; var best = 0.0; var t = 128
    for (i in 0..255) {
      wB += hist[i]; if (wB == 0.0) continue
      val wF = total - wB; if (wF == 0.0) break
      sumB += i * hist[i].toDouble()
      val mB = sumB / wB; val mF = (sum - sumB) / wF
      val between = wB * wF * (mB - mF) * (mB - mF)
      if (between > best) { best = between; t = i }
    }
    // Longest run of mostly-light rows, then of mostly-light columns inside it. Short dark gaps
    // (a heavy line of text, a ruled line) don't end the page.
    fun run(n: Int, light: (Int) -> Boolean): IntRange {
      val gap = maxOf(2, n / 25)
      var bs = 0; var bl = 0; var s = -1; var lastLight = -1
      for (i in 0..n) {
        val on = i < n && light(i)
        if (on) { if (s < 0) s = i; lastLight = i }
        else if (s >= 0 && (i == n || i - lastLight > gap)) {
          val len = lastLight - s + 1
          if (len > bl) { bl = len; bs = s }
          s = -1
        }
      }
      return if (bl == 0) 0 until n else bs until bs + bl
    }
    val rows = run(h) { y -> var c = 0; for (x in 0 until w) if (l[y * w + x] > t) c++; c > w * 0.5 }
    val cols = run(w) { x -> var c = 0; for (y in rows) if (l[y * w + x] > t) c++; c > rows.count() * 0.5 }
    val area = rows.count().toDouble() * cols.count() / (w.toDouble() * h)
    val crop = area in 0.35..0.95
    val x0 = if (crop) cols.first else 0; val y0 = if (crop) rows.first else 0
    val cw = if (crop) cols.count() else w; val ch = if (crop) rows.count() else h
    // Levels from the page itself: 2% darkest → black, paper (the 90% point) → white.
    val ph = IntArray(256)
    for (y in y0 until y0 + ch) for (x in x0 until x0 + cw) ph[l[y * w + x]]++
    fun at(q: Double): Int { var acc = 0; val target = (cw.toLong() * ch * q).toLong(); for (i in 0..255) { acc += ph[i]; if (acc >= target) return i }; return 255 }
    // A nearly blank page has almost no ink: keep black well below the paper so it isn't darkened.
    val hi = at(0.90).coerceAtLeast(80)
    val lo = at(0.02).coerceAtMost(hi - 80).coerceAtLeast(0)
    val out = IntArray(cw * ch)
    fun lv(v: Int) = ((v - lo) * 255 / (hi - lo)).coerceIn(0, 255)
    for (y in 0 until ch) for (x in 0 until cw) {
      val c = px[(y + y0) * w + x + x0]
      out[y * cw + x] = (0xFF shl 24) or (lv((c shr 16) and 0xFF) shl 16) or (lv((c shr 8) and 0xFF) shl 8) or lv(c and 0xFF)
    }
    return Triple(out, cw, ch)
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
