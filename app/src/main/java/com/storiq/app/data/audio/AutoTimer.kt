package com.storiq.app.data.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Times plain lyrics by itself, roughly: it listens for where the singing is and spreads the
 * lines over it. Singing sits in the middle of a stereo song and in the voice range, so it
 * measures the centre (left + right) between about 250 Hz and 3.5 kHz, minus what's only on the
 * sides (most instruments). Each line gets singing time in proportion to its length, then snaps
 * to the nearest start of singing after a pause. All on the phone, a few seconds a song.
 * Good enough to fix a few lines by hand, not perfect: long music breaks and loud centre
 * instruments (a flute solo) can fool it.
 */
object AutoTimer {
  private const val TAG = "StorIQAutoTime"
  /** One reading per 50 ms. */
  const val FRAME_MS = 50

  /** Start times (ms) for [lines], or null when the song can't be read or has no singing found. */
  fun time(context: Context, uri: Uri, lines: List<String>, progress: (Float) -> Unit = {}): List<Long>? {
    if (lines.isEmpty()) return emptyList()
    val voice = voiceLevels(context, uri, progress) ?: return null
    return place(voice, lines.map { weight(it) })
  }

  /** Start times from levels already measured (see [levels]). */
  fun timeFrom(voice: FloatArray, lines: List<String>, startMs: Long = 0L): List<Long>? {
    if (lines.isEmpty()) return emptyList()
    if (startMs <= 0L) return place(voice, lines.map { weight(it) })
    return fromStart(voice, lines.map { weight(it) }, startMs)
  }

  /**
   * Timing when the user marked where the singing starts: music before it is ignored (an intro
   * with a loud flute or humming isn't taken for words) and the first line starts exactly there.
   */
  internal fun fromStart(voice: FloatArray, weights: List<Float>, startMs: Long): List<Long>? {
    val startFrame = (startMs / FRAME_MS).toInt().coerceIn(0, voice.size)
    if (startFrame >= voice.size - 6) return null
    val after = voice.copyOfRange(startFrame, voice.size)
    // The first line begins at the mark: count it as singing even if it's soft.
    val peak = after.maxOrNull() ?: 0f
    for (i in 0 until minOf(10, after.size)) after[i] = maxOf(after[i], peak * 0.5f)
    val got = place(after, weights) ?: return null
    val shift = got.first()
    val out = got.map { it - shift + startMs }.toMutableList()
    out[0] = startMs
    for (i in 1 until out.size) out[i] = maxOf(out[i], out[i - 1] + 300)
    return out
  }

  /** How much singing there is every 50 ms, for drawing and for [timeFrom]. Null when the song can't be read. */
  fun levels(context: Context, uri: Uri, progress: (Float) -> Unit = {}): FloatArray? = voiceLevels(context, uri, progress)

  /** How much singing a line takes: its letters, at least a little for short calls like "Hey!". */
  internal fun weight(line: String): Float = max(4, line.count { it.isLetterOrDigit() }).toFloat()

