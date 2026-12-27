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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * StorIQ's own sound effects, run inside the player so they work the same on every phone:
 * a curve made from your hearing test, left/right balance, old-song restore, mono to stereo,
 * rooms, 8D, crossfeed, fuller sound at low volume, night mode and bass for small earbuds.
 * Key change uses the player's pitch. Each is a setting kept on the phone.
 */
object SoundLab {
  /** Hearing-test pitches (Hz). */
  val BANDS = floatArrayOf(250f, 500f, 1000f, 2000f, 4000f, 8000f)
  const val MAX_EAR_GAIN = 10f

  enum class Room(val label: String, val size: Float, val feedback: Float, val damping: Float, val wet: Float, val preDelayMs: Float) {
    OFF("Off", 0f, 0f, 0f, 0f, 0f),
    ROOM("Room", 0.55f, 0.72f, 0.45f, 0.16f, 4f),
    HALL("Concert hall", 1.0f, 0.84f, 0.30f, 0.22f, 18f),
    TEMPLE("Temple", 1.35f, 0.89f, 0.12f, 0.26f, 30f),
    STADIUM("Stadium", 1.8f, 0.80f, 0.50f, 0.20f, 70f)
  }

  /** Extra gain (dB) per band, for each ear, from the hearing test. */
  data class Ears(val left: List<Float>, val right: List<Float>, val takenAt: Long)

  private var prefs: SharedPreferences? = null

  private val _ears = MutableStateFlow<Ears?>(null)
  val ears: StateFlow<Ears?> = _ears.asStateFlow()
  private val _earsOn = MutableStateFlow(false)
  val earsOn: StateFlow<Boolean> = _earsOn.asStateFlow()
  private val _balance = MutableStateFlow(0f)
  /** -1 = all left … 0 = centre … 1 = all right. */
  val balance: StateFlow<Float> = _balance.asStateFlow()
  private val _restore = MutableStateFlow(false)
  val restore: StateFlow<Boolean> = _restore.asStateFlow()
  private val _widen = MutableStateFlow(false)
  val widen: StateFlow<Boolean> = _widen.asStateFlow()
  private val _room = MutableStateFlow(Room.OFF)
  val room: StateFlow<Room> = _room.asStateFlow()
  private val _eightD = MutableStateFlow(false)
  val eightD: StateFlow<Boolean> = _eightD.asStateFlow()
  private val _crossfeed = MutableStateFlow(false)
  val crossfeed: StateFlow<Boolean> = _crossfeed.asStateFlow()
  private val _fullness = MutableStateFlow(false)
  val fullness: StateFlow<Boolean> = _fullness.asStateFlow()
  private val _night = MutableStateFlow(false)
  val night: StateFlow<Boolean> = _night.asStateFlow()
  private val _smallBass = MutableStateFlow(false)
  val smallBass: StateFlow<Boolean> = _smallBass.asStateFlow()
  private val _auto = MutableStateFlow(false)
  /** Automatic sound per song: more bass for fast, loud songs; a clearer voice for slow, quiet ones. */
  val auto: StateFlow<Boolean> = _auto.asStateFlow()
  private val _autoNote = MutableStateFlow<String?>(null)
  /** What automatic sound is doing for the song playing now. */
  val autoNote: StateFlow<String?> = _autoNote.asStateFlow()
  @Volatile var autoBassDb = 0f
  @Volatile var autoVoiceDb = 0f

  /** Picks the bass and voice lift for a song from how it feels; null (not measured yet) means none. */
  fun tuneFor(feel: SmartQueue.Feel?) {
    val (bass, voice, note) = autoFor(feel)
    autoBassDb = bass; autoVoiceDb = voice
    _autoNote.value = note
  }

  internal fun autoFor(feel: SmartQueue.Feel?): Triple<Float, Float, String?> {
    if (feel == null) return Triple(0f, 0f, null)
    val fast = feel.bpm >= 115f && feel.energy > -17f
    val slow = feel.bpm < 95f || feel.energy < -21f
    var (bass, voice, note) = when {
      fast -> Triple(4f, 0.5f, "More bass for a fast song")
      slow -> Triple(0.5f, 3f, "Clearer voice for a slow song")
      else -> Triple(2f, 1.5f, "A little more bass and voice")
    }
    // Already bright recordings don't need more presence.
    if (feel.bright > 0.6f) voice = maxOf(0f, voice - 1.5f)
    return Triple(bass, voice, note)
  }

