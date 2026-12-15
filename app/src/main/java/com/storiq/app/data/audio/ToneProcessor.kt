package com.storiq.app.data.audio

import android.content.Context
import android.content.SharedPreferences
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Amp-style tone controls for music: Bass (low shelf ~120 Hz) and Treble (high shelf ~7 kHz),
 * ±12 dB each. Unlike the phone's equalizer these run inside StorIQ's own player, so they work
 * the same on every phone. Saved across launches.
 */
object ToneControl {
  const val MAX_DB = 12f
  private var prefs: SharedPreferences? = null
  private val _bass = MutableStateFlow(0f)
  val bass: StateFlow<Float> = _bass.asStateFlow()
  private val _treble = MutableStateFlow(0f)
  val treble: StateFlow<Float> = _treble.asStateFlow()

  /** "" = headphones (and other outputs), "spk_" = the phone's own speaker; each keeps its own knobs. */
  private var prefix = ""

  fun init(context: Context) {
    if (prefs != null) return
    prefs = context.applicationContext.getSharedPreferences("storiq_audio_tone", Context.MODE_PRIVATE)
    load()
  }

  private fun load() {
    val p = prefs ?: return
    _bass.value = p.getFloat(prefix + "bass", 0f)
    _treble.value = p.getFloat(prefix + "treble", 0f)
  }

  /** Switches to the phone speaker's own knobs (true) or the headphones' (false). */
  fun useSpeakerProfile(on: Boolean) {
    val p = if (on) "spk_" else ""
    if (p == prefix) return
    prefix = p
    load()
  }

  fun setBass(db: Float) { _bass.value = snap(db); prefs?.edit()?.putFloat(prefix + "bass", _bass.value)?.apply() }
  fun setTreble(db: Float) { _treble.value = snap(db); prefs?.edit()?.putFloat(prefix + "treble", _treble.value)?.apply() }

  /** Half-dB steps within ±[MAX_DB]. */
  private fun snap(db: Float) = (Math.round(db.coerceIn(-MAX_DB, MAX_DB) * 2f) / 2f)
}

/** Applies [ToneControl] to the decoded audio (PCM 16-bit or float); a straight copy when both are 0. */
@UnstableApi
class ToneProcessor : BaseAudioProcessor() {
  private var sampleRate = 44_100
  private var channels = 2
  private var isFloat = false
  private var appliedBass = Float.NaN
  private var appliedTreble = Float.NaN
  private val low = Biquad()
  private val high = Biquad()
  private var preGain = 1f
  /** Per channel: x1, x2, y1, y2 for each of the two filters. */
  private var state = FloatArray(0)

  override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
    if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioFormat.NOT_SET
    sampleRate = inputAudioFormat.sampleRate
    channels = inputAudioFormat.channelCount
    isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
    state = FloatArray(channels * 8)
    appliedBass = Float.NaN
    return inputAudioFormat
  }

  override fun onFlush() { state.fill(0f) }

  private fun updateCoefficients(bass: Float, treble: Float) {
    if (bass == appliedBass && treble == appliedTreble) return
    appliedBass = bass; appliedTreble = treble
    low.shelf(lowShelf = true, f0 = 120.0, gainDb = bass.toDouble(), fs = sampleRate.toDouble())
    high.shelf(lowShelf = false, f0 = 7000.0, gainDb = treble.toDouble(), fs = sampleRate.toDouble())
    // Automatic preamp: leave headroom for boosts so they don't clip.
    val boost = maxOf(0f, bass, treble)
    preGain = 10f.pow(-boost * 0.6f / 20f)
  }

  override fun queueInput(inputBuffer: ByteBuffer) {
    val size = inputBuffer.remaining()
    if (size == 0) return
    val out = replaceOutputBuffer(size)
    // Yours plus what the place adds (Noise boost: lifted on a bus or train, for example).
    val bass = (ToneControl.bass.value + SmartVolume.placeBassDb()).coerceAtMost(ToneControl.MAX_DB)
    val treble = (ToneControl.treble.value + SmartVolume.placeTrebleDb()).coerceAtMost(ToneControl.MAX_DB)
    val input = inputBuffer.order(ByteOrder.nativeOrder())
    if (bass == 0f && treble == 0f) {
      out.put(input)
      out.flip()
      return
    }
    updateCoefficients(bass, treble)
    val bytes = if (isFloat) 4 else 2
    var ch = 0
    while (input.remaining() >= bytes) {
      var x = if (isFloat) input.getFloat() else input.getShort() / 32768f
      x *= preGain
      val s = ch * 8
      x = low.process(x, state, s)
      x = high.process(x, state, s + 4)
      if (isFloat) out.putFloat(x.coerceIn(-1f, 1f))
      else out.putShort((x * 32767f).coerceIn(-32768f, 32767f).toInt().toShort())
      ch = (ch + 1) % channels
    }
    out.flip()
  }

  /** RBJ audio-cookbook shelving filter (slope 1), direct form I. */
  private class Biquad {
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f

    fun shelf(lowShelf: Boolean, f0: Double, gainDb: Double, fs: Double) {
      val a = 10.0.pow(gainDb / 40)
      val w0 = 2 * PI * minOf(f0, fs * 0.45) / fs
      val cw = cos(w0)
      val alpha = sin(w0) / 2 * sqrt(2.0)
      val sa = 2 * sqrt(a) * alpha
      val nb0: Double; val nb1: Double; val nb2: Double; val na0: Double; val na1: Double; val na2: Double
      if (lowShelf) {
        nb0 = a * ((a + 1) - (a - 1) * cw + sa)
        nb1 = 2 * a * ((a - 1) - (a + 1) * cw)
        nb2 = a * ((a + 1) - (a - 1) * cw - sa)
        na0 = (a + 1) + (a - 1) * cw + sa
        na1 = -2 * ((a - 1) + (a + 1) * cw)
        na2 = (a + 1) + (a - 1) * cw - sa
      } else {
        nb0 = a * ((a + 1) + (a - 1) * cw + sa)
        nb1 = -2 * a * ((a - 1) + (a + 1) * cw)
        nb2 = a * ((a + 1) + (a - 1) * cw - sa)
        na0 = (a + 1) - (a - 1) * cw + sa
        na1 = 2 * ((a - 1) - (a + 1) * cw)
        na2 = (a + 1) - (a - 1) * cw - sa
      }
      b0 = (nb0 / na0).toFloat(); b1 = (nb1 / na0).toFloat(); b2 = (nb2 / na0).toFloat()
      a1 = (na1 / na0).toFloat(); a2 = (na2 / na0).toFloat()
    }

    /** [st] holds x1, x2, y1, y2 at [o]. */
    fun process(x: Float, st: FloatArray, o: Int): Float {
      val y = b0 * x + b1 * st[o] + b2 * st[o + 1] - a1 * st[o + 2] - a2 * st[o + 3]
      st[o + 1] = st[o]; st[o] = x
      st[o + 3] = st[o + 2]; st[o + 2] = y
      return y
    }
  }
}
