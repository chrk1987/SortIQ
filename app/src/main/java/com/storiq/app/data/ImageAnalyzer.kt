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
    val highlights: Double,
    /** Spread of brightness, 3rd to 97th percentile (0..255): small = hazy, washed out. */
    val contrast: Double,
    /** Share of the picture covered by a finger at an edge or corner (0 = none). */
    val finger: Double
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
      VisualFeatures(dHash(bmp), sharpness(bmp), brightness(bmp), focus(bmp), highlights(bmp), contrast(bmp), finger(bmp))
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

  /** Brightness spread between the 3rd and 97th percentile, 0..255. */
  fun contrast(src: Bitmap): Double {
    val px = IntArray(src.width * src.height)
    src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
    if (px.isEmpty()) return 255.0
    val hist = IntArray(256)
    for (c in px) hist[luma(c)]++
    fun at(q: Double): Int {
      val target = (px.size * q).toLong()
      var run = 0L
      for (v in 0..255) { run += hist[v]; if (run > target) return v }
      return 255
    }
    return (at(0.97) - at(0.03)).toDouble()
  }

  /**
   * A finger over the lens: a smooth, skin-coloured (often dark, or glowing red against light)
   * patch that comes in from one edge or a corner, while the rest of the picture has detail.
   * Works on a 16×16 grid; returns the patch's share of the picture, or 0.
   */
  fun finger(src: Bitmap, grid: Int = 16): Double {
    val w = src.width; val h = src.height
    if (w < grid * 3 || h < grid * 3) return 0.0
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val gray = IntArray(w * h) { luma(px[it]) }
    val n = grid * grid
    val r = DoubleArray(n); val g = DoubleArray(n); val b = DoubleArray(n)
    val tex = DoubleArray(n); val lum = DoubleArray(n); val cnt = IntArray(n)
    for (y in 1 until h - 1) {
      val ty = (y * grid / h).coerceAtMost(grid - 1)
      for (x in 1 until w - 1) {
        val i = y * w + x
        val t = ty * grid + (x * grid / w).coerceAtMost(grid - 1)
        val c = px[i]
        r[t] += (c shr 16) and 0xFF; g[t] += (c shr 8) and 0xFF; b[t] += c and 0xFF
        lum[t] += gray[i]
        tex[t] += kotlin.math.abs(gray[i - w] + gray[i + w] + gray[i - 1] + gray[i + 1] - 4 * gray[i])
        cnt[t]++
      }
    }
    for (t in 0 until n) if (cnt[t] > 0) { r[t] /= cnt[t]; g[t] /= cnt[t]; b[t] /= cnt[t]; lum[t] /= cnt[t]; tex[t] /= cnt[t] }
    val medianLum = lum.sortedArray()[n / 2]
    val skin = BooleanArray(n) { t ->
      val mx = maxOf(r[t], g[t], b[t]); val mn = minOf(r[t], g[t], b[t])
      if (mx < 25) return@BooleanArray false
      val sat = (mx - mn) / mx
      val reddish = r[t] >= g[t] && g[t] >= b[t] * 0.75 && r[t] > b[t] * 1.15 // red, orange, brown hues
      val darker = lum[t] < medianLum * 0.85
      val glowing = r[t] > 140 && r[t] > g[t] * 1.3
      reddish && sat in 0.12..0.9 && tex[t] < 3.5 && (darker || glowing)
    }
    // The patch connected to the edges.
    val seen = BooleanArray(n)
    var best = 0; var bestCells: List<Int> = emptyList()
    for (start in 0 until n) {
      val sx = start % grid; val sy = start / grid
      if (!skin[start] || seen[start] || (sx != 0 && sy != 0 && sx != grid - 1 && sy != grid - 1)) continue
      val stack = ArrayDeque<Int>().apply { add(start) }
      val cells = mutableListOf<Int>()
      seen[start] = true
      while (stack.isNotEmpty()) {
        val t = stack.removeLast(); cells += t
        val x = t % grid; val y = t / grid
        for ((dx, dy) in listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
          val nx = x + dx; val ny = y + dy
          if (nx !in 0 until grid || ny !in 0 until grid) continue
          val k = ny * grid + nx
          if (skin[k] && !seen[k]) { seen[k] = true; stack.add(k) }
        }
      }
      if (cells.size > best) { best = cells.size; bestCells = cells }
    }
    val share = best.toDouble() / n
    if (share < 0.06 || share > 0.5) return 0.0
    // One edge or a corner only (not a frame all round), and detail in the rest of the picture.
    val edges = listOf(
      bestCells.any { it % grid == 0 }, bestCells.any { it % grid == grid - 1 },
      bestCells.any { it / grid == 0 }, bestCells.any { it / grid == grid - 1 }
    ).count { it }
    if (edges > 2) return 0.0
    val inside = bestCells.toHashSet()
    val patchTex = bestCells.sumOf { tex[it] } / bestCells.size
    val restTex = (0 until n).filter { it !in inside }.let { rest -> rest.sumOf { tex[it] } / rest.size.coerceAtLeast(1) }
    return if (restTex >= maxOf(4.0, patchTex * 2.5)) share else 0.0
  }

  /**
   * How many degrees a photo leans, from its straight edges (horizon, door frames, walls).
   * Edge directions near level or upright are collected (verticals folded onto horizontals);
   * a clear peak 2–12° off axis, with more lines there than on the axis itself, means the
   * camera was tilted. 0 when the lines are level or there aren't enough of them.
   */
  fun tilt(src: Bitmap): Double {
    val w = src.width; val h = src.height
    if (w < 32 || h < 32) return 0.0
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val g = IntArray(w * h) { luma(px[it]) }
    // Bins of 0.5° from -15° to +15°.
    val bins = DoubleArray(61)
    var total = 0.0
    for (y in 1 until h - 1) for (x in 1 until w - 1) {
      val i = y * w + x
      val gx = (g[i - w + 1] + 2 * g[i + 1] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - 1] - g[i + w - 1]).toDouble()
      val gy = (g[i + w - 1] + 2 * g[i + w] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - w] - g[i - w + 1]).toDouble()
      val mag = kotlin.math.hypot(gx, gy)
      if (mag < 120) continue
      // Direction of the edge line (perpendicular to the gradient), folded to -90..90.
      var a = Math.toDegrees(kotlin.math.atan2(gy, gx)) + 90.0
      while (a > 90) a -= 180.0
      while (a <= -90) a += 180.0
      // Verticals onto horizontals.
      if (a > 45) a -= 90.0 else if (a < -45) a += 90.0
      if (a < -15 || a > 15) continue
      bins[((a + 15) * 2).toInt().coerceIn(0, 60)] += mag
      total += mag
    }
    if (total < w * h * 6.0) return 0.0
    fun around(c: Int) = (c - 2..c + 2).sumOf { bins.getOrElse(it) { 0.0 } }
    val peak = (0..60).maxBy { around(it) }
    val angle = peak / 2.0 - 15
    if (kotlin.math.abs(angle) < 2 || kotlin.math.abs(angle) > 12) return 0.0
    val level = around(30)
    return if (around(peak) >= total * 0.22 && around(peak) >= level * 2) angle else 0.0
  }

  /**
   * Grain in a dark photo: Immerkaer's noise estimate on a full-resolution 512 px crop from the
   * middle (thumbnails would smooth the grain away), skipping edges so detail isn't counted.
   * -1 when it can't be read.
   */
  fun noise(resolver: ContentResolver, uri: Uri): Double = runCatching {
    val decoder = resolver.openInputStream(uri)?.use {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) android.graphics.BitmapRegionDecoder.newInstance(it)
      else @Suppress("DEPRECATION") android.graphics.BitmapRegionDecoder.newInstance(it, false)
    } ?: return -1.0
    val bmp = try {
      val side = minOf(512, decoder.width, decoder.height)
      val l = (decoder.width - side) / 2; val t = (decoder.height - side) / 2
      decoder.decodeRegion(android.graphics.Rect(l, t, l + side, t + side), null)
    } finally { decoder.recycle() } ?: return -1.0
    try { noiseSigma(bmp) } finally { bmp.recycle() }
  }.getOrDefault(-1.0)

  internal fun noiseSigma(src: Bitmap): Double {
    val w = src.width; val h = src.height
    if (w < 8 || h < 8) return -1.0
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val g = IntArray(w * h) { luma(px[it]) }
    var sum = 0.0; var n = 0
    for (y in 1 until h - 1) for (x in 1 until w - 1) {
      val i = y * w + x
      val gx = g[i + 1] - g[i - 1]; val gy = g[i + w] - g[i - w]
      if (kotlin.math.abs(gx) + kotlin.math.abs(gy) > 40) continue
      val m = g[i - w - 1] - 2 * g[i - w] + g[i - w + 1] - 2 * g[i - 1] + 4 * g[i] - 2 * g[i + 1] + g[i + w - 1] - 2 * g[i + w] + g[i + w + 1]
      sum += kotlin.math.abs(m); n++
    }
    if (n < w * h / 10) return -1.0
    return kotlin.math.sqrt(Math.PI / 2) * sum / (6.0 * n)
  }

  fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

  private fun luma(c: Int): Int {
    val r = (c shr 16) and 0xFF
    val g = (c shr 8) and 0xFF
    val b = c and 0xFF
    return (r * 299 + g * 587 + b * 114) / 1000
  }
}