  /** What the processor found in the song playing: an old recording, a mono one. */
  private val _oldSong = MutableStateFlow(false)
  val oldSong: StateFlow<Boolean> = _oldSong.asStateFlow()
  private val _monoSong = MutableStateFlow(false)
  val monoSong: StateFlow<Boolean> = _monoSong.asStateFlow()
  internal fun noteSong(old: Boolean, mono: Boolean) {
    if (_oldSong.value != old) _oldSong.value = old
    if (_monoSong.value != mono) _monoSong.value = mono
  }

  /** Media volume 0..1, kept up to date while playing (for fuller sound at low volume). */
  @Volatile var volume = 1f

  /** Sound above 10 kHz against the voice band, in the song playing (old recordings have little). */
  @Volatile var brightness = 0f

  private val _key = MutableStateFlow(0)
  /** Key change of the song playing now, in semitones (each song remembers its own). */
  val key: StateFlow<Int> = _key.asStateFlow()

  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences("storiq_sound_lab", Context.MODE_PRIVATE)
    prefs = p
    _ears.value = p.getString("ears", null)?.let(::parseEars)
    _earsOn.value = p.getBoolean("ears_on", false) && _ears.value != null
    _balance.value = p.getFloat("balance", 0f)
    _restore.value = p.getBoolean("restore", false)
    _widen.value = p.getBoolean("widen", false)
    _room.value = runCatching { Room.valueOf(p.getString("room", "OFF")!!) }.getOrDefault(Room.OFF)
    _eightD.value = p.getBoolean("eight_d", false)
    _crossfeed.value = p.getBoolean("crossfeed", false)
    _fullness.value = p.getBoolean("fullness", false)
    _night.value = p.getBoolean("night", false)
    _smallBass.value = p.getBoolean("small_bass", false)
    _auto.value = p.getBoolean("auto", false)
  }

  private fun save(key: String, on: Boolean) { prefs?.edit()?.putBoolean(key, on)?.apply() }

  fun setEarsOn(on: Boolean) { _earsOn.value = on && _ears.value != null; save("ears_on", _earsOn.value) }
  fun setBalance(b: Float) {
    val v = if (abs(b) < 0.04f) 0f else b.coerceIn(-1f, 1f)
    _balance.value = v; prefs?.edit()?.putFloat("balance", v)?.apply()
  }
  fun setRestore(on: Boolean) { _restore.value = on; save("restore", on) }
  fun setWiden(on: Boolean) { _widen.value = on; save("widen", on) }
  fun setRoom(r: Room) { _room.value = r; prefs?.edit()?.putString("room", r.name)?.apply() }
  fun setEightD(on: Boolean) { _eightD.value = on; save("eight_d", on) }
  fun setCrossfeed(on: Boolean) { _crossfeed.value = on; save("crossfeed", on) }
  fun setFullness(on: Boolean) { _fullness.value = on; save("fullness", on) }
  fun setNight(on: Boolean) { _night.value = on; save("night", on) }
  fun setSmallBass(on: Boolean) { _smallBass.value = on; save("small_bass", on) }
  fun setAuto(on: Boolean) { _auto.value = on; save("auto", on) }

  // ------------------------------------------------------------ hearing test → curve

  /**
   * Typical quietest-heard level at each pitch for good ears, relative to 1 kHz (headphones).
   * Without it the test would mostly "find" that everyone hears low notes less.
   */
  private val NORMAL = floatArrayOf(11f, 4f, 0f, -2f, -5f, 6f)

  /**
   * Turns the quietest levels heard (dB, per ear per band) into a curve: how far each point is
   * above the best one, after allowing for normal ears, and half of that added back (the usual
   * hearing-aid "half gain" rule), up to [MAX_EAR_GAIN].
   */
  fun curveFrom(leftDb: FloatArray, rightDb: FloatArray): Ears {
    val loss = (leftDb.indices.map { leftDb[it] - NORMAL[it] } + rightDb.indices.map { rightDb[it] - NORMAL[it] })
    val best = loss.minOrNull() ?: 0f
    fun gains(db: FloatArray) = db.indices.map { i -> ((db[i] - NORMAL[i] - best) * 0.5f).coerceIn(0f, MAX_EAR_GAIN).let { Math.round(it * 2f) / 2f } }
    return Ears(gains(leftDb), gains(rightDb), System.currentTimeMillis())
  }

  fun saveEars(e: Ears) {
    _ears.value = e
    prefs?.edit()?.putString("ears", e.left.joinToString(",") + ";" + e.right.joinToString(",") + ";" + e.takenAt)?.apply()
    setEarsOn(true)
  }

  private fun parseEars(s: String): Ears? = runCatching {
    val (l, r, t) = s.split(";")
    Ears(l.split(",").map { it.toFloat() }, r.split(",").map { it.toFloat() }, t.toLong())
  }.getOrNull()

  // ------------------------------------------------------------ key change

  fun keyFor(id: String?): Int = if (id == null) 0 else prefs?.getInt("key_$id", 0) ?: 0

  /** Saves [semitones] for song [id] and returns the pitch factor to play it at. */
  fun setKey(id: String?, semitones: Int): Float {
    val k = semitones.coerceIn(-6, 6)
    _key.value = k
    if (id != null) prefs?.edit()?.apply { if (k == 0) remove("key_$id") else putInt("key_$id", k) }?.apply()
    return pitchOf(k)
  }

  /** Song [id] started: its own key. */
  fun loadKey(id: String?): Float { _key.value = keyFor(id); return pitchOf(_key.value) }

  fun pitchOf(semitones: Int): Float = 2f.pow(semitones / 12f)

  fun keyLabel(k: Int): String = when {
    k == 0 -> "Original key"
    k > 0 -> "+$k"
    else -> "$k"
  }

  /** Anything for the processor to do on two-channel sound. */
  internal fun anyOn(): Boolean =
    (_earsOn.value && _ears.value != null) || _balance.value != 0f || _restore.value || _widen.value ||
      _room.value != Room.OFF || _eightD.value || _crossfeed.value || _fullness.value || _night.value || _smallBass.value || _auto.value
}

