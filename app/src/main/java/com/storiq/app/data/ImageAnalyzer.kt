package com.storiq.app.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Size
import java.io.InputStream
import java.security.MessageDigest

/**
 * On-device image analysis. Nothing leaves the phone.
 *  - Content hash: exact duplicate detection (SHA-256; sampled for large files).
 *  - dHash: 64-bit perceptual difference hash for near-duplicate / burst detection.
 *  - Sharpness: variance of the Laplacian on a grayscale thumbnail (low = blurry).
 */
object ImageAnalyzer {

  private const val ANALYSIS_EDGE = 256
  private const val FULL_HASH_LIMIT = 16L * 1024 * 1024
  private const val SAMPLE_CHUNK = 1024 * 1024

  data class VisualFeatures(
    val dHash: Long,
    val sharpness: Double,
    val brightness: Double,
    /** Laplacian variance of the sharpest of 4×4 regions: the subject, if anything is in focus. */
    val focus: Double,
    /** Share of pixels brighter than mid-grey: street lights, candles, a lit face. */
    val highlights: Double
  )

  /** SHA-256 of the whole file, or of size + head/middle/tail samples for files over 16 MB. */
  fun contentHash(resolver: ContentResolver, uri: Uri, size: Long): String? = runCatching {
    val digest = MessageDigest.getInstance("SHA-256")
    if (size <= FULL_HASH_LIMIT) {
      resolver.openInputStream(uri)?.use { feed(digest, it, Long.MAX_VALUE) } ?: return null
    } else {
      digest.update(size.toString().toByteArray())
      resolver.openFileDescriptor(uri, "r")?.use { pfd ->
        java.io.FileInputStream(pfd.fileDescriptor).channel.use { ch ->
          val buf = java.nio.ByteBuffer.allocate(SAMPLE_CHUNK)
          for (offset in longArrayOf(0L, size / 2, (size - SAMPLE_CHUNK).coerceAtLeast(0L))) {
            buf.clear()
            ch.position(offset)
            ch.read(buf)
            buf.flip()
            digest.update(buf)
          }
        }
      } ?: return null
    }
    digest.digest().joinToString("") { "%02x".format(it) }
  }.getOrNull()

  fun fileHash(file: java.io.File): String? = runCatching {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { feed(digest, it, Long.MAX_VALUE) }
    digest.digest().joinToString("") { "%02x".format(it) }
  }.getOrNull()

  private fun feed(digest: MessageDigest, input: InputStream, limit: Long) {
    val buf = ByteArray(64 * 1024)
    var remaining = limit
    while (remaining > 0) {
      val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
      if (n <= 0) break
      digest.update(buf, 0, n)
      remaining -= n
    }
  }

  fun visualFeatures(resolver: ContentResolver, uri: Uri): VisualFeatures? {
    val bmp = loadThumbnail(resolver, uri) ?: return null
    return try {
      VisualFeatures(dHash(bmp), sharpness(bmp), brightness(bmp), focus(bmp), highlights(bmp))
    } finally {
      bmp.recycle()
    }
  }

  /** Thumbnail of an image, or a frame of a video (Android 10+), at roughly [edge] px. */
  fun loadThumbnail(resolver: ContentResolver, uri: Uri, edge: Int = ANALYSIS_EDGE): Bitmap? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      resolver.loadThumbnail(uri, Size(edge, edge), null)
    } else {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
      var sample = 1
      while (bounds.outWidth / (sample * 2) >= edge && bounds.outHeight / (sample * 2) >= edge) sample *= 2
      val opts = BitmapFactory.Options().apply { inSampleSize = sample }
      resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
  }.getOrNull()

  /** Difference hash: 9x8 grayscale, one bit per horizontal gradient sign. */
  fun dHash(src: Bitmap): Long {
    val small = Bitmap.createScaledBitmap(src, 9, 8, true)
    val px = IntArray(72)
    small.getPixels(px, 0, 9, 0, 0, 9, 8)
    if (small !== src) small.recycle()
    var hash = 0L
    var bit = 0
    for (y in 0 until 8) {
      for (x in 0 until 8) {
        if (luma(px[y * 9 + x]) > luma(px[y * 9 + x + 1])) hash = hash or (1L shl bit)
        bit++
      }
    }
    return hash
  }

  /** Variance of the 4-neighbour Laplacian over a grayscale image. */
  fun sharpness(src: Bitmap): Double {
    val w = src.width
    val h = src.height
    if (w < 3 || h < 3) return Double.MAX_VALUE
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val gray = IntArray(w * h) { luma(px[it]) }
    var sum = 0.0
    var sumSq = 0.0
    var n = 0
    for (y in 1 until h - 1) {
      for (x in 1 until w - 1) {
        val i = y * w + x
        val lap = (gray[i - w] + gray[i + w] + gray[i - 1] + gray[i + 1] - 4 * gray[i]).toDouble()
        sum += lap
        sumSq += lap * lap
        n++
      }
    }
    val mean = sum / n
    return sumSq / n - mean * mean
  }

  /** Highest Laplacian variance among a 4×4 grid of regions (edge pixels excluded). */
  fun focus(src: Bitmap, grid: Int = 4): Double {
    val w = src.width
    val h = src.height
    if (w < grid * 3 || h < grid * 3) return Double.MAX_VALUE
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val gray = IntArray(w * h) { luma(px[it]) }
    val sum = DoubleArray(grid * grid)
    val sumSq = DoubleArray(grid * grid)
    val n = IntArray(grid * grid)
    for (y in 1 until h - 1) {
      val ty = (y * grid / h).coerceAtMost(grid - 1)
      for (x in 1 until w - 1) {
        val i = y * w + x
        val lap = (gray[i - w] + gray[i + w] + gray[i - 1] + gray[i + 1] - 4 * gray[i]).toDouble()
        val t = ty * grid + (x * grid / w).coerceAtMost(grid - 1)
        sum[t] += lap
        sumSq[t] += lap * lap
        n[t]++
      }
    }
    var best = 0.0
    for (t in 0 until grid * grid) {
      if (n[t] == 0) continue
      val mean = sum[t] / n[t]
      best = maxOf(best, sumSq[t] / n[t] - mean * mean)
    }
    return best
  }

  /** Fraction of pixels with luma above 128. */
  fun highlights(src: Bitmap): Double {
    val px = IntArray(src.width * src.height)
    src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
    if (px.isEmpty()) return 0.0
    return px.count { luma(it) > 128 }.toDouble() / px.size
  }

  /** Mean luma 0..255. */
  fun brightness(src: Bitmap): Double {
    val w = src.width
    val h = src.height
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    var sum = 0L
    for (c in px) sum += luma(c)
    return if (px.isEmpty()) 255.0 else sum.toDouble() / px.size
  }

  fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

  private fun luma(c: Int): Int {
    val r = (c shr 16) and 0xFF
    val g = (c shr 8) and 0xFF
    val b = c and 0xFF
    return (r * 299 + g * 587 + b * 114) / 1000
  }
}
