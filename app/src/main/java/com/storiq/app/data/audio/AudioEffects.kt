package com.storiq.app.data.audio

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.util.Log

/**
 * Android's built-in audio effects on the player's audio session: 5-band (device dependent) equalizer
 * with presets, bass boost, 3D virtualizer and loudness boost. Settings persist across songs and launches.
 * Some phones don't expose every effect; each one is optional.
 */
class AudioEffects(context: Context, sessionId: Int) {
  private val prefs = context.getSharedPreferences("storiq_audio_fx", Context.MODE_PRIVATE)
  private val eq: Equalizer? = runCatching { Equalizer(0, sessionId) }.onFailure { Log.w(TAG, "No equalizer", it) }.getOrNull()
  private val bass: BassBoost? = runCatching { BassBoost(0, sessionId).takeIf { it.strengthSupported } }.getOrNull()
  private val virt: Virtualizer? = runCatching { Virtualizer(0, sessionId).takeIf { it.strengthSupported } }.getOrNull()
  private val loud: LoudnessEnhancer? = runCatching { LoudnessEnhancer(sessionId) }.getOrNull()

  val supported: Boolean get() = eq != null
  val hasBass: Boolean get() = bass != null
  val hasVirtualizer: Boolean get() = virt != null
  val hasLoudness: Boolean get() = loud != null

  val bandCount: Int = eq?.numberOfBands?.toInt() ?: 0
  val levelRange: IntRange = eq?.bandLevelRange?.let { it[0].toInt()..it[1].toInt() } ?: (-1500..1500)
  val presets: List<String> = eq?.let { e -> (0 until e.numberOfPresets).map { e.getPresetName(it.toShort()) } } ?: emptyList()

  fun bandLabel(band: Int): String {
    val hz = (eq?.getCenterFreq(band.toShort()) ?: 0) / 1000
    return if (hz >= 1000) "${"%.1f".format(hz / 1000f).removeSuffix(".0")}k" else "$hz"
  }

  /**
   * Which saved set is in use: "" = headphones (and other outputs), "spk_" = the phone's own
   * speaker. Each output keeps its own equalizer, bass, surround and boost.
   */
  private var prefix = ""
  val forSpeaker: Boolean get() = prefix == SPEAKER

  var enabled: Boolean = false
    private set
  /** Index into [presets], or -1 for custom band levels. */
  var preset: Int = -1
    private set
  var levels: List<Int> = List(bandCount) { 0 }
    private set
  var bassStrength: Int = 0
    private set
  var virtStrength: Int = 0
    private set
  /** Extra loudness in millibels (0–1500). */
  var loudGain: Int = 0
    private set

  init {
    load()
    apply()
  }

  private fun load() {
    enabled = prefs.getBoolean(prefix + "enabled", false)
    preset = prefs.getInt(prefix + "preset", -1)
    bassStrength = prefs.getInt(prefix + "bass", 0)
    virtStrength = prefs.getInt(prefix + "virt", 0)
    loudGain = prefs.getInt(prefix + "loud", 0)
    val saved = prefs.getString(prefix + "bands", null)?.split(',')?.mapNotNull { it.toIntOrNull() }
    levels = if (saved != null && saved.size == bandCount) saved else List(bandCount) { 0 }
  }

  /** Switches to the phone speaker's own settings (true) or the headphones' (false). */
  fun useSpeakerProfile(on: Boolean) {
    val p = if (on) SPEAKER else ""
    if (p == prefix) return
    prefix = p
    load()
    apply()
  }

  private fun apply() = runCatching {
    eq?.enabled = enabled
    bass?.enabled = enabled && bassStrength > 0
    virt?.enabled = enabled && virtStrength > 0
    if (enabled) {
      if (preset in presets.indices) {
        eq?.usePreset(preset.toShort())
        levels = (0 until bandCount).map { eq?.getBandLevel(it.toShort())?.toInt() ?: 0 }
      } else {
        levels.forEachIndexed { i, l -> eq?.setBandLevel(i.toShort(), l.coerceIn(levelRange).toShort()) }
      }
      if (bassStrength > 0) bass?.setStrength(bassStrength.toShort())
      if (virtStrength > 0) virt?.setStrength(virtStrength.toShort())
    }
    applyLoud()
    save()
  }.onFailure { Log.w(TAG, "Applying effects failed", it) }

  private fun save() = prefs.edit()
    .putBoolean(prefix + "enabled", enabled).putInt(prefix + "preset", preset).putString(prefix + "bands", levels.joinToString(","))
    .putInt(prefix + "bass", bassStrength).putInt(prefix + "virt", virtStrength).putInt(prefix + "loud", loudGain).apply()

  /** Automatic gain (Auto volume + Noise boost), in millibels, added on top of the user's boost. */
  private var extraGain = 0

  fun setExtraGain(mB: Int) {
    if (mB == extraGain) return
    extraGain = mB
    applyLoud()
  }

  private fun applyLoud() = runCatching {
    val total = (if (enabled) loudGain else 0) + extraGain
    if (total > 0) {
      loud?.setTargetGain(total)
      loud?.enabled = true
    } else loud?.enabled = false
  }

  fun setEnabled(on: Boolean) { enabled = on; apply() }
  fun usePreset(index: Int) { preset = index; enabled = true; apply() }
  fun setBand(band: Int, level: Int) {
    levels = levels.toMutableList().also { it[band] = level.coerceIn(levelRange) }
    preset = -1; enabled = true; apply()
  }
  fun setBass(v: Int) { bassStrength = v.coerceIn(0, 1000); enabled = true; apply() }
  fun setVirtualizer(v: Int) { virtStrength = v.coerceIn(0, 1000); enabled = true; apply() }
  fun setLoudness(v: Int) { loudGain = v.coerceIn(0, 1500); enabled = true; apply() }
  fun reset() {
    preset = -1; levels = List(bandCount) { 0 }; bassStrength = 0; virtStrength = 0; loudGain = 0; apply()
  }

  fun release() {
    runCatching { eq?.release() }; runCatching { bass?.release() }
    runCatching { virt?.release() }; runCatching { loud?.release() }
  }

  private companion object {
    const val TAG = "StorIQAudioFx"
    const val SPEAKER = "spk_"
  }
}
