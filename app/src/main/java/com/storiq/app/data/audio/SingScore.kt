package com.storiq.app.data.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A singing score: how closely your notes follow the original singer's, line by line.
 *
 * The original voice is estimated from the middle of the stereo mix (where singers sit), kept to
 * the voice's range. The pitch of both is found every 40 ms (YIN) and compared ignoring octaves, so
 * a man singing a woman's song an octave down still scores. The key you chose is allowed for.
 * Instruments in the middle of the mix make the guide rough, so this is a friendly estimate.
 */
object SingScore {
  private const val HOP_MS = 40
  private const val TARGET_RATE = 11_025

  /** Collects the guide (the song's centre, voice band, at about 11 kHz) while the music is decoded. */
  class GuideBuilder(rate: Int) {
    val factor = (rate / TARGET_RATE).coerceAtLeast(1)
    val rate = rate / factor
    private val hp = Biquad.highPass(rate, 150.0)
    private val lp = Biquad.lowPass(rate, 1_200.0)
    private var data = FloatArray(1 shl 18)
    private var size = 0
    private var phase = 0

    fun add(l: Float, r: Float) {
      val y = lp.process(hp.process((l + r) * 0.5f))
      if (++phase < factor) return
      phase = 0
      if (size == data.size) data = data.copyOf(data.size * 2)
      data[size++] = y
    }

    fun build() = Guide(rate, data.copyOf(size))
  }

  class Guide(val rate: Int, val samples: FloatArray)

  class LineScore(val text: String, val atMs: Long, val score: Int?, val sung: Boolean)

  class Result(
    /** 0..100. */
    val score: Int,
    /** Share of your sung notes in tune with the original, 0..100. */
    val inTune: Int,
    val linesSung: Int,
    val linesTotal: Int,
    val lines: List<LineScore>
  ) {
    val verdict get() = when {
      score >= 85 -> "Superb"
      score >= 70 -> "Very good"
      score >= 55 -> "Good"
      score >= 40 -> "Getting there"
      else -> "Keep practising"
    }
  }

  /**
   * Scores [take] against [guide] (which starts at the take's start). [lyricsOffsetMs] is the
   * lyrics timing nudge (a line is heard at its time minus it). Null if you were barely heard.
   */
  fun score(take: SingAlong.Take, guide: Guide, lyrics: Lyrics?, lyricsOffsetMs: Long): Result? {
    val guidePitch = track(guide.samples, guide.rate, gateByLevel = false)
    val voice = voiceSamples(take) ?: return null
    val voicePitch = track(voice.samples, voice.rate, gateByLevel = true)
    // Song time of voice frame 0, in ms.
    val voiceZeroMs = take.songAtAnchorMs - take.anchorFrame * 1000.0 / take.voiceRate
    val keyCents = take.keySemitones * 100f

    val n = guidePitch.size
    val credit = FloatArray(n) { Float.NaN } // per hop: NaN = not comparable
    val sang = BooleanArray(n)
    for (k in 0 until n) {
      val songMs = take.startMs + k * HOP_MS
      val vi = ((songMs - voiceZeroMs) / HOP_MS).roundToInt()
      val v = voicePitch.getOrNull(vi) ?: Float.NaN
      if (v.isNaN()) continue
      sang[k] = true
      val g = guidePitch[k]
      if (g.isNaN()) continue
      var d = (v - g - keyCents) % 1200f
      if (d > 600) d -= 1200 else if (d < -600) d += 1200
      credit[k] = (1f - (abs(d) - 50f) / 150f).coerceIn(0f, 1f)
    }
    val compared = credit.filter { !it.isNaN() }
    val sungHops = sang.count { it }
    if (sungHops < 25 || compared.size < 15) return null // about a second of singing
    val accuracy = compared.average().toFloat()

    // Line by line, for the lyric lines inside the take.
    val lines = mutableListOf<LineScore>()
    if (lyrics != null && lyrics.synced) {
      for ((i, line) in lyrics.lines.withIndex()) {
        if (line.text.isBlank()) continue
        val from = line.timeMs - lyricsOffsetMs
        val to = (lyrics.lines.getOrNull(i + 1)?.timeMs?.minus(lyricsOffsetMs)) ?: (from + 5_000)
        if (to <= take.startMs || from >= take.endMs) continue
        val k0 = ((from - take.startMs) / HOP_MS).toInt().coerceIn(0, n)
        val k1 = ((to - take.startMs) / HOP_MS).toInt().coerceIn(k0, n)
        var sum = 0f; var c = 0; var s = 0
        for (k in k0 until k1) {
          if (sang[k]) s++
          if (!credit[k].isNaN()) { sum += credit[k]; c++ }
        }
        val sung = s >= 5
        lines += LineScore(line.text, from, if (sung && c >= 5) display(sum / c) else null, sung)
      }
    }
    return Result(
      score = display(accuracy),
      inTune = (accuracy * 100).roundToInt(),
      linesSung = lines.count { it.sung },
      linesTotal = lines.size,
      lines = lines
    )
  }

  /** The guide is rough (instruments sit in the middle too): a 80% match already sounds right. */
  private fun display(accuracy: Float) = (accuracy / 0.8f * 100).roundToInt().coerceIn(0, 100)

