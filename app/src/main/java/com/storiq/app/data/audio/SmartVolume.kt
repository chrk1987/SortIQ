package com.storiq.app.data.audio

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Automatic loudness for music and videos.
 *
 * - **Auto volume**: measures how loud the file itself is (from the decoded audio) and boosts quiet
 *   ones, such as downloaded movies mastered very low, towards a comfortable level. Only boosts, never cuts.
 * - **Noise boost**: with headphones on, listens to the surroundings through the microphone
 *   ([AmbientService]) and adds a few dB in a train, bus or street, easing off again when it's quiet.
 *   Nothing is recorded or stored; only a running loudness number is kept.
 */
object SmartVolume {
  private const val TAG = "StorIQSmartVol"
  /** Comfortable programme level (RMS dBFS). Pop music sits around -12, quiet movies around -30. */
  private const val TARGET_DB = -19f
  private const val MAX_AUTO_DB = 12f
  /** Ignore silence and fades when measuring a file. */
  private const val GATE_DB = -50f
  /** Microphone levels (dBFS) for "quiet room" and "loud train". */
  private const val QUIET_DB = -55f
  private const val LOUD_DB = -28f
  private const val MAX_NOISE_DB = 9f
  private const val MAX_TOTAL_DB = 16f

  private var prefs: SharedPreferences? = null
  private val _autoLevel = MutableStateFlow(true)
  val autoLevel: StateFlow<Boolean> = _autoLevel.asStateFlow()
  private val _ambient = MutableStateFlow(false)
  val ambient: StateFlow<Boolean> = _ambient.asStateFlow()

  /** Background noise from the microphone (dBFS), or null while not listening. */
  internal val noise = MutableStateFlow<Float?>(null)
  val noiseDb: StateFlow<Float?> = noise.asStateFlow()
  /** Where you seem to be, from the noise around you (Noise boost on, headphones in). */
  enum class Place(val label: String, val short: String, val bassDb: Float, val trebleDb: Float) {
    QUIET("Quiet room", "Quiet", 0f, 0f),
    INDOORS("Indoors", "Indoors", 0f, 0f),
    OUTSIDE("Outside", "Outside", 0f, 1.5f),
    /** Low engine and track rumble swamps the bass and blurs voices: lift both a little. */
    VEHICLE("Bus / train", "Bus/train", 2f, 3f),
    LOUD("Crowd / loud place", "Crowd", 0f, 2f)
  }

  internal val place = MutableStateFlow<Place?>(null)
  val currentPlace: StateFlow<Place?> = place.asStateFlow()

  /** Someone is talking to you (conversation awareness): the music dips. */
  internal val talking = MutableStateFlow(false)

  /** Bass / treble the place adds on top of yours (only while Noise boost hears it). */
  fun placeBassDb(): Float = if (_ambient.value && headphonesOn.value) place.value?.bassDb ?: 0f else 0f
  fun placeTrebleDb(): Float = if (_ambient.value && headphonesOn.value) place.value?.trebleDb ?: 0f else 0f

  internal val headphonesOn = MutableStateFlow(false)
  val headphones: StateFlow<Boolean> = headphonesOn.asStateFlow()

