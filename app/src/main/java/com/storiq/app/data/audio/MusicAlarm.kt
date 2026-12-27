package com.storiq.app.data.audio

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.storiq.app.MainActivity
import com.storiq.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

/**
 * Wake up to music: at the time you set, StorIQ plays your favourites (shuffled), a playlist or
 * one song, starting quiet and rising over half a minute. The notification has Stop and Snooze.
 * Uses Android's alarm clock, so it rings on time even when the phone is idle.
 */
object MusicAlarm {
  private const val TAG = "StorIQAlarm"
  private const val PREFS = "storiq_music_alarm"
  private const val CHANNEL = "music_alarm"
  private const val NOTIFICATION_ID = 4101
  const val ACTION_RING = "com.storiq.app.ALARM_RING"
  const val ACTION_STOP = "com.storiq.app.ALARM_STOP"
  const val ACTION_SNOOZE = "com.storiq.app.ALARM_SNOOZE"
  const val SNOOZE_MIN = 10

  /** What plays: favourites, a playlist (by name) or one song (by id). */
  enum class Source { FAVOURITES, PLAYLIST, SONG }

  data class AlarmSettings(
    val on: Boolean = false,
    val hour: Int = 6,
    val minute: Int = 30,
    /** Calendar.SUNDAY..SATURDAY; empty = once. */
    val days: Set<Int> = emptySet(),
    val source: Source = Source.FAVOURITES,
    val target: String = "",
    val targetLabel: String = "",
    /** Music volume it rises to, 0..1 of the phone's maximum. */
    val volume: Float = 0.6f
  )

  private val _settings = MutableStateFlow(AlarmSettings())
  val settings: StateFlow<AlarmSettings> = _settings.asStateFlow()

  fun init(context: Context) {
    val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    _settings.value = AlarmSettings(
      p.getBoolean("on", false), p.getInt("hour", 6), p.getInt("minute", 30),
      p.getString("days", "")!!.split(',').mapNotNull { it.toIntOrNull() }.toSet(),
      runCatching { Source.valueOf(p.getString("source", "FAVOURITES")!!) }.getOrDefault(Source.FAVOURITES),
      p.getString("target", "")!!, p.getString("label", "")!!, p.getFloat("volume", 0.6f)
    )
  }

  fun canSchedule(context: Context): Boolean =
    Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

  /** Android 12+: the page where the user allows StorIQ to set alarms. */
  fun askPermission(context: Context) {
    if (Build.VERSION.SDK_INT >= 31) runCatching {
      context.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
  }

  fun save(context: Context, s: AlarmSettings) {
    _settings.value = s
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
      .putBoolean("on", s.on).putInt("hour", s.hour).putInt("minute", s.minute)
      .putString("days", s.days.joinToString(",")).putString("source", s.source.name)
      .putString("target", s.target).putString("label", s.targetLabel).putFloat("volume", s.volume)
      .apply()
    schedule(context)
  }

  /** Next time it rings (millis), or null when off. */
  fun nextRing(s: AlarmSettings = _settings.value, now: Long = System.currentTimeMillis()): Long? {
    if (!s.on) return null
    val c = Calendar.getInstance().apply {
      timeInMillis = now
      set(Calendar.HOUR_OF_DAY, s.hour); set(Calendar.MINUTE, s.minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
    if (s.days.isNotEmpty()) {
      repeat(7) { if (c.get(Calendar.DAY_OF_WEEK) !in s.days) c.add(Calendar.DAY_OF_YEAR, 1) }
    }
    return c.timeInMillis
  }

  private fun ringIntent(context: Context) = PendingIntent.getBroadcast(
    context, 41, Intent(context, Receiver::class.java).setAction(ACTION_RING),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
  )

  /** Sets (or clears) the next ring with Android's alarm clock. */
  fun schedule(context: Context, at: Long? = nextRing()) {
    val am = context.getSystemService(AlarmManager::class.java)
    am.cancel(ringIntent(context))
    if (at == null) return
    if (!canSchedule(context)) { Log.w(TAG, "Not allowed to set exact alarms"); return }
    val show = PendingIntent.getActivity(context, 42, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    runCatching { am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), ringIntent(context)) }
      .onFailure { Log.w(TAG, "Couldn't set the alarm", it) }
  }

  /** Rings now: sets the volume, plays the chosen music rising from quiet, shows Stop / Snooze. */
  internal fun ring(context: Context) {
    val s = _settings.value
    val am = context.getSystemService(AudioManager::class.java)
    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    val want = (s.volume * max).toInt().coerceAtLeast(1)
    if (am.getStreamVolume(AudioManager.STREAM_MUSIC) < want) runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, want, 0) }
    val tree = BrowseTree(context)
    MusicLibrary.init(context)
    val ids = when (s.source) {
      Source.FAVOURITES -> MusicLibrary.favourites.value.toList().shuffled()
      Source.PLAYLIST -> MusicLibrary.playlists.value[s.target].orEmpty()
      Source.SONG -> listOf(s.target)
    }
    val files = runCatching { tree.resumeList(ids) }.getOrDefault(emptyList())
      .let { if (s.source == Source.FAVOURITES && ids.isEmpty()) it.shuffled() else it }
    if (files.isEmpty()) return
    AudioHub.startRising(30_000)
    AudioHub.playQueue(context, files, 0)
    notifyRinging(context)
    // Repeating alarms: set the next day.
    if (s.days.isNotEmpty()) schedule(context) else save(context, s.copy(on = false))
  }

  internal fun stop(context: Context) {
    NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    AudioHub.handsFreePause()
  }

  internal fun snooze(context: Context) {
    stop(context)
    schedule(context, System.currentTimeMillis() + SNOOZE_MIN * 60_000L)
  }

  private fun notifyRinging(context: Context) {
    val nm = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Music alarm", NotificationManager.IMPORTANCE_HIGH))
    fun action(a: String, code: Int) = PendingIntent.getBroadcast(context, code, Intent(context, Receiver::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
    val n = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_storiq)
      .setContentTitle("Good morning")
      .setContentText("Your music alarm is playing")
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .addAction(0, "Stop", action(ACTION_STOP, 43))
      .addAction(0, "Snooze $SNOOZE_MIN min", action(ACTION_SNOOZE, 44))
      .setAutoCancel(true)
      .build()
    runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n) }
  }

  /** Alarm, Stop, Snooze, and setting the alarm again after the phone restarts. */
  class Receiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      init(context)
      when (intent.action) {
        ACTION_RING -> ring(context.applicationContext)
        ACTION_STOP -> stop(context.applicationContext)
        ACTION_SNOOZE -> snooze(context.applicationContext)
        Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> schedule(context)
      }
    }
  }
}
