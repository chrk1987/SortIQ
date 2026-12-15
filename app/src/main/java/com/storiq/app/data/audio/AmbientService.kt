package com.storiq.app.data.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Noise boost's ears: while music or a video plays through headphones, reads the microphone in
 * 100 ms slices and keeps a running background-noise level ([SmartVolume.noise]). Audio is never
 * stored or sent anywhere. The mic is released whenever nothing plays or headphones are off, and the
 * service stops itself after a while idle.
 */
class AmbientService : Service() {
  @Volatile private var running = false
  private var worker: Thread? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      SmartVolume.setAmbient(this, false)
      stopSelf()
      return START_NOT_STICKY
    }
    try {
      ServiceCompat.startForeground(
        this, NOTIFICATION_ID, notification(),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
      )
    } catch (e: Exception) {
      Log.w(TAG, "Can't listen now", e)
      stopSelf()
      return START_NOT_STICKY
    }
    if (worker == null) {
      running = true
      worker = thread(name = "StorIQNoise") { listen() }
    }
    return START_NOT_STICKY
  }

  private fun notification(): Notification {
    val nm = getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL, "Noise boost", NotificationManager.IMPORTANCE_MIN).apply {
          description = "Shown while StorIQ adjusts volume to the noise around you"
          setShowBadge(false)
        }
      )
    }
    val stop = PendingIntent.getService(
      this, 1, Intent(this, AmbientService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
    )
    return NotificationCompat.Builder(this, CHANNEL)
      .setSmallIcon(androidx.media3.session.R.drawable.media3_notification_small_icon)
      .setContentTitle("StorIQ is listening to the noise around you")
      .setContentText("For Noise boost and conversation awareness. Nothing is recorded or sent.")
      .setOngoing(true)
      .setSilent(true)
      .setPriority(NotificationCompat.PRIORITY_MIN)
      .addAction(0, "Turn off", stop)
      .build()
  }

  private fun listen() {
    var rec: AudioRecord? = null
    val buf = ShortArray(SAMPLE_RATE / 10)
    val window = ArrayDeque<Float>()
    var idleSince = SystemClock.elapsedRealtime()
    var lastDeviceCheck = 0L
    while (running) {
      val now = SystemClock.elapsedRealtime()
      if (now - lastDeviceCheck > 2_000) {
        SmartVolume.headphonesOn.value = SmartVolume.headphonesConnected(this)
        lastDeviceCheck = now
      }
      val wanted = (SmartVolume.ambient.value || HandsFree.conversation.value) && SmartVolume.headphonesOn.value &&
        (AudioHub.isPlayingNow || SmartVolume.videoPlaying)
      if (!wanted) {
        rec?.let { runCatching { it.stop() }; it.release() }
        rec = null
        window.clear()
        rumbles.clear()
        SmartVolume.noise.value = null
        SmartVolume.place.value = null
        SmartVolume.talking.value = false
        if (now - idleSince > IDLE_STOP_MS) break
        runCatching { Thread.sleep(500) }
        continue
      }
      idleSince = now
      if (rec == null) {
        rec = open()
        if (rec == null) { runCatching { Thread.sleep(2_000) }; continue }
      }
      val n = rec.read(buf, 0, buf.size)
      if (n <= 0) continue
      var sum = 0.0
      var lowSum = 0.0
      var voiceSum = 0.0
      for (i in 0 until n) {
        val x = buf[i] / 32768f
        sum += x * x.toDouble()
        // Below ~200 Hz: engine and track rumble.
        low1 += A200 * (x - low1); low2 += A200 * (low1 - low2)
        lowSum += low2 * low2.toDouble()
        // ~300–3400 Hz: where speech is.
        top += A3400 * (x - top); base += A300 * (top - base)
        val v = top - base
        voiceSum += v * v.toDouble()
      }
      val db = 20 * log10(sqrt(sum / n).toFloat() + 1e-7f)
      window.addLast(db)
      if (window.size > WINDOW) window.removeFirst()
      rumbles.addLast(if (sum > 0) (lowSum / sum).toFloat() else 0f)
      if (rumbles.size > WINDOW) rumbles.removeFirst()
      // Lower-middle of the last ~3 s: the steady background, not your own voice or a door slam.
      if (window.size >= 10) {
        val sorted = window.sorted()
        val background = sorted[(sorted.size * 0.4f).toInt()]
        SmartVolume.noise.value = background
        notePlace(background, rumbles.average().toFloat(), now)
        noteSpeech(db, background, if (sum > 0) (voiceSum / sum).toFloat() else 0f, now)
      }
    }
    rec?.let { runCatching { it.stop() }; it.release() }
    SmartVolume.noise.value = null
    if (running) stopSelf()
  }

  // Filter state and place / speech tracking (worker thread only).
  private var low1 = 0f
  private var low2 = 0f
  private var top = 0f
  private var base = 0f
  private val rumbles = ArrayDeque<Float>()
  private var candidate: SmartVolume.Place? = null
  private var candidateSince = 0L
  private var speechRun = 0
  private var talkingUntil = 0L

  /** Changes the place only after the new one has held for a few seconds. */
  private fun notePlace(db: Float, rumble: Float, now: Long) {
    val p = when {
      db < -50f -> SmartVolume.Place.QUIET
      db < -42f -> SmartVolume.Place.INDOORS
      rumble > 0.5f -> SmartVolume.Place.VEHICLE
      db > -33f -> SmartVolume.Place.LOUD
      else -> SmartVolume.Place.OUTSIDE
    }
    if (p != candidate) { candidate = p; candidateSince = now }
    if (SmartVolume.place.value == null || now - candidateSince > PLACE_HOLD_MS) SmartVolume.place.value = p
  }

  /** A voice clearly above the background for a third of a second: someone is talking to you. */
  private fun noteSpeech(db: Float, background: Float, voiceShare: Float, now: Long) {
    if (!HandsFree.conversation.value || Karaoke.on.value) { SmartVolume.talking.value = false; speechRun = 0; return }
    speechRun = if (db > background + 10f && voiceShare > 0.55f) speechRun + 1 else 0
    if (speechRun >= 3) talkingUntil = now + TALK_HOLD_MS
    SmartVolume.talking.value = now < talkingUntil
  }

  private fun open(): AudioRecord? = try {
    val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    // VOICE_RECOGNITION skips the auto-gain most phones apply to the normal mic, so levels stay comparable.
    val r = AudioRecord(
      MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
      AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SAMPLE_RATE / 5 * 2)
    )
    if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); null } else { r.startRecording(); r }
  } catch (e: SecurityException) {
    Log.w(TAG, "No microphone permission", e); null
  } catch (e: Exception) {
    Log.w(TAG, "Microphone unavailable", e); null
  }

  override fun onDestroy() {
    running = false
    worker?.interrupt()
    worker = null
    SmartVolume.noise.value = null
    super.onDestroy()
  }

  private companion object {
    const val TAG = "StorIQNoise"
    const val CHANNEL = "noise_boost"
    const val NOTIFICATION_ID = 1101
    const val ACTION_STOP = "storiq.noise.stop"
    const val SAMPLE_RATE = 16_000
    const val WINDOW = 30
    const val IDLE_STOP_MS = 10 * 60_000L
    const val PLACE_HOLD_MS = 5_000L
    const val TALK_HOLD_MS = 6_000L
    // One-pole filter steps at 16 kHz for 200, 300 and 3400 Hz.
    val A200 = (1 - kotlin.math.exp(-2 * Math.PI * 200 / SAMPLE_RATE)).toFloat()
    val A300 = (1 - kotlin.math.exp(-2 * Math.PI * 300 / SAMPLE_RATE)).toFloat()
    val A3400 = (1 - kotlin.math.exp(-2 * Math.PI * 3400 / SAMPLE_RATE)).toFloat()
  }
}