/** RBJ cookbook filters with their own state (one per channel). */
internal class Filter {
  private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
  private var x1 = 0f; private var x2 = 0f; private var y1 = 0f; private var y2 = 0f

  fun reset() { x1 = 0f; x2 = 0f; y1 = 0f; y2 = 0f }

  private fun set(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double) {
    b0 = (nb0 / na0).toFloat(); b1 = (nb1 / na0).toFloat(); b2 = (nb2 / na0).toFloat()
    a1 = (na1 / na0).toFloat(); a2 = (na2 / na0).toFloat()
  }

  private fun w0(f: Double, fs: Double) = 2 * PI * minOf(f, fs * 0.45) / fs

  fun lowPass(f: Double, fs: Double, q: Double = 0.7071): Filter {
    val w = w0(f, fs); val c = cos(w); val al = sin(w) / (2 * q)
    set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al); return this
  }

  fun highPass(f: Double, fs: Double, q: Double = 0.7071): Filter {
    val w = w0(f, fs); val c = cos(w); val al = sin(w) / (2 * q)
    set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al); return this
  }

  fun peak(f: Double, fs: Double, gainDb: Double, q: Double = 1.0): Filter {
    val a = 10.0.pow(gainDb / 40); val w = w0(f, fs); val c = cos(w); val al = sin(w) / (2 * q)
    set(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a); return this
  }

  fun shelf(low: Boolean, f: Double, fs: Double, gainDb: Double): Filter {
    val a = 10.0.pow(gainDb / 40); val w = w0(f, fs); val c = cos(w); val al = sin(w) / 2 * sqrt(2.0); val sa = 2 * sqrt(a) * al
    if (low) set(a * ((a + 1) - (a - 1) * c + sa), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - sa),
      (a + 1) + (a - 1) * c + sa, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - sa)
    else set(a * ((a + 1) + (a - 1) * c + sa), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - sa),
      (a + 1) - (a - 1) * c + sa, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - sa)
    return this
  }

  fun process(x: Float): Float {
    val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
    x2 = x1; x1 = x; y2 = y1; y1 = if (abs(y) < 1e-20f) 0f else y
    return y
  }
}

/** A Schroeder/Freeverb-style reverb for one channel: four damped combs, then two all-passes. */
private class Reverb(fs: Int, spread: Int) {
  private val combLen = intArrayOf(1116, 1188, 1277, 1356).map { (it * fs / 44_100f).toInt() + spread }
  private val apLen = intArrayOf(556, 441).map { (it * fs / 44_100f).toInt() + spread }
  private val combs = combLen.map { FloatArray((it * 1.9f).toInt() + 1) }
  private val combIdx = IntArray(4)
  private val combStore = FloatArray(4)
  private val aps = apLen.map { FloatArray(it) }
  private val apIdx = IntArray(2)
  private var size = 1f
  private var lens = IntArray(4) { combLen[it] }
  var feedback = 0.8f
  var damping = 0.3f

