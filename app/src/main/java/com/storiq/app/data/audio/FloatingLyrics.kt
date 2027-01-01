package com.storiq.app.data.audio

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat
import java.io.File
import kotlin.math.abs

/**
 * Floating lyrics over other music apps (YouTube, YouTube Music, Spotify…): a small bubble with
 * the line being sung, in time with the song. What's playing and where comes from the apps' own
 * media sessions (the same details the lock screen shows), read with notification access; the
 * lyrics are looked up like StorIQ's own and kept on the phone. StorIQ's own player is skipped.
 */
object FloatingLyrics {
  private const val PREFS = "storiq_floating"

  fun isOn(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)

  fun setOn(context: Context, on: Boolean) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
    val running = service
    if (running != null) running.refresh()
    else if (on && hasNotificationAccess(context)) runCatching {
      NotificationListenerService.requestRebind(ComponentName(context, FloatingLyricsService::class.java))
    }
  }

  /** False in copies made to install from a file, which leave the service out (Play Protect blocks it there). */
  fun isAvailable(context: Context): Boolean = runCatching {
    context.packageManager.getServiceInfo(android.content.ComponentName(context, FloatingLyricsService::class.java), 0); true
  }.getOrDefault(false)

  fun hasNotificationAccess(context: Context) =
    NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

  fun canDrawOver(context: Context) = Settings.canDrawOverlays(context)

  @Volatile internal var service: FloatingLyricsService? = null

  /** What the lyrics lookup needs from another app's song. */
  internal data class Song(val app: String, val title: String, val artist: String, val album: String, val durationMs: Long) {
    val key get() = "$app|$title|$artist|${durationMs / 2000}"
  }

  // Lyrics found for other apps' songs, kept so a song is looked up once.
  private fun cacheFile(context: Context, s: Song) =
    File(File(context.filesDir, "float_lyrics").apply { mkdirs() }, YouTubeLyrics.md5Hex(s.key) + ".lrc")

  /** Lyrics for another app's song: kept ones, else looked up (YouTube titles are cleaned first). Blocking. */
  internal fun lookUp(context: Context, s: Song): Lyrics? {
    val f = cacheFile(context, s)
    if (f.exists()) return LyricsReader.parse(f.readText().takeIf { it.isNotBlank() }, "floating")
    val sec = (s.durationMs / 1000).toInt()
    val text = if (s.app == "com.google.android.youtube" || s.app.contains("youtube") && s.album.isBlank()) {
      val lang = YouTubeLyrics.videoLanguage(s.title, s.artist) ?: YouTubeLyrics.usualLanguage(context)
      val found = YouTubeLyrics.search(s.title, s.artist, sec, lang) ?: return null // offline: try again later
      YouTubeLyrics.best(found, sec, lang)?.let { it.synced ?: it.plain }
    } else {
      val lang = YouTubeLyrics.namedLanguage("${s.title} ${s.album} ${s.artist}")
        ?: YouTubeLyrics.scriptOf(s.title)?.takeIf { it != "latin" } ?: YouTubeLyrics.usualLanguage(context)
      LyricsStore.fetchOnline(s.title, s.artist, s.album, s.durationMs, lang)
    }
    runCatching { f.writeText(text.orEmpty()) } // an empty file: looked up, nothing found
    return LyricsReader.parse(text, "floating")
  }
}

/** Notification access brings StorIQ the media sessions; the bubble itself is a small overlay window. */
class FloatingLyricsService : NotificationListenerService() {
  private val main = Handler(Looper.getMainLooper())
  private var sessions: MediaSessionManager? = null
  private var controller: MediaController? = null
  private var song: FloatingLyrics.Song? = null
  private var lyrics: Lyrics? = null
  private var hiddenFor: String? = null
  private var bubble: LinearLayout? = null
  private var lineView: TextView? = null
  private var nextView: TextView? = null
  private var shownLine = Int.MIN_VALUE
  private val lookups = java.util.concurrent.Executors.newSingleThreadExecutor()

