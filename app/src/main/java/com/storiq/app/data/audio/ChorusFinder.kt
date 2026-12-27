package com.storiq.app.data.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import com.storiq.app.data.FileItem
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Finds where a song's chorus starts, for the ringtone maker.
 * With synced lyrics: the most repeated line (the chorus usually repeats word for word).
 * Without: the loudest part that also comes back later in the song, from the sound alone.
 */
object ChorusFinder {
  private const val TAG = "StorIQChorus"
  private const val HOP_MS = 500

  /** Start of the chorus in ms, or null when nothing clear was found. Blocking (decodes the song): call off the main thread. */
  fun find(context: Context, file: FileItem, windowMs: Long = 30_000): Long? =
    fromLyrics(LyricsStore.load(context, file.id)?.let { LyricsReader.parse(it, "saved lyrics") }, file.durationMs)
      ?: fromSound(context, file, windowMs)

  internal fun fromLyrics(lyrics: Lyrics?, durationMs: Long): Long? {
    if (lyrics == null || !lyrics.synced) return null
    fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    val groups = lyrics.lines.filter { norm(it.text).length >= 8 }.groupBy { norm(it.text) }.filterValues { it.size >= 2 }
    if (groups.isEmpty()) return null
    // The most repeated line; ties go to the one heard first.
    val best = groups.values.sortedWith(compareByDescending<List<Lyrics.Line>> { it.size }.thenBy { it.first().timeMs }).first()
    // Skip a repeated opening hook: the first time it's sung after the first 15% of the song.
    val at = best.firstOrNull { it.timeMs >= durationMs * 0.15 } ?: best.first()
    return (at.timeMs - 1_000).coerceAtLeast(0)
  }

  private fun fromSound(context: Context, file: FileItem, windowMs: Long): Long? {
    val rms = loudness(context, file) ?: return null
    return bestWindow(rms, (windowMs / HOP_MS).toInt())?.let { it.toLong() * HOP_MS }
  }

  /**
   * The start (in hops) of the window that is both loud and repeated: each window's loudness shape
   * is compared with every window at least 20 s away; score = loudness rank + best match.
   */
  internal fun bestWindow(rms: FloatArray, w: Int): Int? {
    val n = rms.size
    if (w < 8 || n < w * 2) return null
    val gap = 40 // 20 s apart
    val sorted = rms.sorted()
    fun rank(v: Float) = sorted.binarySearch(v).let { if (it < 0) -it - 1 else it }.toFloat() / n
    val mean = FloatArray(n - w + 1)
    for (s in mean.indices) { var sum = 0f; for (i in 0 until w) sum += rms[s + i]; mean[s] = sum / w }
    fun corr(a: Int, b: Int): Float {
      var sa = 0f; var sb = 0f
      for (i in 0 until w) { sa += rms[a + i]; sb += rms[b + i] }
      val ma = sa / w; val mb = sb / w
      var num = 0f; var da = 0f; var db = 0f
      for (i in 0 until w) { val x = rms[a + i] - ma; val y = rms[b + i] - mb; num += x * y; da += x * x; db += y * y }
      return if (da <= 0f || db <= 0f) 0f else num / sqrt(da * db)
    }
    var best = -1; var bestScore = -1f
    // Step 1 s; the chorus rarely starts in the first 10% or the last window.
    for (s in (n / 10) until mean.size step 2) {
      var rep = 0f
      for (t in mean.indices step 2) if (abs(t - s) >= gap) rep = maxOf(rep, corr(s, t))
      val score = rank(mean[s]) * 0.5f + rep * 0.5f
      if (score > bestScore) { bestScore = score; best = s }
    }
    return best.takeIf { it >= 0 }
  }

  /** Loudness (RMS) of the song in half-second steps, decoded on the phone. */
  private fun loudness(context: Context, f: FileItem): FloatArray? {
    val uri = f.uri ?: return null
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    return runCatching {
      ex.setDataSource(context, uri, null)
      val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
      ex.selectTrack(track)
      val format = ex.getTrackFormat(track)
      var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      codec = c
      c.configure(format, null, null, 0)
      c.start()
      var float = false
      val out = ArrayList<Float>()
      var acc = 0.0; var count = 0
      val info = MediaCodec.BufferInfo()
      var inputDone = false
      while (true) {
        if (!inputDone) {
          val ii = c.dequeueInputBuffer(5_000)
          if (ii >= 0) {
            val n = ex.readSampleData(c.getInputBuffer(ii)!!, 0)
            if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
            else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
          }
        }
        val oi = c.dequeueOutputBuffer(info, 5_000)
        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          val of = c.outputFormat
          rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
          float = Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
        } else if (oi >= 0) {
          val buf = c.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
          val frameBytes = channels * (if (float) 4 else 2)
          val hop = rate * HOP_MS / 1000
          repeat(info.size / frameBytes) {
            var s = 0f
            repeat(channels) { s += if (float) buf.getFloat() else buf.getShort() / 32768f }
            s /= channels
            acc += s * s; count++
            if (count >= hop) { out += sqrt(acc / count).toFloat(); acc = 0.0; count = 0 }
          }
          c.releaseOutputBuffer(oi, false)
          if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
      }
      out.toFloatArray()
    }.onFailure { Log.d(TAG, "Couldn't read ${f.title}: ${it.message}") }.getOrNull().also {
      runCatching { codec?.stop() }; runCatching { codec?.release() }; ex.release()
    }
  }
}
