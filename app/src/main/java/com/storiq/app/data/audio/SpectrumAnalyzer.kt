package com.storiq.app.data.audio

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One analysed slice of audio for the LED visualiser. Values are 0..1; [rmsDb] is the level in dBFS. */
class Spectrum(
  val bands: FloatArray, val left: Float, val right: Float, val kind: SoundKind, val rmsDb: Float = -100f,
  /** The sound wave itself (mono, -1..1), [WAVE] points across ~12 ms: for the oscilloscope. */
  val wave: FloatArray = FloatArray(WAVE)
) {
  companion object {
    const val BANDS = 16
    const val WAVE = 128
    val EMPTY = Spectrum(FloatArray(BANDS), 0f, 0f, SoundKind.QUIET)
  }
}

/** Rough sound type, from where the energy sits in the spectrum (smoothed over ~1 s). */
enum class SoundKind(val label: String) { QUIET("Quiet"), MUSIC("Music"), VOICE("Voice") }

/**
 * Reads the decoded PCM a StorIQ player is about to play (no microphone needed) and turns every
 * [HOP] samples into 16 log-spaced LED bands, left/right levels, loudness and a voice-or-music guess.
 *
 * The player decodes audio ahead of the speaker (often 0.3–0.7 s, in bursts), so each frame carries
 * its media time ([Listener.onFrame] `audioUs`, counted from the last flush). The listener shows a
 * frame only once the player's position reaches it; that keeps the LEDs in step with what you hear.
 */
@UnstableApi
class SpectrumAnalyzer(private val listener: Listener) : TeeAudioProcessor.AudioBufferSink {
  interface Listener {
    /** On the playback thread. [gen] changes on each flush; [frameSec] is the audio length of one hop. */
    fun onFrame(spectrum: Spectrum, gen: Int, audioUs: Long, frameSec: Float)
    fun onFlush(gen: Int) {}
  }

