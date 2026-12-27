package com.storiq.app.data.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private const val RATE = 44_100

private fun newTrack(): AudioTrack {
  val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
  return AudioTrack.Builder()
    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
    .setBufferSizeInBytes(maxOf(min, RATE / 5 * 4))
    .setTransferMode(AudioTrack.MODE_STREAM)
    .build()
}

/**
 * Beeps for the hearing test: one pitch in one ear, in short pulses, getting louder step by step
 * until you say you hear it. [levelDb] is the level of the beep playing now (dB below full scale).
 */
class HearingBeeps(private val freq: Float, private val leftEar: Boolean) {
  companion object {
    const val START_DB = -72f
    const val STEP_DB = 5f
    const val TOP_DB = -7f
  }

  @Volatile var levelDb = START_DB
    private set
  @Volatile var reachedTop = false
    private set
  @Volatile private var running = true
  @Volatile private var track: AudioTrack? = null
  private var thread: Thread? = null

  fun start() {
    thread = Thread({
      val track = runCatching { newTrack() }.getOrNull() ?: return@Thread
      this.track = track
      track.play()
      val pulse = (0.45f * RATE).toInt()
      val gap = (0.35f * RATE).toInt()
      val ramp = (0.02f * RATE).toInt()
      val buf = ShortArray((pulse + gap) * 2)
      var phase = 0.0
      val dPhase = 2 * PI * freq / RATE
      // A short silence first, so the first beep isn't a surprise.
      track.write(ShortArray(RATE / 2 * 2), 0, RATE / 2 * 2)
      while (running) {
        val amp = 10f.pow(levelDb / 20f)
        for (i in 0 until pulse + gap) {
          val env = when {
            i >= pulse -> 0f
            i < ramp -> i / ramp.toFloat()
            i > pulse - ramp -> (pulse - i) / ramp.toFloat()
            else -> 1f
          }
          val x = (sin(phase) * amp * env * 32767).toInt().toShort()
          phase += dPhase
          buf[i * 2] = if (leftEar) x else 0
          buf[i * 2 + 1] = if (leftEar) 0 else x
        }
        // Small pieces, so a tap stops the beep at once.
        var off = 0
        val chunk = RATE / 50 * 2
        while (off < buf.size && running) {
          val len = minOf(chunk, buf.size - off)
          track.write(buf, off, len)
          off += len
        }
        if (!running) break
        if (levelDb >= TOP_DB) reachedTop = true else levelDb = minOf(TOP_DB, levelDb + STEP_DB)
      }
      runCatching { track.pause(); track.flush(); track.release() }
    }, "StorIQ-hearing-beeps").apply { start() }
  }

  /** Stops and returns the level that was playing (minus the beep queued after it). */
  fun stop(): Float {
    running = false
    runCatching { track?.pause(); track?.flush() }
    // The track holds about one beep ahead of what you hear.
    return (levelDb - STEP_DB).coerceAtLeast(START_DB)
  }
}

/**
 * Background sounds under the music: rain, waves, a fan or temple bells, made on the phone
 * (no recordings). They play with the music, and when the sleep timer stops it they carry on
 * for half an hour, then fade away.
 */
object Ambience {
  enum class Kind(val label: String) { OFF("Off"), RAIN("Rain"), WAVES("Waves"), FAN("Fan"), BELLS("Temple bells") }

  const val AFTER_SLEEP_MS = 30 * 60_000L

  private var prefs: SharedPreferences? = null
  private val _kind = MutableStateFlow(Kind.OFF)
  val kind: StateFlow<Kind> = _kind.asStateFlow()
  private val _level = MutableStateFlow(0.5f)
  val level: StateFlow<Float> = _level.asStateFlow()
  private val _playing = MutableStateFlow(false)
  val playing: StateFlow<Boolean> = _playing.asStateFlow()