  /** Singing stretches (start, end) in frames, from per-frame voice levels. */
  internal fun singing(voice: FloatArray): List<IntRange> {
    if (voice.isEmpty()) return emptyList()
    // Smooth over 300 ms so single syllables join up.
    val w = 3
    val smooth = FloatArray(voice.size) { i ->
      var s = 0f; var n = 0
      for (j in max(0, i - w)..min(voice.size - 1, i + w)) { s += voice[j]; n++ }
      s / n
    }
    val sorted = smooth.sorted()
    val low = sorted[(sorted.size * 0.20).toInt().coerceAtMost(sorted.size - 1)]
    val high = sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.size - 1)]
    if (high <= 0f || high - low < 1e-6f) return emptyList()
    val threshold = low + (high - low) * 0.30f
    val runs = ArrayList<IntRange>()
    var start = -1
    for (i in smooth.indices) {
      val on = smooth[i] > threshold
      if (on && start < 0) start = i
      if (!on && start >= 0) { runs.add(start until i); start = -1 }
    }
    if (start >= 0) runs.add(start until smooth.size)
    // Join gaps under 0.5 s (a breath), drop bits under 0.3 s (a drum hit).
    val joined = ArrayList<IntRange>()
    for (r in runs) {
      val last = joined.lastOrNull()
      if (last != null && r.first - last.last <= 10) joined[joined.size - 1] = last.first..r.last else joined.add(r)
    }
    return joined.filter { it.last - it.first >= 6 }
  }

  /** Line start times (ms): singing time shared out by [weights], each snapped to a nearby start of singing. */
  internal fun place(voice: FloatArray, weights: List<Float>): List<Long>? {
    val runs = singing(voice)
    if (runs.isEmpty()) return null
    val total = runs.sumOf { it.last - it.first + 1 }.toFloat()
    val sumW = weights.sum().coerceAtLeast(1f)
    // Singing time (frames) → song time (frames).
    fun songFrame(sung: Float): Int {
      var left = sung
      for (r in runs) {
        val len = r.last - r.first + 1
        if (left < len) return r.first + left.toInt()
        left -= len
      }
      return runs.last().last
    }
    val starts = runs.map { it.first }
    val out = ArrayList<Long>(weights.size)
    var cum = 0f
    var lastFrame = -1000
    var nextStart = 0
    for (wgt in weights) {
      var f = songFrame(total * cum / sumW)
      // Snap to the start of a singing stretch within 1.5 s, if one hasn't been taken already.
      while (nextStart < starts.size && starts[nextStart] <= lastFrame) nextStart++
      val near = (nextStart until starts.size).map { starts[it] }.takeWhile { it <= f + 30 }.minByOrNull { abs(it - f) }
      if (near != null && abs(near - f) <= 30) f = near
      f = max(f, lastFrame + 6) // at least 0.3 s after the line before
      out.add(f.toLong() * FRAME_MS)
      lastFrame = f
      cum += wgt
    }
    return out
  }

  /** Voice level per 50 ms frame: centre voice band minus side, never below 0. */
  private fun voiceLevels(context: Context, uri: Uri, progress: (Float) -> Unit): FloatArray? {
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    return runCatching {
      ex.setDataSource(context, uri, null)
      val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
      ex.selectTrack(track)
      val format = ex.getTrackFormat(track)
      val durUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
      val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      codec = c
      c.configure(format, null, null, 0)
      c.start()
      var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      val f = Filters(rate)
      val levels = FloatArrayList()
      var frameLen = rate * FRAME_MS / 1000
      var count = 0
      var mid = 0.0; var side = 0.0
      val info = MediaCodec.BufferInfo()
      var inputDone = false
      var outputDone = false
      var guard = 0
      while (!outputDone && guard++ < 2_000_000) {
        if (!inputDone) {
          val ii = c.dequeueInputBuffer(5_000)
          if (ii >= 0) {
            val buf = c.getInputBuffer(ii)!!
            val n = ex.readSampleData(buf, 0)
            if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
            else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
          }
        }
        val oi = c.dequeueOutputBuffer(info, 5_000)
        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          val of = c.outputFormat
          rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
          f.reset(rate); frameLen = rate * FRAME_MS / 1000
        } else if (oi >= 0) {
          val out = c.getOutputBuffer(oi)
          if (out != null && info.size > 0) {
            out.position(info.offset); out.limit(info.offset + info.size)
            val sb = out.order(ByteOrder.nativeOrder()).asShortBuffer()
            while (sb.remaining() >= channels) {
              val l = sb.get() / 32768f
              val r = if (channels >= 2) sb.get() / 32768f else l
              for (k in 2 until channels) sb.get()
              val m = f.band((l + r) * 0.5f)
              val s = f.sideBand((l - r) * 0.5f)
              mid += m * m; side += s * s
              if (++count >= frameLen) {
                levels.add(max(0.0, (mid - side * 1.5) / count).toFloat())
                count = 0; mid = 0.0; side = 0.0
              }
            }
            if (durUs > 0) progress((info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f))
          }
          c.releaseOutputBuffer(oi, false)
          if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
        }
      }
      levels.toArray().takeIf { it.size > 40 }
    }.onFailure { Log.w(TAG, "Couldn't read the song", it) }.getOrNull().also {
      runCatching { codec?.stop(); codec?.release() }
      ex.release()
    }
  }

  /** Simple one-pole high-pass (~250 Hz) then low-pass (~3.5 kHz), for the centre and the side. */
  private class Filters(rate: Int) {
    private var hpA = 0f; private var lpA = 0f
    private var mHpPrevIn = 0f; private var mHpPrevOut = 0f; private var mLp = 0f
    private var sHpPrevIn = 0f; private var sHpPrevOut = 0f; private var sLp = 0f
    init { reset(rate) }
    fun reset(rate: Int) {
      val dt = 1f / rate
      val rcHp = 1f / (2f * Math.PI.toFloat() * 250f); hpA = rcHp / (rcHp + dt)
      val rcLp = 1f / (2f * Math.PI.toFloat() * 3500f); lpA = dt / (rcLp + dt)
    }
    fun band(x: Float): Float {
      val hp = hpA * (mHpPrevOut + x - mHpPrevIn); mHpPrevIn = x; mHpPrevOut = hp
      mLp += lpA * (hp - mLp); return mLp
    }
    fun sideBand(x: Float): Float {
      val hp = hpA * (sHpPrevOut + x - sHpPrevIn); sHpPrevIn = x; sHpPrevOut = hp
      sLp += lpA * (hp - sLp); return sLp
    }
  }

  private class FloatArrayList {
    private var a = FloatArray(4096); private var n = 0
    fun add(v: Float) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
    fun toArray(): FloatArray = a.copyOf(n)
  }
}