  /** Set while the video player is playing, so the microphone listens for videos too. */
  @Volatile var videoPlaying = false

  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences("storiq_audio_smart", Context.MODE_PRIVATE)
    prefs = p
    _autoLevel.value = p.getBoolean("auto_level", true)
    _ambient.value = p.getBoolean("ambient", false)
  }

  fun setAutoLevel(context: Context, on: Boolean) {
    init(context)
    _autoLevel.value = on
    prefs?.edit()?.putBoolean("auto_level", on)?.apply()
  }

  fun hasMicPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

  fun setAmbient(context: Context, on: Boolean) {
    init(context)
    _ambient.value = on
    prefs?.edit()?.putBoolean("ambient", on)?.apply()
    if (on || HandsFree.conversation.value) ensureListening(context) else {
      context.stopService(Intent(context, AmbientService::class.java))
      noise.value = null
      place.value = null
    }
  }

  /** Starts the noise listener if the user turned it on. Call while StorIQ is on screen. */
  fun ensureListening(context: Context) {
    init(context)
    headphonesOn.value = headphonesConnected(context)
    HandsFree.init(context)
    if ((!_ambient.value && !HandsFree.conversation.value) || !hasMicPermission(context)) return
    runCatching { ContextCompat.startForegroundService(context, Intent(context, AmbientService::class.java)) }
      .onFailure { Log.w(TAG, "Noise listener not started", it) }
  }

  fun headphonesConnected(context: Context): Boolean {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
      it.type in setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, 26 /* TYPE_BLE_HEADSET */
      )
    }
  }

  /** Extra dB for the surroundings right now (0 without headphones: the mic would hear our own speaker). */
  fun noiseBoostDb(): Float {
    if (!_ambient.value || !headphonesOn.value) return 0f
    val n = noise.value ?: return 0f
    return ((n - QUIET_DB) / (LOUD_DB - QUIET_DB) * MAX_NOISE_DB).coerceIn(0f, MAX_NOISE_DB)
  }

  /** "Quiet", "Moderate" or "Loud" for the surroundings. */
  fun noiseWord(db: Float): String = when {
    db < QUIET_DB + 8 -> "Quiet"
    db < LOUD_DB - 8 -> "Moderate"
    else -> "Loud"
  }

  /** How much each feature is adding right now, in dB. */
  data class Gain(val autoDb: Int = 0, val noiseDb: Int = 0)

  /**
   * Turns the file's measured loudness plus the surroundings into one gain, ramped smoothly
   * (up ~3 dB/s, down ~8 dB/s) so changes are never abrupt. [apply] receives millibels.
   */
  class Leveler(private val apply: (Int) -> Unit) {
    @Volatile private var contentDb = Float.NaN
    @Volatile private var measuredSec = 0f
    private var currentDb = 0f
    private var appliedMb = 0
    private val _gain = MutableStateFlow(Gain())
    val gain: StateFlow<Gain> = _gain.asStateFlow()

    /** How loud the audio is right now (RMS dBFS, ~0.5 s average); used by [HearingCare]. */
    @Volatile var recentDb = -100f
      private set
    /** Gain currently applied by Auto volume + Noise boost, in dB. */
    val appliedDb: Float get() = currentDb

    /** Playback thread: one analysed slice of the file. */
    fun feed(rmsDb: Float, sec: Float) {
      recentDb += (rmsDb.coerceAtLeast(-100f) - recentDb) * (sec / 0.5f).coerceAtMost(1f)
      if (rmsDb < GATE_DB) return
      songPower += Math.pow(10.0, rmsDb / 10.0) * sec
      songSec += sec
      val tau = if (measuredSec < 3f) 0.8f else 5f
      measuredSec += sec
      val c = contentDb
      contentDb = if (c.isNaN()) rmsDb else c + (rmsDb - c) * (sec / tau).coerceAtMost(1f)
    }

    /**
     * New song or video: re-measure quickly (the previous level is kept as a starting point).
     * [knownDb]: the song's level measured before, so Auto volume is right from the first second.
     */
    fun newTrack(knownDb: Float = Float.NaN) {
      songPower = 0.0
      songSec = 0f
      measuredSec = if (knownDb.isNaN()) 0f else 3f
      if (!knownDb.isNaN()) contentDb = knownDb
    }

    @Volatile private var songPower = 0.0
    @Volatile private var songSec = 0f

    /** The song's average level so far (all of it heard, not just the last seconds); NaN under [minSec]. */
    fun measuredDb(minSec: Float = 20f): Float =
      if (songSec >= minSec && songPower > 0) (10 * kotlin.math.log10(songPower / songSec)).toFloat() else Float.NaN

    /** Main thread, ~10 times a second. */
    fun tick(dtSec: Float) {
      val c = contentDb
      val autoDb = if (!_autoLevel.value || c.isNaN() || measuredSec < 1f) 0f else (TARGET_DB - c).coerceIn(0f, MAX_AUTO_DB)
      val noiseDb = noiseBoostDb()
      val target = (autoDb + noiseDb).coerceAtMost(MAX_TOTAL_DB)
      currentDb = if (target > currentDb) minOf(target, currentDb + 3f * dtSec) else maxOf(target, currentDb - 8f * dtSec)
      val mb = (currentDb * 100).roundToInt()
      if (abs(mb - appliedMb) >= 25 || (mb == 0 && appliedMb != 0)) {
        appliedMb = mb
        apply(mb)
      }
      val g = Gain(autoDb.roundToInt(), noiseDb.roundToInt())
      if (g != _gain.value) _gain.value = g
    }
  }
}

/** Player renderers with a [TeeAudioProcessor] so [analyzer] sees the decoded audio. */
@UnstableApi
fun tappedRenderers(context: Context, analyzer: SpectrumAnalyzer, tone: ToneProcessor? = null, karaoke: KaraokeProcessor? = null, lab: SoundLabProcessor? = null): DefaultRenderersFactory =
  object : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
      DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        // Karaoke and tone first, so the visualiser and level meters show what you actually hear.
        .setAudioProcessors(listOfNotNull<androidx.media3.common.audio.AudioProcessor>(karaoke, tone, lab, TeeAudioProcessor(analyzer)).toTypedArray())
        .build()
  }

/** The video preview's player with Auto volume / Noise boost on its own audio session. */
@UnstableApi
class VideoSound(context: Context) {
  private var enhancer: LoudnessEnhancer? = null
  val leveler = SmartVolume.Leveler { mb ->
    runCatching {
      enhancer?.let { if (mb > 0) { it.setTargetGain(mb); it.enabled = true } else it.enabled = false }
    }
  }
  private val analyzer = SpectrumAnalyzer(object : SpectrumAnalyzer.Listener {
    override fun onFrame(spectrum: Spectrum, gen: Int, audioUs: Long, frameSec: Float) = leveler.feed(spectrum.rmsDb, frameSec)
  })
  val player: ExoPlayer = ExoPlayer.Builder(context, tappedRenderers(context, analyzer))
    .setSeekBackIncrementMs(10_000)
    .setSeekForwardIncrementMs(10_000)
    .build()

  init {
    SmartVolume.init(context)
    HearingCare.init(context)
    enhancer = runCatching { LoudnessEnhancer(player.audioSessionId) }.getOrNull()
  }

  fun release() {
    SmartVolume.videoPlaying = false
    runCatching { enhancer?.release() }
    player.release()
  }
}