  fun setSize(s: Float) {
    if (s == size) return
    size = s
    lens = IntArray(4) { (combLen[it] * s).toInt().coerceIn(16, combs[it].size - 1) }
    for (i in 0 until 4) combIdx[i] %= lens[i]
  }

  fun reset() { combs.forEach { it.fill(0f) }; aps.forEach { it.fill(0f) }; combStore.fill(0f) }

  fun process(x: Float): Float {
    var out = 0f
    for (i in 0 until 4) {
      val buf = combs[i]; val j = combIdx[i]
      val y = buf[j]
      combStore[i] = y * (1 - damping) + combStore[i] * damping
      buf[j] = x + combStore[i] * feedback
      combIdx[i] = (j + 1) % lens[i]
      out += y
    }
    for (i in 0 until 2) {
      val buf = aps[i]; val j = apIdx[i]
      val b = buf[j]
      buf[j] = out + b * 0.5f
      out = b - out
      apIdx[i] = (j + 1) % buf.size
    }
    return out * 0.25f
  }
}

/**
 * Runs [SoundLab] on the decoded sound (16-bit or float). One-channel songs come out as two
 * channels so they can be widened; with everything off, two-channel sound is a straight copy.
 */
@UnstableApi
class SoundLabProcessor : BaseAudioProcessor() {
  private var fs = 44_100
  private var inChannels = 2
  private var isFloat = false

  // Each effect fades in and out over a moment, so switching never clicks.
  private val mix = FloatArray(10)
  private var step = 0f

  private val earL = Array(6) { Filter() }
  private val earR = Array(6) { Filter() }
  private var earApplied: SoundLab.Ears? = null
  private var earOnApplied = false
  private var earPre = 1f

  private val presL = Filter(); private val presR = Filter()
  private val airL = Filter(); private val airR = Filter()
  private val hissL = Filter(); private val hissR = Filter()
  private val detHi = Filter(); private val detHi2 = Filter(); private val detAll = Filter(); private val detAll2 = Filter()
  private var hiEnergy = 1e-9f; private var allEnergy = 1e-9f
  private var old = false
  private var envAll = 0f

  private var sideEnergy = 0f; private var midEnergy = 1e-9f
  private var mono = false
  private val widenDelay = FloatArray(4096); private var widenIdx = 0; private var widenLen = 570
  private val widenHp = Filter()

  private val fullLowL = Filter(); private val fullLowR = Filter()
  private val fullHighL = Filter(); private val fullHighR = Filter()
  private var fullApplied = -1f

  private val bassLp1 = Filter(); private val bassLp2 = Filter()
  private val bassHp = Filter(); private val bassBpHp = Filter(); private val bassBpLp = Filter()

  private val autoBassL = Filter(); private val autoBassR = Filter()
  private val autoVoiceL = Filter(); private val autoVoiceR = Filter()
  private var autoApplied = Float.NaN to Float.NaN

  private var nightEnv = 0f
  private var nightGain = 1f
  private val LN10 = ln(10f)

  private val cfL = Filter(); private val cfR = Filter()

  private var revL: Reverb? = null; private var revR: Reverb? = null
  private val preDelay = FloatArray(8192); private var preIdx = 0
  private var roomApplied: SoundLab.Room? = null

  private var panPhase = 0.0

  private var analyseCount = 0

