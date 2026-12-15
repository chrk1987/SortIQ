package com.storiq.app.data.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How the screen behaves while lyrics (or the LED display, or the bedside clock) are showing:
 * kept awake, dimmed when nobody touches it, shown over the lock screen, turned off in a pocket,
 * and let go when the battery runs low. Each option is a switch kept on the phone.
 */
object ScreenCare {
  /** Below this (and not charging) the lights stop and the screen sleeps as usual. */
  const val LOW_BATTERY = 15
  /** The screen stays on this long after the music is paused, then sleeps as usual. */
  const val PAUSED_AWAKE_MS = 90_000L
  /** Dimmed after this long without a touch. */
  const val DIM_AFTER_MS = 30_000L

  private var prefs: SharedPreferences? = null

  private val _keepOn = MutableStateFlow(true)
  /** Keep the screen on while synced lyrics follow the song. */
  val keepOn: StateFlow<Boolean> = _keepOn.asStateFlow()
  private val _dim = MutableStateFlow(true)
  /** Dim the screen after 30 s without a touch (a touch brings it back). */
  val dim: StateFlow<Boolean> = _dim.asStateFlow()
  private val _overLock = MutableStateFlow(true)
  /** Full-screen lyrics and the bedside clock come back over the lock screen. */
  val overLock: StateFlow<Boolean> = _overLock.asStateFlow()
  private val _pocket = MutableStateFlow(true)
  /** The screen turns off when the phone is in a pocket or face to the ear. */
  val pocket: StateFlow<Boolean> = _pocket.asStateFlow()
  private val _autoLyrics = MutableStateFlow(false)
  /** Opens the lyrics by themselves when a song with synced lyrics starts. */
  val autoLyrics: StateFlow<Boolean> = _autoLyrics.asStateFlow()
  private val _bedsideAuto = MutableStateFlow(false)
  /** Opens the bedside clock by itself when the phone charges at night with the player open. */
  val bedsideAuto: StateFlow<Boolean> = _bedsideAuto.asStateFlow()
  private val _lyricsScale = MutableStateFlow(1f)
  /** Lyrics text size, changed by pinching the lyrics. */
  val lyricsScale: StateFlow<Float> = _lyricsScale.asStateFlow()

  private val _battery = MutableStateFlow(100)
  val battery: StateFlow<Int> = _battery.asStateFlow()
  private val _charging = MutableStateFlow(false)
  val charging: StateFlow<Boolean> = _charging.asStateFlow()
  private val _lowBattery = MutableStateFlow(false)
  /** Below [LOW_BATTERY] % and not charging. */
  val lowBattery: StateFlow<Boolean> = _lowBattery.asStateFlow()

  private val batteryReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = readBattery(intent)
  }

  private fun readBattery(intent: Intent?) {
    intent ?: return
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    if (level >= 0) _battery.value = level * 100 / scale
    _charging.value = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    _lowBattery.value = _battery.value < LOW_BATTERY && !_charging.value
  }

  fun init(context: Context) {
    if (prefs != null) return
    val app = context.applicationContext
    val p = app.getSharedPreferences("storiq_screen", Context.MODE_PRIVATE)
    prefs = p
    _keepOn.value = p.getBoolean("keep_on", true)
    _dim.value = p.getBoolean("dim", true)
    _overLock.value = p.getBoolean("over_lock", true)
    _pocket.value = p.getBoolean("pocket", true)
    _autoLyrics.value = p.getBoolean("auto_lyrics", false)
    _bedsideAuto.value = p.getBoolean("bedside_auto", false)
    _lyricsScale.value = p.getFloat("lyrics_scale", 1f).coerceIn(MIN_SCALE, MAX_SCALE)
    // Battery changes are sticky: registering hands back the current state straight away.
    readBattery(
      runCatching {
        ContextCompat.registerReceiver(app, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
      }.getOrNull()
    )
  }

  private fun save(key: String, on: Boolean) { prefs?.edit()?.putBoolean(key, on)?.apply() }

  fun setKeepOn(on: Boolean) { _keepOn.value = on; save("keep_on", on) }
  fun setDim(on: Boolean) { _dim.value = on; save("dim", on) }
  fun setOverLock(on: Boolean) { _overLock.value = on; save("over_lock", on) }
  fun setPocket(on: Boolean) { _pocket.value = on; save("pocket", on) }
  fun setAutoLyrics(on: Boolean) { _autoLyrics.value = on; save("auto_lyrics", on) }
  fun setBedsideAuto(on: Boolean) { _bedsideAuto.value = on; save("bedside_auto", on) }

  const val MIN_SCALE = 0.7f
  const val MAX_SCALE = 1.8f

  /** Live size while pinching; [save] keeps it for next time. */
  fun setLyricsScale(scale: Float, save: Boolean) {
    val s = scale.coerceIn(MIN_SCALE, MAX_SCALE)
    _lyricsScale.value = s
    if (save) prefs?.edit()?.putFloat("lyrics_scale", s)?.apply()
  }

  /** Night for the bedside clock: 9 PM to 6 AM. */
  fun isNight(now: Long = System.currentTimeMillis()): Boolean {
    val h = java.util.Calendar.getInstance().apply { timeInMillis = now }.get(java.util.Calendar.HOUR_OF_DAY)
    return h >= 21 || h < 6
  }

  // ------------------------------------------------------------ pocket guard

  private var proximity: PowerManager.WakeLock? = null
  private var holders = 0

  /**
   * Turns the screen off while something covers the top of the phone (a pocket, a bag, an ear),
   * the way the screen goes dark during a call; it comes back on when uncovered. Counted, so
   * two screens asking at once don't let go of it early.
   */
  fun holdPocketGuard(context: Context) {
    holders++
    if (holders > 1 || !_pocket.value) return
    val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
    if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
    runCatching {
      proximity = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "StorIQ:pocket").apply {
        setReferenceCounted(false)
        acquire(4 * 60 * 60 * 1000L)
      }
    }
  }

  fun releasePocketGuard() {
    holders = (holders - 1).coerceAtLeast(0)
    if (holders > 0) return
    proximity?.let { runCatching { if (it.isHeld) it.release() } }
    proximity = null
  }
}