  private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list -> pick(list.orEmpty()) }

  private val callback = object : MediaController.Callback() {
    override fun onMetadataChanged(metadata: MediaMetadata?) = songChanged()
    override fun onPlaybackStateChanged(state: PlaybackState?) { if (state?.state == PlaybackState.STATE_PLAYING) songChanged(); tick() }
    override fun onSessionDestroyed() { main.post { pick(currentSessions()) } }
  }

  private val ticker = object : Runnable {
    override fun run() {
      tick()
      main.postDelayed(this, 200)
    }
  }

  override fun onListenerConnected() {
    FloatingLyrics.service = this
    refresh()
  }

  override fun onListenerDisconnected() {
    stopWatching()
    if (FloatingLyrics.service === this) FloatingLyrics.service = null
  }

  override fun onDestroy() {
    stopWatching()
    lookups.shutdownNow()
    if (FloatingLyrics.service === this) FloatingLyrics.service = null
    super.onDestroy()
  }

  /** Turned on or off in StorIQ. */
  fun refresh() = main.post {
    if (FloatingLyrics.isOn(this) && FloatingLyrics.canDrawOver(this)) startWatching() else stopWatching()
  }

  private fun currentSessions(): List<MediaController> =
    runCatching { sessions?.getActiveSessions(ComponentName(this, FloatingLyricsService::class.java)) }.getOrNull().orEmpty()

  private fun startWatching() {
    if (sessions != null) return
    val msm = getSystemService(MediaSessionManager::class.java) ?: return
    sessions = msm
    runCatching { msm.addOnActiveSessionsChangedListener(sessionsChanged, ComponentName(this, FloatingLyricsService::class.java), main) }
      .onFailure { Log.w(TAG, "No media sessions", it); sessions = null; return }
    pick(currentSessions())
    main.removeCallbacks(ticker)
    main.post(ticker)
  }

  private fun stopWatching() {
    main.removeCallbacks(ticker)
    runCatching { sessions?.removeOnActiveSessionsChangedListener(sessionsChanged) }
    sessions = null
    controller?.unregisterCallback(callback)
    controller = null
    song = null
    lyrics = null
    removeBubble()
  }

  /** The app playing now (not StorIQ itself, which shows its own lyrics). */
  private fun pick(list: List<MediaController>) {
    val others = list.filter { it.packageName != packageName && !it.packageName.startsWith("com.storiq.app") }
    val chosen = others.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: others.firstOrNull()
    if (chosen?.sessionToken == controller?.sessionToken) return
    controller?.unregisterCallback(callback)
    controller = chosen
    chosen?.registerCallback(callback, main)
    songChanged()
  }

  private fun songChanged() {
    val c = controller
    val m = c?.metadata
    if (c == null || m == null) { song = null; lyrics = null; removeBubble(); return }
    val s = FloatingLyrics.Song(
      c.packageName,
      m.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().ifBlank { m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty() },
      m.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty().ifBlank { m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty() },
      m.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
      m.getLong(MediaMetadata.METADATA_KEY_DURATION)
    )
    if (s.title.isBlank() || s.key == song?.key) return
    song = s
    lyrics = null
    shownLine = Int.MIN_VALUE
    hiddenFor = hiddenFor?.takeIf { it == s.key }
    removeBubble()
    lookups.execute {
      val found = runCatching { FloatingLyrics.lookUp(this, s) }.onFailure { Log.w(TAG, "Lookup failed", it) }.getOrNull()
      main.post { if (song?.key == s.key) { lyrics = found; tick() } }
    }
  }

  /** Where the other app's song is now, from its last reported position and speed. */
  private fun positionNow(state: PlaybackState): Long {
    if (state.state != PlaybackState.STATE_PLAYING) return state.position
    val since = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
    return state.position + (since * state.playbackSpeed).toLong()
  }

  private fun tick() {
    val l = lyrics
    val s = song
    val state = controller?.playbackState
    if (l == null || s == null || state == null || !l.synced || hiddenFor == s.key || !FloatingLyrics.canDrawOver(this)) {
      if (l == null || hiddenFor == s?.key) removeBubble()
      return
    }
    val playing = state.state == PlaybackState.STATE_PLAYING
    ensureBubble()
    bubble?.alpha = if (playing) 1f else 0.55f
    val i = l.indexAt(positionNow(state))
    if (i == shownLine) return
    shownLine = i
    lineView?.text = l.lines.getOrNull(i)?.text?.ifBlank { "♪" } ?: "♪  ${s.title}"
    nextView?.text = l.lines.getOrNull(i + 1)?.text.orEmpty()
    nextView?.visibility = if (nextView?.text.isNullOrBlank()) View.GONE else View.VISIBLE
  }

  private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

  @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
  private fun ensureBubble() {
    if (bubble != null) return
    val wm = getSystemService(WindowManager::class.java) ?: return
    val width = (resources.displayMetrics.widthPixels * 0.9f).toInt()
    val box = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dp(14f), dp(8f), dp(14f), dp(10f))
      background = GradientDrawable().apply { cornerRadius = dp(16f).toFloat(); setColor(0xD9121212.toInt()) }
    }
    val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val label = TextView(this).apply {
      text = "♪ StorIQ lyrics"; setTextColor(0x99FFFFFF.toInt()); textSize = 10f
      layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val close = TextView(this).apply {
      text = "✕"; setTextColor(0xCCFFFFFF.toInt()); textSize = 14f; setPadding(dp(10f), 0, 0, 0)
      contentDescription = "Hide the lyrics for this song"
      setOnClickListener { hiddenFor = song?.key; removeBubble() }
    }
    top.addView(label); top.addView(close)
    val line = TextView(this).apply {
      setTextColor(0xFFFFFFFF.toInt()); textSize = 16f; typeface = Typeface.DEFAULT_BOLD
      gravity = Gravity.CENTER_HORIZONTAL; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    }
    val next = TextView(this).apply {
      setTextColor(0x99FFFFFF.toInt()); textSize = 13f; gravity = Gravity.CENTER_HORIZONTAL
      maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(2f), 0, 0)
    }
    box.addView(top); box.addView(line); box.addView(next)
    val params = WindowManager.LayoutParams(
      width, WindowManager.LayoutParams.WRAP_CONTENT,
      WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
      PixelFormat.TRANSLUCENT
    ).apply {
      gravity = Gravity.TOP or Gravity.START
      x = (resources.displayMetrics.widthPixels - width) / 2
      y = getSharedPreferences("storiq_floating", MODE_PRIVATE).getInt("y", (resources.displayMetrics.heightPixels * 0.62f).toInt())
    }
    // Drag it anywhere; where it's left is remembered.
    var downY = 0f; var startY = 0; var downX = 0f; var startX = 0
    box.setOnTouchListener { v, e ->
      when (e.action) {
        MotionEvent.ACTION_DOWN -> { downY = e.rawY; startY = params.y; downX = e.rawX; startX = params.x; true }
        MotionEvent.ACTION_MOVE -> {
          params.y = (startY + (e.rawY - downY)).toInt().coerceIn(0, resources.displayMetrics.heightPixels - v.height)
          params.x = (startX + (e.rawX - downX)).toInt()
          runCatching { wm.updateViewLayout(v, params) }
          true
        }
        MotionEvent.ACTION_UP -> {
          getSharedPreferences("storiq_floating", MODE_PRIVATE).edit().putInt("y", params.y).apply()
          if (abs(e.rawY - downY) < 10 && abs(e.rawX - downX) < 10) v.performClick()
          true
        }
        else -> false
      }
    }
    runCatching { wm.addView(box, params) }.onFailure { Log.w(TAG, "Couldn't show the bubble", it); return }
    bubble = box; lineView = line; nextView = next
    shownLine = Int.MIN_VALUE
  }

  private fun removeBubble() {
    val b = bubble ?: return
    runCatching { getSystemService(WindowManager::class.java)?.removeView(b) }
    bubble = null; lineView = null; nextView = null
    shownLine = Int.MIN_VALUE
  }

  companion object { private const val TAG = "StorIQFloating" }
}
