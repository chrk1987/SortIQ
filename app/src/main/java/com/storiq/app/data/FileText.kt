package com.storiq.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The words inside files, so All files can find "aadhaar", "electricity bill" or "invoice":
 * PDFs (their first pages, read on the phone), text files, and photos StorIQ already found text
 * in. Read once per file version and kept on the phone; nothing is sent anywhere.
 */
object FileText {
  private const val TAG = "StorIQFileText"
  private const val FILE = "file_text.json"
  private const val PAGES = 3
  private const val KEEP_CHARS = 3000

  private var cache: MutableMap<String, String>? = null
  private val lock = Any()

  private fun keyOf(e: AllFiles.Entry) = "${e.item.id}|${e.item.fileSizeBytes}|${e.item.dateMillis}"

  private fun loaded(context: Context): MutableMap<String, String> = synchronized(lock) {
    cache ?: runCatching {
      val o = JSONObject(File(context.filesDir, FILE).readText())
      o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
    }.getOrDefault(mutableMapOf()).also { cache = it }
  }

  private fun persist(context: Context) = synchronized(lock) {
    runCatching { File(context.filesDir, FILE).writeText(JSONObject(cache.orEmpty() as Map<*, *>).toString()) }
  }

  /** Files whose words can be read: PDFs, text files, and photos with text in them. */
  fun readable(e: AllFiles.Entry, photosWithText: Set<String>): Boolean = when {
    e.format == "PDF" -> true
    e.format in setOf("TXT", "CSV", "MD", "VCF", "ICS") && e.item.fileSizeBytes < 2_000_000 -> true
    e.type == AllFiles.Type.PHOTO -> e.item.uri?.toString() in photosWithText
    else -> false
  }

  /** Text already read for these files (lower case), by item id. Blocking. */
  fun known(context: Context, entries: List<AllFiles.Entry>): Map<String, String> {
    val c = loaded(context)
    return entries.mapNotNull { e -> c[keyOf(e)]?.let { e.item.id to it } }.toMap()
  }

  /** Reads the files not read yet; [onProgress] (done, total). Blocking: call off the main thread. */
  fun index(context: Context, entries: List<AllFiles.Entry>, onProgress: (Int, Int) -> Unit): Int {
    val c = loaded(context)
    val todo = entries.filter { keyOf(it) !in c }
    if (todo.isEmpty()) return 0
    val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
      todo.forEachIndexed { i, e ->
        if (Thread.currentThread().isInterrupted) return i
        val text = runCatching { read(context, e, ocr) }.onFailure { Log.d(TAG, "Couldn't read ${e.item.title}: ${it.message}") }.getOrNull()
        synchronized(lock) { c[keyOf(e)] = text.orEmpty().lowercase().replace(Regex("\\s+"), " ").take(KEEP_CHARS) }
        onProgress(i + 1, todo.size)
        if ((i + 1) % 25 == 0) persist(context)
      }
    } finally {
      ocr.close()
      persist(context)
    }
    return todo.size
  }

  private fun read(context: Context, e: AllFiles.Entry, ocr: com.google.mlkit.vision.text.TextRecognizer): String? {
    val uri = e.item.uri ?: return null
    return when {
      e.format == "PDF" -> context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
        PdfRenderer(fd).use { pdf ->
          (0 until minOf(PAGES, pdf.pageCount)).joinToString(" ") { p ->
            pdf.openPage(p).use { page ->
              val scale = 1400f / maxOf(page.width, page.height)
              val bmp = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
              bmp.eraseColor(Color.WHITE)
              page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
              try { recognise(ocr, bmp) } finally { bmp.recycle() }
            }
          }
        }
      }
      e.type == AllFiles.Type.PHOTO -> ImageAnalyzer.loadThumbnail(context.contentResolver, uri, 1280)?.let { b -> try { recognise(ocr, b) } finally { b.recycle() } }
      else -> context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText().take(KEEP_CHARS * 2) }
    }
  }

  private fun recognise(ocr: com.google.mlkit.vision.text.TextRecognizer, bmp: Bitmap): String =
    Tasks.await(ocr.process(InputImage.fromBitmap(bmp, 0)), 20, TimeUnit.SECONDS).text

  /** True when every word of [query] is in [text] (both lower case). */
  internal fun matches(text: String, query: String): Boolean =
    query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }.let { words -> words.isNotEmpty() && words.all { it in text } }
}
