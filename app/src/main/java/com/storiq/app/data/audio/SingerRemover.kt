package com.storiq.app.data.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Cleaner singer removal for the saved sing-along (offline). Instead of subtracting one channel
 * from the other (which leaves the music thin and mono), it looks at each frequency separately and
 * turns down only what sits exactly in the middle at the same strength and timing in both channels,
 * which is where the singer is. Instruments panned to the sides keep their stereo, and the bass
 * stays whole.
 *
 * Streaming: [push] a stereo frame, and finished frames come out in order through the callback
 * (delayed by the window); [finish] sends the rest. The output has as many frames as went in.
 */
class SingerRemover(rate: Int) {
  private val n = 2048
  private val hop = n / 4
  private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }
  private val inL = FloatArray(n)
  private val inR = FloatArray(n)
  private var filled = n - hop // starts as if zeros were already in
  private val accL = FloatArray(n)
  private val accR = FloatArray(n)
  private val re = FloatArray(n)
  private val im = FloatArray(n)
  private val gain = FloatArray(n / 2 + 1)
  private var pushed = 0L
  private var emitted = 0L
  private var skip = (n - hop).toLong()
  private val lowBin = (150.0 * n / rate).toInt().coerceAtLeast(1)
  private val highBin = (9_000.0 * n / rate).toInt().coerceAtMost(n / 2)
  private val fft = Fft(n)
  // Hann analysis × Hann synthesis at 75% overlap adds up to 1.5.
  private val norm = 1f / 1.5f

  fun push(l: Float, r: Float, out: (Float, Float) -> Unit) {
    inL[filled] = l; inR[filled] = r
    filled++; pushed++
    if (filled == n) frame(out)
  }

  fun finish(out: (Float, Float) -> Unit) {
    // Silence after the end, not counted, until every real frame is out.
    while (emitted < pushed) {
      inL[filled] = 0f; inR[filled] = 0f
      if (++filled == n) frame(out)
    }
  }

  private fun frame(out: (Float, Float) -> Unit) {
    for (i in 0 until n) { re[i] = inL[i] * window[i]; im[i] = inR[i] * window[i] }
    fft.transform(re, im, inverse = false)
    // Z = FFT(L + iR): L_k = (Z_k + conj Z_-k) / 2, R_k = (Z_k - conj Z_-k) / 2i.
    for (k in 0..n / 2) {
      if (k < lowBin || k > highBin) { gain[k] = 1f; continue }
      val j = (n - k) % n
      val lr = (re[k] + re[j]) * 0.5f; val li = (im[k] - im[j]) * 0.5f
      val rr = (im[k] + im[j]) * 0.5f; val ri = (re[j] - re[k]) * 0.5f
      val pl = lr * lr + li * li; val pr = rr * rr + ri * ri
      val sum = pl + pr
      if (sum < 1e-12f) { gain[k] = 1f; continue }
      // 1 when both channels match in strength and timing (the middle), less elsewhere.
      val same = ((2 * (lr * rr + li * ri)) / sum).coerceIn(0f, 1f)
      var m = same * same; m *= m; m *= m // ^8: only what is really in the middle
      gain[k] = (1f - m).coerceAtLeast(0.06f)
    }
    // Smooth across neighbouring frequencies so it doesn't warble.
    var prev = gain[0]
    for (k in 1 until n / 2) { val g = gain[k]; gain[k] = (prev + 2 * g + gain[k + 1]) / 4f; prev = g }
    for (k in 0 until n) {
      val g = gain[if (k <= n / 2) k else n - k]
      re[k] *= g; im[k] *= g
    }
    fft.transform(re, im, inverse = true)
    for (i in 0 until n) { accL[i] += re[i] * window[i] * norm; accR[i] += im[i] * window[i] * norm }
    for (i in 0 until hop) {
      if (skip > 0) { skip--; continue }
      if (emitted < pushed) { out(accL[i], accR[i]); emitted++ }
    }
    System.arraycopy(accL, hop, accL, 0, n - hop); java.util.Arrays.fill(accL, n - hop, n, 0f)
    System.arraycopy(accR, hop, accR, 0, n - hop); java.util.Arrays.fill(accR, n - hop, n, 0f)
    System.arraycopy(inL, hop, inL, 0, n - hop)
    System.arraycopy(inR, hop, inR, 0, n - hop)
    filled = n - hop
  }

  /** In-place radix-2 complex FFT. */
  private class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private val rev = IntArray(n).also { r ->
      val bits = Integer.numberOfTrailingZeros(n)
      for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
      for (i in 0 until n) {
        val j = rev[i]
        if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
      }
      var size = 2
      while (size <= n) {
        val half = size / 2
        val step = n / size
        var start = 0
        while (start < n) {
          var k = 0
          for (i in start until start + half) {
            val c = cosT[k]; val s = if (inverse) sinT[k] else -sinT[k]
            val j = i + half
            val tr = re[j] * c - im[j] * s
            val ti = re[j] * s + im[j] * c
            re[j] = re[i] - tr; im[j] = im[i] - ti
            re[i] += tr; im[i] += ti
            k += step
          }
          start += size
        }
        size *= 2
      }
      if (inverse) { val f = 1f / n; for (i in 0 until n) { re[i] *= f; im[i] *= f } }
    }
  }
}
