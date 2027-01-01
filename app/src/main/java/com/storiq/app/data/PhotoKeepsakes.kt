package com.storiq.app.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Keep what matters from photos you're about to delete:
 * - the words in screenshots, saved as a text note in Documents/StorIQ (All files and the Home
 *   search find the words later);
 * - a set of similar shots, joined into one collage picture in Pictures/StorIQ.
 * Everything runs on the phone.
 */
object PhotoKeepsakes {
  private fun stamp() = SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date())

  /** The note's text: one block per screenshot that had words, oldest first. */
  internal fun noteText(found: List<Pair<FileItem, String>>): String = buildString {
    val day = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault())
    found.sortedBy { it.first.dateMillis }.forEach { (f, text) ->
      append("— ").append(f.title)
      if (f.dateMillis > 0) append(" · ").append(day.format(Date(f.dateMillis)))
      append('\n').append(text.trim()).append("\n\n")
    }
  }.trimEnd() + "\n"

  /**
   * Reads the words in each screenshot and saves them in one note. Returns the note's location
   * (null if nothing had words) and the screenshots whose words were saved. Blocking.
   */
  fun saveWords(context: Context, shots: List<FileItem>, progress: (Int, Int) -> Unit = { _, _ -> }): Pair<Uri?, List<FileItem>> {
    val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    val found = ArrayList<Pair<FileItem, String>>()
    try {
      shots.forEachIndexed { i, f ->
        progress(i, shots.size)
        val uri = f.uri ?: return@forEachIndexed
        val bmp = ImageAnalyzer.loadThumbnail(context.contentResolver, uri, 2048) ?: return@forEachIndexed
        val text = try { runCatching { Tasks.await(ocr.process(InputImage.fromBitmap(bmp, 0)), 20, TimeUnit.SECONDS).text }.getOrDefault("") } finally { bmp.recycle() }
        if (text.isNotBlank()) found += f to text
      }
    } finally { ocr.close() }
    progress(shots.size, shots.size)
    if (found.isEmpty()) return null to emptyList()
    val uri = save(context, "Screenshot words ${stamp()}.txt", "text/plain", Environment.DIRECTORY_DOCUMENTS) { it.write(noteText(found).toByteArray()) }
    return uri to (if (uri == null) emptyList() else found.map { it.first })
  }

  /** Columns and rows for [n] photos (2 to 9). */
  internal fun grid(n: Int): Pair<Int, Int> = when {
    n <= 2 -> 2 to 1
    n <= 4 -> 2 to 2
    n <= 6 -> 3 to 2
    else -> 3 to 3
  }

  /** One collage of up to 9 photos (square tiles, white gaps). Blocking; null on failure. */
  fun collage(context: Context, photos: List<FileItem>): Uri? = runCatching {
    val list = photos.filter { it.isImage && it.uri != null }.sortedBy { it.dateMillis }.take(9)
    if (list.size < 2) return null
    val (cols, rows) = grid(list.size)
    val tile = 900; val gap = 12
    val out = Bitmap.createBitmap(cols * tile + (cols + 1) * gap, rows * tile + (rows + 1) * gap, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    c.drawColor(Color.WHITE)
    list.forEachIndexed { i, f ->
      val bmp = ImageAnalyzer.loadThumbnail(context.contentResolver, f.uri!!, 1400) ?: return@forEachIndexed
      val side = minOf(bmp.width, bmp.height)
      val src = Rect((bmp.width - side) / 2, (bmp.height - side) / 2, (bmp.width + side) / 2, (bmp.height + side) / 2)
      val x = gap + (i % cols) * (tile + gap); val y = gap + (i / cols) * (tile + gap)
      c.drawBitmap(bmp, src, Rect(x, y, x + tile, y + tile), null)
      bmp.recycle()
    }
    val uri = save(context, "Collage ${stamp()}.jpg", "image/jpeg", Environment.DIRECTORY_PICTURES) { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    out.recycle()
    uri
  }.getOrNull()

  private fun save(context: Context, name: String, mime: String, top: String, write: (java.io.OutputStream) -> Unit): Uri? {
    if (Build.VERSION.SDK_INT >= 29) {
      val collection = if (mime.startsWith("image/")) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri("external")
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "$top/StorIQ")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }
      val uri = context.contentResolver.insert(collection, values) ?: return null
      context.contentResolver.openOutputStream(uri)?.use(write) ?: return null
      context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
      return uri
    }
    @Suppress("DEPRECATION")
    val dir = File(Environment.getExternalStoragePublicDirectory(top), "StorIQ").apply { mkdirs() }
    val f = File(dir, name)
    f.outputStream().use(write)
    android.media.MediaScannerConnection.scanFile(context, arrayOf(f.absolutePath), arrayOf(mime), null)
    return Uri.fromFile(f)
  }
}