  /** Your voice's notes for [VoiceTuner]: cents per hop (NaN = no note), and where hop k's centre is in the voice. */
  internal class VoiceTrack(val cents: FloatArray, val hopFrames: Double, val firstFrame: Double)

  internal fun voiceTrack(take: SingAlong.Take): VoiceTrack? {
    val v = voiceSamples(take) ?: return null
    val factor = take.voiceRate.toDouble() / v.rate
    val hop = v.rate * HOP_MS / 1000
    val w = v.rate * 30 / 1000
    return VoiceTrack(track(v.samples, v.rate, gateByLevel = true), hop * factor, w / 2.0 * factor)
  }

  private class Mono(val rate: Int, val samples: FloatArray)

  /** The recorded voice, filtered to the same band and rate as the guide. */
  private fun voiceSamples(take: SingAlong.Take): Mono? = runCatching {
    val bytes = take.voiceFile.readBytes()
    val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    val factor = (take.voiceRate / TARGET_RATE).coerceAtLeast(1)
    val hp = Biquad.highPass(take.voiceRate, 80.0)
    val lp = Biquad.lowPass(take.voiceRate, 1_200.0)
    val out = FloatArray(sb.remaining() / factor + 1)
    var size = 0; var phase = 0
    while (sb.hasRemaining()) {
      val y = lp.process(hp.process(sb.get() / 32768f))
      if (++phase < factor) continue
      phase = 0
      if (size < out.size) out[size++] = y
    }
    Mono(take.voiceRate / factor, out.copyOf(size))
  }.getOrNull()

  /** Pitch every [HOP_MS] in cents above 55 Hz, NaN where there's no clear note. */
  internal fun track(x: FloatArray, fs: Int, gateByLevel: Boolean): FloatArray {
    val hop = fs * HOP_MS / 1000
    val w = fs * 30 / 1000
    val minLag = fs / 1000 // 1000 Hz
    val maxLag = fs / 70 // 70 Hz
    val frames = ((x.size - w - maxLag) / hop + 1).coerceAtLeast(0)
    val out = FloatArray(frames) { Float.NaN }
    if (frames == 0) return out
    // Level gate for the voice: quiet frames are breaths and room noise.
    val rms = FloatArray(frames) { f ->
      var s = 0.0; val o = f * hop
      for (j in 0 until w) s += x[o + j] * x[o + j].toDouble()
      sqrt(s / w).toFloat()
    }
    val loud = rms.sortedArray()[(frames * 0.9).toInt().coerceAtMost(frames - 1)]
    val gate = if (gateByLevel) maxOf(0.004f, loud * 0.18f) else 0.002f
    val threshold = if (gateByLevel) 0.2f else 0.15f
    val d = FloatArray(maxLag + 2)
    for (f in 0 until frames) {
      if (rms[f] < gate) continue
      val o = f * hop
      for (tau in 1..maxLag + 1) {
        var s = 0f
        for (j in 0 until w) { val e = x[o + j] - x[o + j + tau]; s += e * e }
        d[tau] = s
      }
      // Cumulative mean normalised difference.
      var running = 0f
      d[0] = 1f
      for (tau in 1..maxLag + 1) { running += d[tau]; d[tau] = if (running > 0) d[tau] * tau / running else 1f }
      var best = -1
      var tau = minLag
      while (tau <= maxLag) {
        if (d[tau] < threshold) {
          while (tau + 1 <= maxLag && d[tau + 1] < d[tau]) tau++
          best = tau; break
        }
        tau++
      }
      if (best < 0) continue
      val a = d[best - 1]; val b = d[best]; val c = d[best + 1]
      val den = a - 2 * b + c
      val t = if (den != 0f) best + 0.5f * (a - c) / den else best.toFloat()
      val hz = fs / t
      out[f] = (1200 * ln(hz / 55.0) / ln(2.0)).toFloat()
    }
    // A lone frame between silences is usually a click, not a note.
    for (f in 1 until frames - 1) if (!out[f].isNaN() && out[f - 1].isNaN() && out[f + 1].isNaN()) out[f] = Float.NaN
    return out
  }

  /** Second-order filter (RBJ cookbook). */
  private class Biquad(private val b0: Float, private val b1: Float, private val b2: Float, private val a1: Float, private val a2: Float) {
    private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f
    fun process(x: Float): Float {
      val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
      x2 = x1; x1 = x; y2 = y1; y1 = y
      return y
    }

    companion object {
      private fun make(rate: Int, hz: Double, high: Boolean): Biquad {
        val w = 2 * Math.PI * hz / rate
        val cos = kotlin.math.cos(w); val alpha = kotlin.math.sin(w) / (2 * 0.707)
        val a0 = 1 + alpha
        val b0 = if (high) (1 + cos) / 2 else (1 - cos) / 2
        val b1 = if (high) -(1 + cos) else 1 - cos
        return Biquad((b0 / a0).toFloat(), (b1 / a0).toFloat(), (b0 / a0).toFloat(), (-2 * cos / a0).toFloat(), ((1 - alpha) / a0).toFloat())
      }
      fun highPass(rate: Int, hz: Double) = make(rate, hz, true)
      fun lowPass(rate: Int, hz: Double) = make(rate, hz, false)
    }
  }
}
