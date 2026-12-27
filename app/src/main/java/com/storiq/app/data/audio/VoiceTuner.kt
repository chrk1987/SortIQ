package com.storiq.app.data.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Light pitch correction for a sung take: each note is nudged part of the way to the nearest
 * semitone, so slightly flat or sharp singing sounds steadier without the robotic effect.
 *
 * Notes come from [SingScore.voiceTrack]; the shift is a two-tap delay-line pitch shifter
 * (crossfaded, 40 ms window), which is clean for the small changes used here.
 */
object VoiceTuner {
  /** How far each note moves towards the semitone (1 = all the way). */
  private const val STRENGTH = 0.65f

  internal fun tune(voice: ShortArray, rate: Int, track: SingScore.VoiceTrack): ShortArray {
    val hops = track.cents.size
    if (hops == 0 || voice.isEmpty()) return voice
    // Correction per hop (cents), smoothed forwards and backwards so it glides.
    val corr = FloatArray(hops) { k ->
      val c = track.cents[k]
      if (c.isNaN()) 0f else ((c / 100f).roundToInt() * 100f - c) * STRENGTH
    }
    for (k in 1 until hops) corr[k] = corr[k - 1] * 0.4f + corr[k] * 0.6f
    for (k in hops - 2 downTo 0) corr[k] = corr[k + 1] * 0.4f + corr[k] * 0.6f
    val voiced = BooleanArray(hops) { !track.cents[it].isNaN() }

    val n = (rate * 0.04).toInt().coerceAtLeast(64)
    val size = n * 2
    val buf = FloatArray(size)
    var w = 0
    var p = 0.0
    val delay = n / 2
    val out = ShortArray(voice.size)

    fun read(d: Double): Float {
      var pos = w - d
      while (pos < 0) pos += size
      val i0 = pos.toInt() % size
      val i1 = (i0 + 1) % size
      val t = (pos - pos.toInt()).toFloat()
      return buf[i0] * (1 - t) + buf[i1] * t
    }

    for (i in voice.indices) {
      buf[w] = voice[i] / 32768f
      val h = (i - track.firstFrame) / track.hopFrames
      val k0 = h.toInt().coerceIn(0, hops - 1)
      val k1 = (k0 + 1).coerceAtMost(hops - 1)
      val ft = (h - h.toInt()).toFloat().coerceIn(0f, 1f)
      val c = if (h < 0) 0f else corr[k0] * (1 - ft) + corr[k1] * ft
      if (voiced[k0]) {
        val ratio = 2.0.pow(c / 1200.0)
        p += (1 - ratio) / n
      } else {
        // Between notes, settle on one tap (no comb filtering while nothing is corrected).
        val target = if (p < 0.25 || p >= 0.75) (if (p >= 0.75) 1.0 else 0.0) else 0.5
        p += (target - p).coerceIn(-0.002, 0.002)
      }
      p -= kotlin.math.floor(p)
      val q = (p + 0.5) % 1.0
      val g1 = (0.5 - 0.5 * cos(2 * PI * p)).toFloat()
      val y = g1 * read(p * n) + (1 - g1) * read(q * n)
      val o = i - delay
      if (o >= 0) out[o] = (y * 32767).toInt().coerceIn(-32768, 32767).toShort()
      w = (w + 1) % size
    }
    return out
  }
}
