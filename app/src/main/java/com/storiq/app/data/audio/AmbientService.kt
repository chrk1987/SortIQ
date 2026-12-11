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
      .setContentTitle("Noise boost is on")
      .setContentText("Adjusting volume to the noise around you. Nothing is recorded.")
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
      val wanted = SmartVolume.ambient.value && SmartVolume.headphonesOn.value &&
        (AudioHub.isPlayingNow || SmartVolume.videoPlaying)
      if (!wanted) {
        rec?.let { runCatching { it.stop() }; it.release() }
        rec = null
        window.clear()
        SmartVolume.noise.value = null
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
      for (i in 0 until n) sum += buf[i] * buf[i].toDouble()
      val db = 20 * log10(sqrt(sum / n).toFloat() / 32768f + 1e-7f)
      window.addLast(db)
      if (window.size > WINDOW) window.removeFirst()
      // Lower-middle of the last ~3 s: the steady background, not your own voice or a door slam.
      if (window.size >= 10) {
        val sorted = window.sorted()
        SmartVolume.noise.value = sorted[(sorted.size * 0.4f).toInt()]
      }
    }
    rec?.let { runCatching { it.stop() }; it.release() }
    SmartVolume.noise.value = null
    if (running) stopSelf()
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
  }
}
