package com.storiq.app.data.audio

import android.content.Context
import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.media3.common.Player
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.sqrt

/**
 * Hands-free options: headset button presses, shake / face-down gestures, song announcements,
 * conversation awareness and bedtime volume. Each is a switch kept on the phone.
 */
object HandsFree {
  private var prefs: SharedPreferences? = null

  private val _shake = MutableStateFlow(false)
  /** Shake the phone to skip to the next song. */
  val shake: StateFlow<Boolean> = _shake.asStateFlow()
  private val _faceDown = MutableStateFlow(false)
  /** Turn the phone face down to pause. */
  val faceDown: StateFlow<Boolean> = _faceDown.asStateFlow()
  private val _announce = MutableStateFlow(false)
  /** Say each song's name as it starts (headphones and car only). */
  val announce: StateFlow<Boolean> = _announce.asStateFlow()
  private val _conversation = MutableStateFlow(false)
  /** Turn the music down while someone talks to you (uses the microphone, like Noise boost). */
  val conversation: StateFlow<Boolean> = _conversation.asStateFlow()
  private val _bedtime = MutableStateFlow(false)
  /** Quieter from 10 PM to 6 AM. */
  val bedtime: StateFlow<Boolean> = _bedtime.asStateFlow()

  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences("storiq_hands_free", Context.MODE_PRIVATE)
    prefs = p
    _shake.value = p.getBoolean("shake", false)
    _faceDown.value = p.getBoolean("face_down", false)
    _announce.value = p.getBoolean("announce", false)
    _conversation.value = p.getBoolean("conversation", false)
    _bedtime.value = p.getBoolean("bedtime", false)
  }

  private fun save(key: String, on: Boolean) { prefs?.edit()?.putBoolean(key, on)?.apply() }

  fun setShake(context: Context, on: Boolean) { init(context); _shake.value = on; save("shake", on); Motion.update(context) }
  fun setFaceDown(context: Context, on: Boolean) { init(context); _faceDown.value = on; save("face_down", on); Motion.update(context) }
  fun setAnnounce(context: Context, on: Boolean) {
    init(context); _announce.value = on; save("announce", on)
    if (on) Announcer.warmUp(context)
  }
  fun setConversation(context: Context, on: Boolean) {
    init(context); _conversation.value = on; save("conversation", on)
    if (on) SmartVolume.ensureListening(context)
  }
  fun setBedtime(context: Context, on: Boolean) { init(context); _bedtime.value = on; save("bedtime", on) }

  /** Bedtime volume: 60 % from 10 PM to 6 AM, easing in over the first half hour. */
  fun bedtimeLevel(now: Long = System.currentTimeMillis()): Float {
    if (!_bedtime.value) return 1f
    val c = java.util.Calendar.getInstance().apply { timeInMillis = now }
    val h = c.get(java.util.Calendar.HOUR_OF_DAY)
    val m = c.get(java.util.Calendar.MINUTE)
    return when {
      h == 22 && m < 30 -> 1f - 0.4f * (m / 30f)
      h >= 22 || h < 6 -> 0.6f
      else -> 1f
    }
  }

  // ------------------------------------------------------------ headset button

  /**
   * The wired headset's button: 1 press play / pause, 2 next, 3 previous, hold to give a voice
   * command. (Some phones keep "hold" for Google Assistant; then use the mic button in the player.)
   */
  object Headset {
    private const val GAP_MS = 450L
    private val main = Handler(Looper.getMainLooper())
    private var presses = 0
    private var held = false
    private var player: Player? = null

    private val finish = Runnable {
      val p = player
      when (presses) {
        1 -> p?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } }
        2 -> p?.seekToNext()
        else -> if (presses >= 3) p?.seekToPrevious()
      }
      presses = 0
    }

    /** Returns true when the key was handled (the headset's play / hook button). */
    fun onKey(context: Context, player: Player, event: KeyEvent): Boolean {
      if (event.keyCode != KeyEvent.KEYCODE_HEADSETHOOK && event.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return false
      this.player = player
      // The session passes on key-downs only: each new one is a press, repeats mean the button is held.
      if (event.action != KeyEvent.ACTION_DOWN) return true
      if (event.repeatCount == 0 && !event.isLongPress) {
        held = false
        presses++
        main.removeCallbacks(finish)
        main.postDelayed(finish, GAP_MS)
      } else if (!held) {
        held = true
        presses = 0
        main.removeCallbacks(finish)
        VoiceCommands.listen(context.applicationContext, spoken = true)
      }
      return true
    }
  }

  // ------------------------------------------------------------ shake and face down

  /** Listens to the motion sensor only while music plays and one of the two gestures is on. */
  object Motion : SensorEventListener {
    private var sm: SensorManager? = null
    private var registered = false
    private var lastShakeAt = 0L
    private var shakeCount = 0
    private var firstShakeAt = 0L
    private var faceDownSince = 0L
    private var wasFaceUp = true
    private var lastAction = 0L

    fun update(context: Context) {
      val want = (_shake.value || _faceDown.value) && AudioHub.isPlayingNow
      val m = sm ?: (context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager).also { sm = it }
      if (want && !registered) {
        val acc = m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        registered = m.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME)
        wasFaceUp = true
        faceDownSince = 0L
      } else if (!want && registered) {
        m.unregisterListener(this)
        registered = false
      }
    }

    override fun onSensorChanged(e: SensorEvent) {
      val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
      val now = SystemClock.elapsedRealtime()
      if (now - lastAction < 1_500) return
      if (_shake.value) {
        val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        // Two strong jolts within a second: a deliberate shake, not a bump while walking.
        if (g > 2.6f && now - lastShakeAt > 150) {
          if (now - firstShakeAt > 1_000) { firstShakeAt = now; shakeCount = 0 }
          shakeCount++
          lastShakeAt = now
          if (shakeCount >= 2) {
            shakeCount = 0
            lastAction = now
            AudioHub.handsFreeNext()
            return
          }
        }
      }
      if (_faceDown.value) {
        val down = z < -8.5f && kotlin.math.abs(x) < 2.5f && kotlin.math.abs(y) < 2.5f
        if (z > 3f) { wasFaceUp = true; faceDownSince = 0L }
        if (down && wasFaceUp) {
          if (faceDownSince == 0L) faceDownSince = now
          else if (now - faceDownSince > 800) {
            wasFaceUp = false
            lastAction = now
            AudioHub.handsFreePause()
          }
        } else if (!down) faceDownSince = 0L
      }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
  }
}
