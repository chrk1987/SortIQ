package com.storiq.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/**
 * Reads the words in a photo, screenshot or PDF on the phone (ML Kit), keeping the lines and
 * paragraphs, so they can be selected and copied. PDFs with real text and photos alike; up to 20
 * pages. Nothing leaves the phone.
 */
object TextReader {
  private const val MAX_PAGES = 20

  fun canRead(item: FileItem): Boolean = item.uri != null && (item.isImage || isPdf(item))

  private fun isPdf(item: FileItem) = item.mimeType == "application/pdf" || item.title.endsWith(".pdf", ignoreCase = true)

  /** The text, page by page for PDFs; empty when there are no words. Blocking. [progress] gets (page, pages). */
  fun read(context: Context, item: FileItem, progress: (Int, Int) -> Unit = { _, _ -> }): String {
    val uri = item.uri ?: return ""
    val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
      if (isPdf(item)) return pdf(context, uri, ocr, progress)
      val bmp = com.storiq.app.data.ImageAnalyzer.loadThumbnail(context.contentResolver, uri, 2400) ?: return ""
      return try { recognise(ocr, bmp) } finally { bmp.recycle() }
    } finally { ocr.close() }
  }

  private fun pdf(context: Context, uri: Uri, ocr: com.google.mlkit.vision.text.TextRecognizer, progress: (Int, Int) -> Unit): String =
    context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
      PdfRenderer(fd).use { pdf ->
        val n = minOf(MAX_PAGES, pdf.pageCount)
        (0 until n).mapNotNull { p ->
          progress(p + 1, n)
          pdf.openPage(p).use { page ->
            val scale = 2000f / maxOf(page.width, page.height)
            val bmp = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            try { recognise(ocr, bmp) } finally { bmp.recycle() }
          }.takeIf { it.isNotBlank() }?.let { if (n > 1) "— Page ${p + 1} —\n$it" else it }
        }.joinToString("\n\n")
      }
    }.orEmpty()

  /** Blocks of text as paragraphs, lines kept. */
  private fun recognise(ocr: com.google.mlkit.vision.text.TextRecognizer, bmp: Bitmap): String =
    Tasks.await(ocr.process(InputImage.fromBitmap(bmp, 0)), 30, TimeUnit.SECONDS)
      .textBlocks.joinToString("\n\n") { b -> b.lines.joinToString("\n") { it.text } }

  /** Phone numbers, emails and links found in [text], for quick copy. */
  internal fun findBits(text: String): List<String> {
    val phones = Regex("""(?<![\d])(?:\+?\d{1,3}[\s-]?)?\d{5}[\s-]?\d{5}(?![\d])""").findAll(text).map { it.value.trim() }
    val emails = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""").findAll(text).map { it.value }
    val links = Regex("""(?:https?://|www\.)\S+""").findAll(text).map { it.value.trimEnd('.', ',', ')') }
    return (phones + emails + links).distinct().take(12).toList()
  }
}