  override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
    if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioFormat.NOT_SET
    if (inputAudioFormat.channelCount !in 1..2) return AudioFormat.NOT_SET
    fs = inputAudioFormat.sampleRate
    inChannels = inputAudioFormat.channelCount
    isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
    step = 1f / (0.25f * fs)
    val f = fs.toDouble()
    presL.peak(3200.0, f, 3.0, 0.8); presR.peak(3200.0, f, 3.0, 0.8)
    airL.shelf(false, 9000.0, f, 2.5); airR.shelf(false, 9000.0, f, 2.5)
    hissL.highPass(6500.0, f); hissR.highPass(6500.0, f)
    detHi.highPass(10_000.0, f); detHi2.highPass(10_000.0, f); detAll.highPass(2000.0, f); detAll2.lowPass(5000.0, f)
    widenHp.highPass(250.0, f)
    widenLen = (0.013f * fs).toInt().coerceIn(64, widenDelay.size - 1)
    bassLp1.lowPass(140.0, f); bassLp2.lowPass(140.0, f)
    bassHp.highPass(40.0, f); bassBpHp.highPass(140.0, f); bassBpLp.lowPass(500.0, f)
    cfL.lowPass(700.0, f); cfR.lowPass(700.0, f)
    revL = Reverb(fs, 0); revR = Reverb(fs, 23)
    roomApplied = null; earApplied = null; fullApplied = -1f; autoApplied = Float.NaN to Float.NaN
    // One channel in: two out, so a mono song can be spread.
    return AudioFormat(inputAudioFormat.sampleRate, 2, inputAudioFormat.encoding)
  }

  override fun onFlush() {
    listOf(presL, presR, airL, airR, hissL, hissR, detHi, detAll, widenHp, fullLowL, fullLowR, fullHighL, fullHighR,
      bassLp1, bassLp2, bassHp, bassBpHp, bassBpLp, cfL, cfR, autoBassL, autoBassR, autoVoiceL, autoVoiceR).forEach { it.reset() }
    earL.forEach { it.reset() }; earR.forEach { it.reset() }
    widenDelay.fill(0f); preDelay.fill(0f)
    revL?.reset(); revR?.reset()
    nightEnv = 0f; envAll = 0f
  }

  private fun read(b: ByteBuffer): Float = if (isFloat) b.getFloat() else b.getShort() / 32768f
  private fun write(b: ByteBuffer, x: Float) {
    // Soft limit: never a hard clip when effects add up.
    val a = abs(x)
    val y = if (a <= 0.9f) x else (if (x > 0) 1f else -1f) * (0.9f + 0.1f * tanh((a - 0.9f) / 0.1f))
    if (isFloat) b.putFloat(y) else b.putShort((y * 32767f).coerceIn(-32768f, 32767f).toInt().toShort())
  }

  private fun updateEars(ears: SoundLab.Ears?, on: Boolean) {
    if (ears == earApplied && on == earOnApplied) return
    earApplied = ears; earOnApplied = on
    if (ears == null) return
    val f = fs.toDouble()
    for (i in 0 until 6) {
      earL[i].peak(SoundLab.BANDS[i].toDouble(), f, ears.left[i].toDouble(), 1.1)
      earR[i].peak(SoundLab.BANDS[i].toDouble(), f, ears.right[i].toDouble(), 1.1)
    }
    val most = (ears.left + ears.right).maxOrNull() ?: 0f
    earPre = 10f.pow(-most * 0.5f / 20f)
  }

  private fun updateRoom(r: SoundLab.Room) {
    if (r == roomApplied || r == SoundLab.Room.OFF) return
    roomApplied = r
    listOfNotNull(revL, revR).forEach { it.setSize(r.size); it.feedback = r.feedback; it.damping = r.damping }
  }

  /** Fuller sound at low volume: up to +8 dB bass and +4 dB treble near the bottom of the slider. */
  private fun updateFullness(amount: Float) {
    val g = Math.round(amount * 10f) / 10f
    if (g == fullApplied) return
    fullApplied = g
    val f = fs.toDouble()
    fullLowL.shelf(true, 100.0, f, 8.0 * g); fullLowR.shelf(true, 100.0, f, 8.0 * g)
    fullHighL.shelf(false, 10_000.0, f, 4.0 * g); fullHighR.shelf(false, 10_000.0, f, 4.0 * g)
  }

  private fun ramp(i: Int, on: Boolean): Float {
    val t = if (on) 1f else 0f
    val m = mix[i]
    if (m != t) mix[i] = if (m < t) minOf(t, m + step) else maxOf(t, m - step)
    return mix[i]
  }

  override fun queueInput(inputBuffer: ByteBuffer) {
    val size = inputBuffer.remaining()
    if (size == 0) return
    val bytes = if (isFloat) 4 else 2
    val frames = size / (bytes * inChannels)
    val out = replaceOutputBuffer(frames * bytes * 2)
    val input = inputBuffer.order(ByteOrder.nativeOrder())
    val L = SoundLab
    val active = L.anyOn() || mix.any { it > 0f }
    if (!active) {
      if (inChannels == 2) out.put(input)
      else repeat(frames) { val x = read(input); write(out, x); write(out, x) }
      out.flip()
      return
    }
    val ears = L.ears.value
    val earsOn = L.earsOn.value && ears != null
    updateEars(ears, earsOn)
    val room = L.room.value
    updateRoom(room)
    val speaker = AudioHub.onSpeaker.value
    val fullAmount = if (L.fullness.value) ((0.55f - L.volume) / 0.4f).coerceIn(0f, 1f) else 0f
    updateFullness(fullAmount)
    val bal = L.balance.value
    val balL = if (bal > 0) 1f - bal else 1f
    val balR = if (bal < 0) 1f + bal else 1f
    val roomSpec = roomApplied ?: SoundLab.Room.HALL
    val preLen = (roomSpec.preDelayMs / 1000f * fs).toInt().coerceIn(1, preDelay.size - 1)
    val panStep = 2 * PI / (8.0 * fs)
    // Night mode: 3:1 above -26 dBFS, with 6 dB more overall.
    val nightAtk = exp(-1.0 / (0.01 * fs)).toFloat()
    val nightRel = exp(-1.0 / (0.25 * fs)).toFloat()
    val envCoef = exp(-1.0 / (0.05 * fs)).toFloat()
    val widenOn = L.widen.value; val restoreOn = L.restore.value; val bassOn = L.smallBass.value
    val autoOn = L.auto.value && (L.autoBassDb != 0f || L.autoVoiceDb != 0f)
    if (autoOn && autoApplied != L.autoBassDb to L.autoVoiceDb) {
      autoApplied = L.autoBassDb to L.autoVoiceDb
      val f = fs.toDouble()
      autoBassL.shelf(true, 110.0, f, L.autoBassDb.toDouble()); autoBassR.shelf(true, 110.0, f, L.autoBassDb.toDouble())
      autoVoiceL.peak(2500.0, f, L.autoVoiceDb.toDouble(), 0.9); autoVoiceR.peak(2500.0, f, L.autoVoiceDb.toDouble(), 0.9)
    }
    val nightOn = L.night.value; val crossOn = L.crossfeed.value && !speaker; val roomOn = room != SoundLab.Room.OFF; val eightOn = L.eightD.value

    for (n in 0 until frames) {
      var l: Float; var r: Float
      if (inChannels == 2) { l = read(input); r = read(input) } else { l = read(input); r = l }

      // How the song sounds: mono? old and dull? (energy kept over a few seconds)
      val m0 = (l + r) * 0.5f; val s0 = (l - r) * 0.5f
      midEnergy = midEnergy * 0.99995f + m0 * m0; sideEnergy = sideEnergy * 0.99995f + s0 * s0
      val hi = detHi2.process(detHi.process(m0)); val all = detAll2.process(detAll.process(m0))
      hiEnergy = hiEnergy * 0.999995f + hi * hi; allEnergy = allEnergy * 0.999995f + all * all

      // 1. Mono to stereo: a short, bass-free echo added to one side and taken from the other.
      val wMix = ramp(0, widenOn && mono)
      if (wMix > 0f) {
        val d = widenDelay[(widenIdx - widenLen + widenDelay.size) % widenDelay.size]
        widenDelay[widenIdx] = widenHp.process(m0); widenIdx = (widenIdx + 1) % widenDelay.size
        val k = 0.32f * wMix
        l = m0 + d * k; r = m0 - d * k
      } else { widenDelay[widenIdx] = widenHp.process(m0); widenIdx = (widenIdx + 1) % widenDelay.size }

      // 2. Old song restore: presence and air back, hiss held down in quiet passages.
      val oMix = ramp(1, restoreOn && old)
      if (oMix > 0f) {
        envAll = envAll * envCoef + abs(m0) * (1 - envCoef)
        val hissCut = (1f - (envAll / 0.02f).coerceIn(0f, 1f)) * 0.6f * oMix
        val pl = airL.process(presL.process(l)); val pr = airR.process(presR.process(r))
        val hl = hissL.process(pl); val hr = hissR.process(pr)
        l = l + (pl - l) * oMix - hl * hissCut
        r = r + (pr - r) * oMix - hr * hissCut
      }

      // 3. Your hearing curve, each ear its own.
      val eMix = ramp(2, earsOn)
      if (eMix > 0f) {
        var el = l * earPre; var er = r * earPre
        for (i in 0 until 6) { el = earL[i].process(el); er = earR[i].process(er) }
        l += (el - l) * eMix; r += (er - r) * eMix
      }

      // 4. Fuller at low volume.
      if (fullApplied > 0f) {
        l = fullHighL.process(fullLowL.process(l)); r = fullHighR.process(fullLowR.process(r))
      }

      // 5. Bass for small earbuds: harmonics of the deep notes, which small drivers can play.
      val bMix = ramp(3, bassOn)
      if (bMix > 0f) {
        val low = bassLp2.process(bassLp1.process((l + r) * 0.5f))
        val h = bassBpLp.process(bassBpHp.process(bassHp.process(abs(low) * 2f + tanh(low * 3f) * 0.3f)))
        l += h * 0.9f * bMix; r += h * 0.9f * bMix
      }

      // 5b. Automatic sound for this song (a little headroom first, so the lift never clips).
      val aMix = ramp(8, autoOn)
      if (aMix > 0f) {
        val al = autoVoiceL.process(autoBassL.process(l * 0.84f)); val ar = autoVoiceR.process(autoBassR.process(r * 0.84f))
        l += (al - l) * aMix; r += (ar - r) * aMix
      } else { autoVoiceL.process(autoBassL.process(l)); autoVoiceR.process(autoBassR.process(r)) }

      // 6. Night mode.
      val nMix = ramp(4, nightOn)
      if (nMix > 0f) {
        val peak = maxOf(abs(l), abs(r))
        nightEnv = if (peak > nightEnv) nightAtk * nightEnv + (1 - nightAtk) * peak else nightRel * nightEnv + (1 - nightRel) * peak
        // The gain itself is worked out every 16 samples (logs and powers are slow).
        if (n and 15 == 0) {
          val db = 20f * ln(maxOf(nightEnv, 1e-6f)) / LN10
          val over = db + 26f
          val gainDb = (if (over > 0) -over * (1f - 1f / 3f) else 0f) + 6f
          nightGain = 10f.pow(gainDb * nMix / 20f)
        }
        l *= nightGain; r *= nightGain
      }

      // 7. Crossfeed (headphones only): a little of each side, softened, into the other ear.
      val cMix = ramp(5, crossOn)
      if (cMix > 0f) {
        val xl = cfR.process(r); val xr = cfL.process(l)
        val k = 0.3f * cMix
        l = (l + xl * k) / (1f + k); r = (r + xr * k) / (1f + k)
      } else { cfR.process(r); cfL.process(l) }

      // 8. Rooms.
      val rMix = ramp(6, roomOn)
      if (rMix > 0f) {
        val inR = (l + r) * 0.5f
        preDelay[preIdx] = inR
        val delayed = preDelay[(preIdx - preLen + preDelay.size) % preDelay.size]
        preIdx = (preIdx + 1) % preDelay.size
        val wet = roomSpec.wet * rMix
        val yl = revL!!.process(delayed); val yr = revR!!.process(delayed)
        l = l * (1f - wet * 0.3f) + yl * wet * 3f
        r = r * (1f - wet * 0.3f) + yr * wet * 3f
      }

      // 9. 8D: the music circles your head every 8 seconds.
      val dMix = ramp(7, eightOn)
      if (dMix > 0f) {
        panPhase += panStep; if (panPhase > 2 * PI) panPhase -= 2 * PI
        val pan = sin(panPhase).toFloat()
        val gl = sqrt((1f - pan) * 0.5f) * 1.2f; val gr = sqrt((1f + pan) * 0.5f) * 1.2f
        val m = (l + r) * 0.5f
        val pl = 0.3f * l + 0.7f * m * gl; val pr = 0.3f * r + 0.7f * m * gr
        l += (pl - l) * dMix; r += (pr - r) * dMix
      }

      // 10. Balance.
      l *= balL; r *= balR

      write(out, l); write(out, r)
    }
    // Every ~half second: decide again whether the song is mono, old.
    analyseCount += frames
    if (analyseCount > fs / 2) {
      analyseCount = 0
      mono = sideEnergy < midEnergy * 0.004f
      val ratio = hiEnergy / maxOf(allEnergy, 1e-9f)
      SoundLab.brightness = ratio
      // Air above 10 kHz against the voice band: 1980s film songs ~0.0001-0.003, 2000s ~0.2-1.5.
      old = if (old) ratio < 0.03f else ratio < 0.015f
      SoundLab.noteSong(old, mono)
    }
    out.flip()
  }
}
