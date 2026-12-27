package com.storiq.app.data.audio

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.storiq.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.pow

/**
 * Hearing care for headphone listening (music and videos), following the WHO safe-listening
 * guideline: 80 dB for up to 40 hours a week, with the allowed time halving for every +3 dB.
 *
 * - Estimates how loud the sound reaching your ears is, from the phone's volume, how loud the
 *   song/video is right now, and any boost StorIQ adds. It's an estimate: headphones differ.
 * - Tracks this week's "sound dose" and listening time.
 * - Optional volume limit: lowers the phone volume a step when it stays above your limit.
 * - Break reminder after an hour of continuous headphone listening, and a note at 100% dose.
 */
object HearingCare {
  private const val TAG = "StorIQHearing"
  private const val CHANNEL = "hearing_care"
  private const val SAFE_DB = 80f
  private const val WEEK_SEC = 40f * 3600f
  /** Rough sound level at full volume for typical earphones with a loud, modern master. */
  private const val MAX_SPL = 100f
  /** RMS level (dBFS) of a loud, modern master: maps to [MAX_SPL] at full volume. */
  private const val REF_CONTENT_DB = -14f
  private const val BREAK_AFTER_SEC = 60 * 60f
  private const val LIMIT_HOLD_SEC = 3f

  private var lastPublish = 0L

  data class State(
    /** Estimated level at the ear now (dB), or null when nothing plays through headphones. */
    val levelDb: Int? = null,
    /** This week's sound dose, 1.0 = WHO weekly limit. */
    val dose: Float = 0f,
    val listenMinutes: Int = 0,
    val headphones: Boolean = false,
    val limitOn: Boolean = false,
    val limitDb: Int = 85,
    val breakReminder: Boolean = true,
    /** Set briefly after the volume limit lowered the volume. */
    val lowered: Boolean = false
  )

  private val _state = MutableStateFlow(State())
  val state: StateFlow<State> = _state.asStateFlow()

  private var prefs: SharedPreferences? = null
  private var app: Context? = null
  private var audio: AudioManager? = null
  private var week = 0
  private var doseFraction = 0f
  private var listenSec = 0f
  private var lastSave = 0L
  private var lastDeviceCheck = 0L
  private var headphones = false
  private var continuousSec = 0f
  private var pausedSec = 0f
  private var breakNotified = false
  private var overLimitSec = 0f
  private var loweredUntil = 0L

  fun init(context: Context) {
    if (prefs != null) return
    app = context.applicationContext
    audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val p = context.applicationContext.getSharedPreferences("storiq_hearing", Context.MODE_PRIVATE)
    prefs = p
    week = p.getInt("week", 0)
    if (week != thisWeek()) { week = thisWeek(); p.edit().putInt("week", week).putFloat("dose", 0f).putFloat("listen", 0f).putBoolean("dose_notified", false).apply() }
    doseFraction = p.getFloat("dose", 0f)
    listenSec = p.getFloat("listen", 0f)
    _state.value = State(
      dose = doseFraction, listenMinutes = (listenSec / 60).toInt(),
      limitOn = p.getBoolean("limit_on", false), limitDb = p.getInt("limit_db", 85),
      breakReminder = p.getBoolean("break_on", true)
    )
  }

  fun setLimit(on: Boolean, db: Int = _state.value.limitDb) {
    prefs?.edit()?.putBoolean("limit_on", on)?.putInt("limit_db", db)?.apply()
    _state.value = _state.value.copy(limitOn = on, limitDb = db)
  }

  fun setBreakReminder(on: Boolean) {
    prefs?.edit()?.putBoolean("break_on", on)?.apply()
    _state.value = _state.value.copy(breakReminder = on)
  }

  private fun thisWeek(): Int = Calendar.getInstance().let { it.get(Calendar.YEAR) * 100 + it.get(Calendar.WEEK_OF_YEAR) }

  /** Phone media volume as attenuation in dB (0 = full volume). */
  // dB for each volume step, asked of Android once (asking every tick held up the screen).
  private val stepDb = HashMap<Int, Float>()

  private fun volumeDb(am: AudioManager): Float {
    val idx = am.getStreamVolume(AudioManager.STREAM_MUSIC)
    if (idx <= 0) return -100f
    return stepDb.getOrPut(idx) { stepToDb(am, idx) }
  }