  private val main by lazy { Handler(Looper.getMainLooper()) }
  @Volatile private var thread: Thread? = null
  @Volatile private var running = false
  @Volatile private var fadingOut = false
  private var musicPlaying = false
  private var sleptAt = 0L
  private val stopAfterSleep = Runnable { stop() }

  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences("storiq_ambience", Context.MODE_PRIVATE)
    prefs = p
    _kind.value = runCatching { Kind.valueOf(p.getString("kind", "OFF")!!) }.getOrDefault(Kind.OFF)
    _level.value = p.getFloat("level", 0.5f)
  }

  fun setKind(k: Kind) {
    _kind.value = k
    prefs?.edit()?.putString("kind", k.name)?.apply()
    if (k == Kind.OFF) stop() else if (musicPlaying || running) restart()
  }

  fun setLevel(v: Float) { _level.value = v.coerceIn(0f, 1f); prefs?.edit()?.putFloat("level", _level.value)?.apply() }

  /** Music started or stopped (not by the sleep timer). */
  fun onMusic(playing: Boolean) {
    musicPlaying = playing
    if (playing) {
      main.removeCallbacks(stopAfterSleep)
      if (_kind.value != Kind.OFF && (!running || fadingOut)) restart()
    } else if (SystemClock.elapsedRealtime() - sleptAt > 5_000) stop()
  }

  /** The sleep timer stopped the music: keep the sound going a while longer. */
  fun onSleep() {
    sleptAt = SystemClock.elapsedRealtime()
    if (_kind.value == Kind.OFF) return
    if (!running || fadingOut) restart()
    main.removeCallbacks(stopAfterSleep)
    main.postDelayed(stopAfterSleep, AFTER_SLEEP_MS)
  }

  fun stop() {
    main.removeCallbacks(stopAfterSleep)
    if (running) fadingOut = true
  }

  private fun restart() {
    running = false
    thread?.join(500)
    running = true
    fadingOut = false
    val k = _kind.value
    thread = Thread({ play(k) }, "StorIQ-ambience").apply { start() }
  }

  private fun play(kind: Kind) {
    val track = runCatching { newTrack() }.getOrNull() ?: return
    track.play()
    _playing.value = true
    val rnd = Random(SystemClock.elapsedRealtime())
    val n = RATE / 10
    val buf = ShortArray(n * 2)
    // Noise colours: pink (Paul Kellet's filter) and brown (integrated white).
    val pk = FloatArray(7); var brownL = 0f; var brownR = 0f
    var lpL = 0f; var lpR = 0f
    var fade = 0f
    var t = 0.0
    // Rain drops and bells: each a decaying ring.
    data class Ring(var freq: Float, var amp: Float, val decay: Float, var phase: Double, val pan: Float)
    val rings = ArrayList<Ring>()
    var nextBell = RATE * 2
    var wavePeriod = 9.0
    var waveStart = 0.0
    val bellNotes = floatArrayOf(392f, 440f, 523.25f, 587.33f, 659.25f)
    fun pink(): Float {
      val w = rnd.nextFloat() * 2 - 1
      pk[0] = 0.99886f * pk[0] + w * 0.0555179f; pk[1] = 0.99332f * pk[1] + w * 0.0750759f
      pk[2] = 0.96900f * pk[2] + w * 0.1538520f; pk[3] = 0.86650f * pk[3] + w * 0.3104856f
      pk[4] = 0.55000f * pk[4] + w * 0.5329522f; pk[5] = -0.7616f * pk[5] - w * 0.0168980f
      val p = pk.sum() + w * 0.5362f
      pk[6] = w * 0.115926f
      return p * 0.11f
    }
    while (running) {
      // After the sleep timer: the sound slowly settles over its half hour, rising and falling
      // like slow breathing that gets slower (10 s breaths at first, 16 s by the end).
      val asleep = !musicPlaying && sleptAt > 0 && SystemClock.elapsedRealtime() - sleptAt < AFTER_SLEEP_MS + 60_000
      val sinceSleep = if (asleep) (SystemClock.elapsedRealtime() - sleptAt).toFloat() / AFTER_SLEEP_MS else 0f
      val settle = if (asleep) 1f - 0.7f * sinceSleep.coerceIn(0f, 1f) else 1f
      val breathSec = 10.0 + 6.0 * sinceSleep.coerceIn(0f, 1f)
      val vol = _level.value * 0.5f * settle
      for (i in 0 until n) {
        // 2 s in, 3 s out.
        fade = if (fadingOut) fade - 1f / (3f * RATE) else minOf(1f, fade + 1f / (2f * RATE))
        if (fade <= 0f && fadingOut) { running = false; break }
        var l = 0f; var r = 0f
        when (kind) {
          Kind.RAIN -> {
            val p = pink(); val q = pink()
            lpL += (p - lpL) * 0.5f; lpR += (q - lpR) * 0.5f
            l = (p - lpL) * 0.9f + lpL * 0.4f; r = (q - lpR) * 0.9f + lpR * 0.4f
            if (rnd.nextFloat() < 40f / RATE) rings += Ring(2000f + rnd.nextFloat() * 3000f, 0.05f + rnd.nextFloat() * 0.08f, exp(-1f / (0.012f * RATE)), 0.0, rnd.nextFloat())
          }
          Kind.WAVES -> {
            brownL = (brownL + (rnd.nextFloat() * 2 - 1) * 0.02f) * 0.998f
            brownR = (brownR + (rnd.nextFloat() * 2 - 1) * 0.02f) * 0.998f
            val ph = ((t - waveStart) / wavePeriod)
            if (ph >= 1.0) { waveStart = t; wavePeriod = 7.0 + rnd.nextDouble() * 5.0 }
            val swell = sin(PI * ph.coerceIn(0.0, 1.0)).toFloat().let { it * it }
            val p = pink()
            l = (brownL * 3f + p * 0.5f * swell) * (0.25f + 0.75f * swell)
            r = (brownR * 3f + pink() * 0.5f * swell) * (0.25f + 0.75f * swell)
          }
          Kind.FAN -> {
            brownL = (brownL + (rnd.nextFloat() * 2 - 1) * 0.02f) * 0.997f
            brownR = (brownR + (rnd.nextFloat() * 2 - 1) * 0.02f) * 0.997f
            val p = pink(); lpL += (p - lpL) * 0.15f; lpR += (pink() - lpR) * 0.15f
            l = brownL * 2.5f + lpL * 0.8f; r = brownR * 2.5f + lpR * 0.8f
          }
          Kind.BELLS -> {
            // A soft low drone, and a bell every 6 to 14 seconds.
            brownL = (brownL + (rnd.nextFloat() * 2 - 1) * 0.01f) * 0.999f
            l = brownL * 1.2f; r = brownL * 1.2f
            if (--nextBell <= 0) {
              nextBell = (RATE * (6 + rnd.nextFloat() * 8)).toInt()
              val f0 = bellNotes[rnd.nextInt(bellNotes.size)] / 2
              val pan = 0.2f + rnd.nextFloat() * 0.6f
              listOf(1f to 1f, 2f to 0.6f, 2.76f to 0.5f, 5.4f to 0.25f, 8.93f to 0.12f).forEachIndexed { j, (ratio, a) ->
                rings += Ring(f0 * ratio, a * 0.18f, exp(-1f / ((6f - j * 1.1f) * RATE)), 0.0, pan)
              }
            }
          }
          Kind.OFF -> {}
        }
        if (rings.isNotEmpty()) {
          val it = rings.iterator()
          while (it.hasNext()) {
            val g = it.next()
            val x = (sin(g.phase) * g.amp).toFloat()
            g.phase += 2 * PI * g.freq / RATE
            g.amp *= g.decay
            l += x * (1f - g.pan); r += x * g.pan
            if (g.amp < 1e-4f) it.remove()
          }
        }
        t += 1.0 / RATE
        val breath = if (asleep) 0.82f + 0.18f * sin(2 * PI * t / breathSec).toFloat() else 1f
        val k = vol * fade * fade * breath
        buf[i * 2] = (l * k * 32767).coerceIn(-32767f, 32767f).toInt().toShort()
        buf[i * 2 + 1] = (r * k * 32767).coerceIn(-32767f, 32767f).toInt().toShort()
      }
      track.write(buf, 0, buf.size)
    }
    runCatching { track.pause(); track.flush(); track.release() }
    _playing.value = false
  }
}
