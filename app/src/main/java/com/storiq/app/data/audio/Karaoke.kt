package com.storiq.app.data.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * Karaoke: turns the singer down so you can sing along with the lyrics. In most film songs the
 * voice sits in the middle (the same in both ears) while instruments spread left and right, so
 * the middle is taken out, except the bass, which also sits in the middle and keeps the beat.
 *
 * Songs recorded in mono (or with the voice spread out) can't be split this way; then the song
 * plays as normal and [noEffect] says so. Off again each time StorIQ starts.
 */
object Karaoke {
  private val _on = MutableStateFlow(false)
  val on: StateFlow<Boolean> = _on.asStateFlow()

  /** True while karaoke is on but the playing song has no stereo to work with. */
  private val _noEffect = MutableStateFlow(false)
  val noEffect: StateFlow<Boolean> = _noEffect.asStateFlow()

  fun set(on: Boolean) { _on.value = on; if (!on) _noEffect.value = false }

  internal fun reportMono(mono: Boolean) { if (_noEffect.value != mono) _noEffect.value = mono }
}

/**
 * The voice-removal maths, one stereo frame at a time: takes the middle (where the singer sits) out
 * of both sides, but keeps the middle's bass (below ~180 Hz) so the beat stays. Used live by
 * [KaraokeProcessor] and again when a sing-along recording is mixed, so both sound the same.
 */
class VoiceRemover(sampleRate: Int) {
  private val alpha = (1.0 - exp(-2.0 * Math.PI * 180.0 / sampleRate)).toFloat()
  private var lp1 = 0f
  private var lp2 = 0f
  /** The voice part of the last frame (for the mono check). */
  var lastVoice = 0f
    private set

  fun reset() { lp1 = 0f; lp2 = 0f }

  /** [amount] 0..1 of the voice removed; writes the result into [out] (left, right). */
  fun process(l: Float, r: Float, amount: Float, out: FloatArray) {
    val mid = (l + r) * 0.5f
    lp1 += alpha * (mid - lp1)
    lp2 += alpha * (lp1 - lp2)
    val voice = mid - lp2
    lastVoice = voice
    val gain = 1f + 0.4f * amount
    out[0] = ((l - amount * voice) * gain).coerceIn(-1f, 1f)
    out[1] = ((r - amount * voice) * gain).coerceIn(-1f, 1f)
  }
}

@UnstableApi
class KaraokeProcessor : BaseAudioProcessor() {
  private var sampleRate = 44_100
  private var isFloat = false
  /** How much of the voice is taken out now; eases towards on/off so switching doesn't click. */
  private var amount = 0f
  private var step = 0f
  private var remover = VoiceRemover(44_100)
  private val frame = FloatArray(2)
  // About a second of energy in the middle and the sides, to spot mono songs.
  private var midE = 0.0
  private var sideE = 0.0
  private var frames = 0
  private var mono = false

  override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
    // Stereo only: there is nothing to separate in one channel.
    if (inputAudioFormat.channelCount != 2) return AudioFormat.NOT_SET
    if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioFormat.NOT_SET
    sampleRate = inputAudioFormat.sampleRate
    isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
    remover = VoiceRemover(sampleRate)
    step = 1f / (0.3f * sampleRate)
    return inputAudioFormat
  }

  override fun onFlush() {
    remover.reset()
    midE = 0.0; sideE = 0.0; frames = 0
  }

  override fun onReset() {
    amount = 0f
    mono = false
  }

  override fun queueInput(inputBuffer: ByteBuffer) {
    val size = inputBuffer.remaining()
    if (size == 0) return
    val out = replaceOutputBuffer(size)
    val input = inputBuffer.order(ByteOrder.nativeOrder())
    val wanted = Karaoke.on.value
    if (!wanted && amount == 0f) {
      out.put(input)
      out.flip()
      return
    }
    val bytes = if (isFloat) 4 else 2
    while (input.remaining() >= bytes * 2) {
      val l = if (isFloat) input.getFloat() else input.getShort() / 32768f
      val r = if (isFloat) input.getFloat() else input.getShort() / 32768f
      val side = (l - r) * 0.5f
      remover.process(l, r, amount, frame)
      val voice = remover.lastVoice
      midE += (voice * voice).toDouble()
      sideE += (side * side).toDouble()
      if (++frames >= sampleRate) {
        // Almost nothing at the sides: a mono song (taking the middle out would leave silence).
        mono = midE > 1e-3 && sideE < midE * 0.004
        Karaoke.reportMono(wanted && mono)
        midE = 0.0; sideE = 0.0; frames = 0
      }
      val target = if (wanted && !mono) 1f else 0f
      amount = if (amount < target) minOf(target, amount + step) else maxOf(target, amount - step)
      // Voice out of both sides (some loudness made up). The amount eases in, so this frame uses
      // the previous amount; the step is tiny, so that can't be heard.
      val lo = frame[0]
      val ro = frame[1]
      if (isFloat) { out.putFloat(lo); out.putFloat(ro) }
      else {
        out.putShort((lo * 32767f).toInt().toShort())
        out.putShort((ro * 32767f).toInt().toShort())
      }
    }
    out.flip()
  }
}