  private fun stepToDb(am: AudioManager, idx: Int): Float {
    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      runCatching { am.getStreamVolumeDb(AudioManager.STREAM_MUSIC, idx, AudioDeviceInfo.TYPE_WIRED_HEADPHONES) }
        .getOrNull()?.takeIf { it.isFinite() && it <= 0f && it > -96f }?.let { return it }
    }
    return (40f * log10(idx.toFloat() / max)).coerceAtLeast(-80f)
  }

  /**
   * Called ~10 times a second by a playing player (main thread).
   * [contentDb]: how loud the audio is right now (RMS dBFS); [boostDb]: gain StorIQ adds.
   */
  fun tick(dtSec: Float, playing: Boolean, contentDb: Float, boostDb: Float, muted: Boolean) {
    val am = audio ?: return
    val now = SystemClock.elapsedRealtime()
    if (now - lastDeviceCheck > 2_000) {
      headphones = runCatching { SmartVolume.headphonesConnected(app!!) }.getOrDefault(false)
      lastDeviceCheck = now
      if (thisWeek() != week) {
        week = thisWeek(); doseFraction = 0f; listenSec = 0f
        prefs?.edit()?.putInt("week", week)?.putBoolean("dose_notified", false)?.apply()
      }
    }
    val active = playing && headphones && !muted
    val level = if (active) (MAX_SPL + volumeDb(am) + (contentDb - REF_CONTENT_DB) + boostDb).coerceIn(0f, 125f) else null

    if (active && level != null) {
      listenSec += dtSec
      if (level > 70f) doseFraction += dtSec / WEEK_SEC * 2f.pow((level - SAFE_DB) / 3f)
      continuousSec += dtSec
      pausedSec = 0f
      checkLimit(am, level, dtSec)
      checkBreak()
      checkDose()
    } else {
      pausedSec += dtSec
      overLimitSec = 0f
      if (pausedSec > 5 * 60) { continuousSec = 0f; breakNotified = false }
    }
    if (now - lastSave > 30_000) {
      lastSave = now
      prefs?.edit()?.putFloat("dose", doseFraction)?.putFloat("listen", listenSec)?.apply()
    }
    // Shown to the screen at most once a second (the dose creeps up every tick, and each change
    // redrew the player), straight away when something you'd notice changes.
    val s = _state.value
    val next = s.copy(
      levelDb = level?.toInt(), dose = (doseFraction * 1000).roundToInt() / 1000f, listenMinutes = (listenSec / 60).toInt(),
      headphones = headphones, lowered = now < loweredUntil
    )
    val urgent = next.headphones != s.headphones || next.lowered != s.lowered || (next.levelDb == null) != (s.levelDb == null)
    if (next != s && (urgent || now - lastPublish >= 1_000)) { _state.value = next; lastPublish = now }
  }

  private fun checkLimit(am: AudioManager, level: Float, dtSec: Float) {
    val s = _state.value
    if (!s.limitOn || level <= s.limitDb) { overLimitSec = 0f; return }
    overLimitSec += dtSec
    if (overLimitSec < LIMIT_HOLD_SEC) return
    overLimitSec = 0f
    val idx = am.getStreamVolume(AudioManager.STREAM_MUSIC)
    if (idx > 1) {
      runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, idx - 1, AudioManager.FLAG_SHOW_UI) }
        .onFailure { Log.w(TAG, "Couldn't lower volume", it) }
      loweredUntil = SystemClock.elapsedRealtime() + 4_000
    }
  }

  private fun checkBreak() {
    if (!_state.value.breakReminder || breakNotified || continuousSec < BREAK_AFTER_SEC) return
    breakNotified = true
    notify(3001, "Time for an ear break", "You've had headphones on for an hour. A 5-minute break helps your ears recover.")
  }

  private fun checkDose() {
    val p = prefs ?: return
    if (doseFraction < 1f || p.getBoolean("dose_notified", false)) return
    p.edit().putBoolean("dose_notified", true).apply()
    notify(3002, "Weekly safe listening reached", "You've used 100% of this week's safe sound dose. Lower the volume to keep listening safely.")
  }

  private fun notify(id: Int, title: String, text: String) {
    val ctx = app ?: return
    if (Build.VERSION.SDK_INT >= 33 &&
      ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL, "Hearing care", NotificationManager.IMPORTANCE_DEFAULT).apply {
          description = "Break reminders and weekly safe-listening alerts"
        }
      )
    }
    val n = NotificationCompat.Builder(ctx, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_storiq)
      .setContentTitle(title)
      .setContentText(text)
      .setStyle(NotificationCompat.BigTextStyle().bigText(text))
      .setAutoCancel(true)
      .build()
    runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
  }

  /** "Safe", "Loud" or "Very loud" for an estimated level. */
  fun levelWord(db: Int): String = when {
    db < 80 -> "Safe"
    db < 90 -> "Loud"
    else -> "Very loud"
  }
}
