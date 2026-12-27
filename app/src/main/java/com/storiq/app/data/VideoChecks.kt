package com.storiq.app.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import java.io.File

/**
 * Checks on videos from a few sampled frames, cached per file:
 *  - a fingerprint (picture hashes at 30% and 60%) to find the same video saved twice, such as a
 *    camera video and the copy WhatsApp re-encoded;
 *  - dark or blank seconds at the start and end (pocket, bag, lens covered) that could be trimmed;
 *  - sharpness of three frames, to find videos that are out of focus or shaken all the way through.
 */
object VideoChecks {
  private const val CACHE = "video_checks.json"
  private const val DARK = 20.0
  private const val DIM = 45.0

  /** [fp]: two frame hashes (null until fingerprinted); [cutStartMs]/[cutEndMs]: trimmable ms at each end (-1: not checked). */
  /** [sharp]: highest frame sharpness (Laplacian variance at 256 px), -1 when not checked. */
  data class Info(val stamp: String, val fp: LongArray?, val cutStartMs: Long, val cutEndMs: Long, val sharp: Double = -1.0)

  private var cache: JSONObject? = null

  @Synchronized private fun all(context: Context): JSONObject =
    cache ?: runCatching { JSONObject(File(context.filesDir, CACHE).readText()) }.getOrDefault(JSONObject()).also { cache = it }

  @Synchronized fun get(context: Context, key: String, stamp: String): Info? {
    val s = all(context).optString(key).takeIf { it.isNotEmpty() } ?: return null
    val p = s.split('|')
    if (p.size < 4 || p[0] != stamp) return null
    val fp = p[1].takeIf { it.isNotEmpty() }?.split(',')?.mapNotNull { it.toLongOrNull() }?.toLongArray()
    return Info(p[0], fp, p[2].toLongOrNull() ?: -1, p[3].toLongOrNull() ?: -1, p.getOrNull(4)?.toDoubleOrNull() ?: -1.0)
  }

  /** Stores [info]; a sharpness of -1 keeps the one already stored for the same file version. */
  @Synchronized fun put(context: Context, key: String, info: Info) {
    val sharp = if (info.sharp >= 0) info.sharp else get(context, key, info.stamp)?.sharp ?: -1.0
    all(context).put(key, "${info.stamp}|${info.fp?.joinToString(",").orEmpty()}|${info.cutStartMs}|${info.cutEndMs}|${"%.1f".format(java.util.Locale.US, sharp)}")
  }

  /** Writes the cache, keeping only [present] keys. */
  @Synchronized fun save(context: Context, present: Set<String>) {
    val o = all(context)
    o.keys().asSequence().filter { it !in present }.toList().forEach { o.remove(it) }
    runCatching { File(context.filesDir, CACHE).writeText(o.toString()) }
  }

  /** The trim found for a video by the last scan: (start, end) in ms to keep, or null. */
  fun keepRange(context: Context, key: String, durationMs: Long): Pair<Long, Long>? {
    val s = all(context).optString(key).split('|')
    if (s.size < 4) return null
    val a = s[2].toLongOrNull()?.coerceAtLeast(0) ?: 0; val b = s[3].toLongOrNull()?.coerceAtLeast(0) ?: 0
    if (a == 0L && b == 0L) return null
    return a to (durationMs - b)
  }

  private inline fun <T> withRetriever(context: Context, uri: Uri, block: (MediaMetadataRetriever) -> T): T? = runCatching {
    val r = MediaMetadataRetriever()
    try { r.setDataSource(context, uri); block(r) } finally { r.release() }
  }.getOrNull()

  private fun frame(r: MediaMetadataRetriever, ms: Long): Bitmap? =
    if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
    else r.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)

  /**
   * Highest sharpness among frames at 25%, 50% and 75%, scaled to 256 px. A video that is sharp
   * anywhere scores high; only one blurred all the way through scores low.
   */
  fun sharpness(context: Context, uri: Uri, durationMs: Long): Double? = withRetriever(context, uri) { r ->
    listOf(0.25, 0.5, 0.75).mapNotNull { f ->
      val b = if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime((durationMs * f).toLong() * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 256)
        else r.getFrameAtTime((durationMs * f).toLong() * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
          val s = 256f / maxOf(full.width, full.height)
          Bitmap.createScaledBitmap(full, (full.width * s).toInt().coerceAtLeast(3), (full.height * s).toInt().coerceAtLeast(3), true).also { if (it !== full) full.recycle() }
        }
      b?.let { try { ImageAnalyzer.sharpness(it) } finally { it.recycle() } }
    }.maxOrNull()
  }

  /** Picture hashes at 30% and 60% of the video. */
  fun fingerprint(context: Context, uri: Uri, durationMs: Long): LongArray? = withRetriever(context, uri) { r ->
    val out = listOf(0.3, 0.6).mapNotNull { f -> frame(r, (durationMs * f).toLong())?.let { b -> try { ImageAnalyzer.dHash(b) } finally { b.recycle() } } }
    if (out.size == 2) out.toLongArray() else null
  }

  fun sameVideo(a: LongArray, b: LongArray): Boolean =
    a.size == 2 && b.size == 2 && ImageAnalyzer.hamming(a[0], b[0]) <= 10 && ImageAnalyzer.hamming(a[1], b[1]) <= 10

  /**
   * Trimmable ms at the start and the end: frames 1, 3, 5, 8 and 12 s in (and the same from the end)
   * that are dark, or dim and unchanging. Only whole runs from the edge count.
   */
  fun edges(context: Context, uri: Uri, durationMs: Long): Pair<Long, Long>? = withRetriever(context, uri) { r ->
    val marks = listOf(1_000L, 3_000L, 5_000L, 8_000L, 12_000L).filter { it < durationMs / 3 }
    fun run(fromEnd: Boolean): Long {
      var cut = 0L
      var prevHash: Long? = null
      for ((i, m) in marks.withIndex()) {
        val t = if (fromEnd) durationMs - m else m
        val b = frame(r, t) ?: break
        val (light, hash) = try { ImageAnalyzer.brightness(b) to ImageAnalyzer.dHash(b) } finally { b.recycle() }
        val still = prevHash != null && ImageAnalyzer.hamming(prevHash, hash) <= 2
        val blank = light < DARK || (light < DIM && still)
        if (!blank) break
        cut = marks[i]
        prevHash = hash
      }
      return cut
    }
    val start = run(false)
    val end = run(true)
    start to end
  }
}