  private var sampleRate = 44_100
  private var channels = 2
  private var encoding = C.ENCODING_PCM_16BIT
  private val history = FloatArray(N)
  private var writeIdx = 0
  private val re = FloatArray(N)
  private val im = FloatArray(N)
  private val hann = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / (N - 1))).toFloat() }
  private var hopCount = 0
  private var hopL = 0.0
  private var hopR = 0.0
  private var samples = 0L
  private var gen = 0
  private var voiceScore = 0f
  private var level = 0f

  override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
    sampleRate = sampleRateHz
    channels = channelCount
    this.encoding = encoding
    samples = 0L
    hopCount = 0; hopL = 0.0; hopR = 0.0
    history.fill(0f)
    gen++
    listener.onFlush(gen)
  }

  override fun handleBuffer(buffer: ByteBuffer) {
    if (channels <= 0 || sampleRate <= 0) return
    val bytesPerSample = when (encoding) {
      C.ENCODING_PCM_16BIT -> 2
      C.ENCODING_PCM_FLOAT -> 4
      else -> return
    }
    val b = buffer.duplicate().order(ByteOrder.nativeOrder())
    val frameBytes = bytesPerSample * channels
    var pos = b.position()
    val end = b.limit()
    while (pos + frameBytes <= end) {
      val l = if (bytesPerSample == 2) b.getShort(pos) / 32768f else b.getFloat(pos)
      val r = if (channels > 1) {
        if (bytesPerSample == 2) b.getShort(pos + 2) / 32768f else b.getFloat(pos + 4)
      } else l
      history[writeIdx] = (l + r) * 0.5f
      writeIdx = (writeIdx + 1) and (N - 1)
      hopL += l * l
      hopR += r * r
      samples++
      if (++hopCount == HOP) analyze()
      pos += frameBytes
    }
  }

  private fun analyze() {
    // The middle half of the window, before it is windowed for the FFT.
    val step = (N / 2) / Spectrum.WAVE
    val wave = FloatArray(Spectrum.WAVE) { j -> history[(writeIdx + N / 4 + j * step) and (N - 1)] }
    for (i in 0 until N) {
      re[i] = history[(writeIdx + i) and (N - 1)] * hann[i]
      im[i] = 0f
    }
    fft(re, im)

    // Power per bin, plus the energy split used for the voice / music guess.
    val binHz = sampleRate.toFloat() / N
    var total = 0.0; var low = 0.0; var voice = 0.0; var high = 0.0
    for (k in 1 until N / 2) {
      val p = (re[k] * re[k] + im[k] * im[k]).toDouble()
      val f = k * binHz
      total += p
      when {
        f < 250f -> low += p
        f in 300f..3400f -> voice += p
        f > 5000f -> high += p
      }
    }

    val maxHz = minOf(16_000f, sampleRate / 2f)
    val bands = FloatArray(Spectrum.BANDS) { band ->
      val fLo = MIN_HZ * (maxHz / MIN_HZ).pow(band / Spectrum.BANDS.toFloat())
      val fHi = MIN_HZ * (maxHz / MIN_HZ).pow((band + 1) / Spectrum.BANDS.toFloat())
      val lo = (fLo / binHz).toInt().coerceIn(1, N / 2 - 1)
      val hi = (fHi / binHz).toInt().coerceIn(lo, N / 2 - 1)
      var peak = 0f
      for (k in lo..hi) peak = maxOf(peak, sqrt(re[k] * re[k] + im[k] * im[k]))
      val db = 20 * log10(peak / (N / 4f) + 1e-9f)
      // ~44 dB window: typical music fills the middle, loud peaks reach amber / red.
      ((db + 57f) / 44f).coerceIn(0f, 1f)
    }

    val rms = sqrt((hopL + hopR) / (2.0 * HOP)).toFloat()
    level = level * 0.93f + rms * 0.07f
    if (total > 0) {
      val isVoice = voice / total > 0.72 && high / total < 0.06 && low / total < 0.25
      voiceScore = voiceScore * 0.985f + (if (isVoice) 0.015f else 0f)
    }
    val kind = when {
      level < 0.008f -> SoundKind.QUIET
      voiceScore > 0.6f -> SoundKind.VOICE
      else -> SoundKind.MUSIC
    }
    val spectrum = Spectrum(
      bands,
      toMeter(sqrt(hopL / HOP).toFloat()),
      toMeter(sqrt(hopR / HOP).toFloat()),
      kind,
      20 * log10(rms + 1e-9f),
      wave
    )
    // Time stamp the middle of the analysed window.
    val us = ((samples - N / 2).coerceAtLeast(0L) * 1_000_000L) / sampleRate
    hopCount = 0; hopL = 0.0; hopR = 0.0
    listener.onFrame(spectrum, gen, us, HOP.toFloat() / sampleRate)
  }

  private fun toMeter(rms: Float): Float = ((20 * log10(rms + 1e-9f) + 50f) / 50f).coerceIn(0f, 1f)

  /** In-place iterative radix-2 FFT. */
  private fun fft(x: FloatArray, y: FloatArray) {
    val n = x.size
    var j = 0
    for (i in 1 until n) {
      var bit = n shr 1
      while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
      j = j xor bit
      if (i < j) {
        val tx = x[i]; x[i] = x[j]; x[j] = tx
        val ty = y[i]; y[i] = y[j]; y[j] = ty
      }
    }
    var len = 2
    while (len <= n) {
      val ang = -2 * PI / len
      val wr = cos(ang).toFloat()
      val wi = sin(ang).toFloat()
      var i = 0
      while (i < n) {
        var cr = 1f; var ci = 0f
        for (k in 0 until len / 2) {
          val a = i + k; val bIdx = a + len / 2
          val tr = x[bIdx] * cr - y[bIdx] * ci
          val ti = x[bIdx] * ci + y[bIdx] * cr
          x[bIdx] = x[a] - tr; y[bIdx] = y[a] - ti
          x[a] += tr; y[a] += ti
          val ncr = cr * wr - ci * wi
          ci = cr * wi + ci * wr; cr = ncr
        }
        i += len
      }
      len = len shl 1
    }
  }

  private companion object {
    const val N = 1024
    /** New frame every 512 samples (~11.6 ms at 44.1 kHz), on a 1024-sample window. */
    const val HOP = 512
    const val MIN_HZ = 50f
  }
}
