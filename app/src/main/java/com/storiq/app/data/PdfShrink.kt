package com.storiq.app.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/**
 * A smaller copy of a big PDF (scans, WhatsApp documents): every page is redrawn as a JPEG picture
 * sharp enough to read on a phone, then written as a new PDF in Documents/StorIQ. The original
 * stays; you delete it yourself once the copy looks right. Text in the copy can't be selected.
 */
object PdfShrink {
  /** Pixels on a page's longest side (about 150 dpi for A4). */
  private const val MAX_SIDE = 1754
  private const val QUALITY = 70
  /** Not worth keeping a copy that saves less than this share. */
  private const val MIN_SAVING = 0.2

  data class Result(val uri: Uri?, val pages: Int, val before: Long, val after: Long) {
    val saved get() = before - after
  }

  /** Blocking. [progress] gets (page, pages). Null when the PDF can't be read (locked or damaged). */
  fun shrink(context: Context, file: FileItem, progress: (Int, Int) -> Unit = { _, _ -> }): Result? = runCatching {
    val uri = file.uri ?: return null
    val pages = ArrayList<Page>()
    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
      PdfRenderer(pfd).use { r ->
        for (i in 0 until r.pageCount) {
          progress(i, r.pageCount)
          r.openPage(i).use { p ->
            val scale = minOf(MAX_SIDE.toFloat() / maxOf(p.width, p.height), 150f / 72f)
            val w = (p.width * scale).toInt().coerceAtLeast(1); val h = (p.height * scale).toInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val jpg = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
            bmp.recycle()
            pages += Page(p.width, p.height, w, h, jpg)
          }
        }
      }
    } ?: return null
    val before = file.fileSizeBytes
    val bytes = ByteArrayOutputStream().also { writePdf(pages, it) }.toByteArray()
    progress(pages.size, pages.size)
    if (pages.isEmpty() || bytes.size > before * (1 - MIN_SAVING)) return Result(null, pages.size, before, bytes.size.toLong())
    val name = file.title.substringBeforeLast('.').ifBlank { "Document" } + " (smaller).pdf"
    Result(save(context, name, bytes), pages.size, before, bytes.size.toLong())
  }.getOrNull()

  internal class Page(val widthPt: Int, val heightPt: Int, val px: Int, val py: Int, val jpeg: ByteArray)

  /** A plain PDF: one JPEG image (DCTDecode) per page, filling the page. */
  internal fun writePdf(pages: List<Page>, out: OutputStream) {
    var pos = 0L
    val offsets = ArrayList<Long>()
    fun w(b: ByteArray) { out.write(b); pos += b.size }
    fun w(s: String) = w(s.toByteArray(Charsets.ISO_8859_1))
    fun obj(body: () -> Unit) { offsets += pos; w("${offsets.size} 0 obj\n"); body(); w("\nendobj\n") }
    w("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n")
    // 1 catalog, 2 pages; then per page: page, content, image.
    val kids = pages.indices.joinToString(" ") { "${3 + it * 3} 0 R" }
    obj { w("<< /Type /Catalog /Pages 2 0 R >>") }
    obj { w("<< /Type /Pages /Kids [$kids] /Count ${pages.size} >>") }
    pages.forEachIndexed { i, p ->
      val page = 3 + i * 3
      obj { w("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${p.widthPt} ${p.heightPt}] /Resources << /XObject << /Im0 ${page + 2} 0 R >> >> /Contents ${page + 1} 0 R >>") }
      val draw = "q ${p.widthPt} 0 0 ${p.heightPt} 0 0 cm /Im0 Do Q"
      obj { w("<< /Length ${draw.length} >>\nstream\n$draw\nendstream") }
      obj {
        w("<< /Type /XObject /Subtype /Image /Width ${p.px} /Height ${p.py} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${p.jpeg.size} >>\nstream\n")
        w(p.jpeg); w("\nendstream")
      }
    }
    val xref = pos
    w("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
    offsets.forEach { w("%010d 00000 n \n".format(it)) }
    w("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    out.flush()
  }

  private fun save(context: Context, name: String, bytes: ByteArray): Uri? {
    if (Build.VERSION.SDK_INT >= 29) {
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/StorIQ")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }
      val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values) ?: return null
      context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
      context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
      return uri
    }
    @Suppress("DEPRECATION")
    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "StorIQ").apply { mkdirs() }
    val f = File(dir, name).apply { writeBytes(bytes) }
    android.media.MediaScannerConnection.scanFile(context, arrayOf(f.absolutePath), arrayOf("application/pdf"), null)
    return Uri.fromFile(f)
  }
}
