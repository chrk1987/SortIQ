package com.storiq.app.data.audio

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single place the UI talks to for music. The player itself lives in [PlaybackService] so it keeps
 * playing in the background with a notification; screens control it through a [MediaController]
 * and read effects / spectrum / sleep timer from here (same process).
 */
object AudioHub {
  private const val TAG = "StorIQAudio"
  /** Files at least this long remember where you stopped (audiobooks, long mixes, recordings). */
  private const val RESUME_MIN_MS = 10 * 60_000L
  /** ~7 s of analyser frames; far more than the player ever decodes ahead. */
  private const val MAX_FRAMES = 600

  private val _controller = MutableStateFlow<MediaController?>(null)
  val controller: StateFlow<MediaController?> = _controller.asStateFlow()

  /** The files behind the current queue, for album art and details. */
  private val _queue = MutableStateFlow<List<FileItem>>(emptyList())
  val queue: StateFlow<List<FileItem>> = _queue.asStateFlow()

  private val _spectrum = MutableStateFlow(Spectrum.EMPTY)
  val spectrum: StateFlow<Spectrum> = _spectrum.asStateFlow()

  /** >0: pause at this wall-clock time; -1: at the end of the current song; 0: off. */
  private val _sleepAt = MutableStateFlow(0L)
  val sleepAt: StateFlow<Long> = _sleepAt.asStateFlow()

  /** Position a long file was resumed from (ms), shown briefly by the player; 0 = none. */
  private val _resumedFrom = MutableStateFlow(0L)
  val resumedFrom: StateFlow<Long> = _resumedFrom.asStateFlow()

  /** Lyrics of the current song (embedded or from a .lrc file beside it); null when none. */
  private val _lyrics = MutableStateFlow<Lyrics?>(null)
  val lyrics: StateFlow<Lyrics?> = _lyrics.asStateFlow()
  /** Online lookup state for the current song's lyrics. */
  enum class LyricsLookup { IDLE, SEARCHING, NOT_FOUND, OFFLINE }
  private val _lyricsLookup = MutableStateFlow(LyricsLookup.IDLE)
  val lyricsLookup: StateFlow<LyricsLookup> = _lyricsLookup.asStateFlow()

  private var appContext: Context? = null
  private val lyricsThread = java.util.concurrent.Executors.newSingleThreadExecutor()

  private val _muted = MutableStateFlow(false)
  val muted: StateFlow<Boolean> = _muted.asStateFlow()

  /** Fade between songs, in seconds (0 = off): the old song fades out and the next fades in. */
  private val _fadeSec = MutableStateFlow(0)
  val fadeSec: StateFlow<Int> = _fadeSec.asStateFlow()
  private var fadingIn = false
  val FADE_CHOICES = listOf(0, 3, 6, 10)

  /** Crossfade: the next song starts under the end of this one (true), or plays after it fades out (false). */
  private val _overlap = MutableStateFlow(false)
  val overlap: StateFlow<Boolean> = _overlap.asStateFlow()

  fun setFade(context: Context, seconds: Int, overlap: Boolean = _overlap.value) {
    _fadeSec.value = seconds
    _overlap.value = overlap && seconds > 0
    context.getSharedPreferences("storiq_audio_fade", Context.MODE_PRIVATE).edit().putInt("sec", seconds).putBoolean("overlap", overlap).apply()
    if (seconds == 0 || !overlap) Crossfade.cancel()
    if (seconds == 0) { fadingIn = false; applyVolume(1f) }
  }

  /**
   * True crossfade: a second, plain player starts the next song quietly while this one fades out;
   * when this player moves on to that song it jumps to the same spot and takes over, then the
   * helper stops. The next song's sound settings apply once the main player has it (a second or so).
   */
  private object Crossfade {
    private var helper: ExoPlayer? = null
    /** Song the helper is playing, and when the main player took it over (0: not yet). */
    private var helperId: String? = null
    private var handoffAt = 0L

    val active get() = helper != null
    val handingOver get() = handoffAt != 0L

    fun start(context: Context, p: ExoPlayer) {
      if (helper != null) return
      val nextIndex = p.nextMediaItemIndex.takeIf { it != androidx.media3.common.C.INDEX_UNSET } ?: return
      val item = p.getMediaItemAt(nextIndex)
      if (item.mediaId == p.currentMediaItem?.mediaId) return // repeating one song
      val h = ExoPlayer.Builder(context.applicationContext)
        // No audio focus: taking it would pause the main player.
        .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
        .build()
      h.volume = 0f
      h.setMediaItem(item)
      h.playbackParameters = androidx.media3.common.PlaybackParameters(p.playbackParameters.speed, SoundLab.loadKey(item.mediaId))
      h.prepare()
      h.play()
      helper = h
      helperId = item.mediaId
      handoffAt = 0L
      Log.i(TAG, "Crossfade: next song starts underneath")
    }

    /** Volume of the helper while this song fades out ([out] 1 → 0). */
    fun mix(out: Float, muted: Boolean) {
      val h = helper ?: return
      if (handoffAt == 0L) h.volume = if (muted) 0f else (1f - out).let { it * it * (3 - 2 * it) }
    }

    /** The main player moved to [id]: true when it's the helper's song, which then hands over. */
    fun onTransition(p: ExoPlayer, id: String?, natural: Boolean): Boolean {
      val h = helper ?: return false
      if (!natural || id != helperId) { cancel(); return false }
      // Seeking takes a moment: aim a little ahead so both are at the same place when it plays.
      p.seekTo(h.currentPosition + 250)
      handoffAt = SystemClock.elapsedRealtime()
      return true
    }

    /** Called by the ticker: once the main player plays the song again, the helper bows out. */
    fun tick(p: ExoPlayer, muted: Boolean): Boolean {
      val h = helper ?: return false
      if (handoffAt == 0L) return false
      val ready = p.playbackState == Player.STATE_READY && p.isPlaying && SystemClock.elapsedRealtime() - handoffAt > 300
      if (ready || SystemClock.elapsedRealtime() - handoffAt > 4_000) {
        cancel()
        return false
      }
      h.volume = if (muted) 0f else 1f
      return true // still handing over: keep the main player silent
    }

    fun pause() { helper?.pause() }
    fun resume() { helper?.play() }

    fun cancel() {
      helper?.let { runCatching { it.stop(); it.release() } }
      helper = null
      helperId = null
      handoffAt = 0L
    }
  }

  private fun applyVolume(level: Float) {
    player?.volume = if (_muted.value) 0f else level
  }

  /** Volume for the fade: down over the last seconds before the next song, up over its first seconds. */
  private fun fadeLevel(p: ExoPlayer): Float {
    val fadeMs = _fadeSec.value * 1000L
    if (fadeMs <= 0 || p.duration <= 0) return 1f
    val pos = p.currentPosition
    val left = p.duration - pos
    if (left < fadeMs) straightOn = playsStraightOn(p)
    val out = if (p.hasNextMediaItem() && !p.pauseAtEndOfMediaItems && p.repeatMode != Player.REPEAT_MODE_ONE && left < fadeMs && !playsStraightOn(p)) left.toFloat() / fadeMs else 1f
    if (_overlap.value && out < 1f) {
      appContext?.let { Crossfade.start(it, p) }
      Crossfade.mix(out.coerceIn(0f, 1f), _muted.value)
    } else if (Crossfade.active && !Crossfade.handingOver) Crossfade.cancel() // seeked back out of the fade
    val inn = if (fadingIn && pos < fadeMs) pos.toFloat() / fadeMs else { fadingIn = false; 1f }
    val f = minOf(out, inn).coerceIn(0f, 1f)
    return f * f * (3 - 2 * f) // smooth curve: no sudden drop at the start or end
  }

  /**
   * The next song carries straight on from this one: same album, and this one ends with the music
   * still going (a live concert or film jukebox cut into tracks). No fade between them.
   */
  private fun playsStraightOn(p: ExoPlayer): Boolean {
    if (!Gapless.endsMidMusic(p.currentMediaItem?.mediaId)) return false
    val album = p.currentMediaItem?.mediaMetadata?.albumTitle?.toString()?.takeIf { it.isNotBlank() } ?: return false
    val next = p.nextMediaItemIndex.takeIf { it != androidx.media3.common.C.INDEX_UNSET } ?: return false
    return p.getMediaItemAt(next).mediaMetadata.albumTitle?.toString() == album
  }
  private var straightOn = false

  /** Auto volume + Noise boost for music, applied through the effects' loudness enhancer. */
  val leveler = SmartVolume.Leveler { mb -> effects?.setExtraGain(mb) }

  /** Read by the noise listener's thread. */
  @Volatile var isPlayingNow = false
    private set

  @Volatile var effects: AudioEffects? = null
    private set
  private var player: ExoPlayer? = null
  private var prefs: SharedPreferences? = null
  private var future: ListenableFuture<MediaController>? = null
  private val pending = mutableListOf<(MediaController) -> Unit>()
  private val main = Handler(Looper.getMainLooper())

  // ------------------------------------------------------------ service side

  // ---- LED sync -----------------------------------------------------------------------------
  // The analyser sees audio when it is decoded, which is ahead of the speaker and comes in bursts.
  // Frames are queued with their media time and shown on each screen refresh only once the player's
  // own position (what you actually hear) reaches them.

  private class Frame(val gen: Int, val us: Long, val s: Spectrum)
  /** Media position (ms) of a flush generation's first sample, within the item counted by [serial]. */
  private class Anchor(val ms: Long, val serial: Int)

  private val frames = ArrayDeque<Frame>()
  private val anchors = LinkedHashMap<Int, Anchor>()
  private var serial = 0
  private var lastJumpAt = 0L
  private var itemDurationMs = 0L
  private var leadUs = 350_000L

  /** Receives the analyser's output on the playback thread. */
  internal val tap = object : SpectrumAnalyzer.Listener {
    override fun onFrame(spectrum: Spectrum, gen: Int, audioUs: Long, frameSec: Float) {
      leveler.feed(spectrum.rmsDb, frameSec)
      synchronized(frames) {
        frames.addLast(Frame(gen, audioUs, spectrum))
        while (frames.size > MAX_FRAMES) frames.removeFirst()
      }
    }
    override fun onFlush(gen: Int) { main.post { anchorFlush(gen) } }
  }

  private fun anchorFlush(gen: Int) {
    val p = player ?: return
    // After a seek / new song the new audio starts at the current position. A flush during steady
    // playback is the next song being queued gaplessly: it starts at 0 once that song begins.
    val jump = !p.isPlaying || SystemClock.elapsedRealtime() - lastJumpAt < 2_000
    anchors[gen] = if (jump) Anchor(p.currentPosition, serial) else Anchor(0L, serial + 1)
    while (anchors.size > 16) anchors.remove(anchors.keys.first())
  }

  private fun pick(p: ExoPlayer): Spectrum {
    val pos = p.currentPosition
    val gen = anchors.entries.reversed().firstOrNull { it.value.serial == serial && it.value.ms <= pos + 50 }?.key
    synchronized(frames) {
      if (gen != null) {
        val t = (pos - anchors.getValue(gen).ms) * 1000
        var best: Frame? = null
        var newest = Long.MIN_VALUE
        for (f in frames) if (f.gen == gen) {
          if (f.us <= t) best = f
          if (f.us > newest) newest = f.us
        }
        val b = best ?: return Spectrum.EMPTY // just seeked: the new audio hasn't started yet
        val lead = newest - t
        if (lead in 0..2_000_000) leadUs = (leadUs * 7 + lead) / 8
        frames.removeAll { it.gen < gen || (it.gen == gen && it.us < b.us - 50_000) }
        return b.s
      }
      // Unusual stream change we couldn't place: fall back to the measured decode-ahead time.
      val last = frames.lastOrNull() ?: return Spectrum.EMPTY
      val t = last.us - leadUs
      return frames.lastOrNull { it.gen == last.gen && it.us <= t }?.s ?: Spectrum.EMPTY
    }
  }

  private val pump = object : Choreographer.FrameCallback {
    override fun doFrame(frameTimeNanos: Long) {
      val p = player ?: return
      if (!p.isPlaying) return
      _spectrum.value = pick(p)
      Choreographer.getInstance().postFrameCallback(this)
    }
  }

  private var wasRising = false
  private var duck = 1f
  private var wasDucking = false

  private var volumeTicks = 0

  private val ticker = object : Runnable {
    private var last = 0L
    override fun run() {
      val now = SystemClock.elapsedRealtime()
      val dt = if (last == 0L) 0.1f else ((now - last) / 1000f).coerceIn(0f, 0.5f)
      last = now
      player?.let { if (it.duration > 0) itemDurationMs = it.duration }
      leveler.tick(dt)
      if (++volumeTicks % 10 == 0) appContext?.let { c ->
        (c.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.let { am ->
          val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
          val v = am.getStreamVolume(AudioManager.STREAM_MUSIC)
          SoundLab.volume = v / max.toFloat()
          rememberDeviceVolume(v)
        }
      }
      player?.let { p ->
        // Keep playing similar songs: near the end of the queue, add some like the last ones.
        if (SmartQueue.shouldExtend(
            p.currentMediaItem?.mediaId,
            !p.hasNextMediaItem() && p.repeatMode == Player.REPEAT_MODE_OFF && _queue.value.size == p.mediaItemCount,
            p.duration - p.currentPosition
          )) {
          val q = _queue.value
          Thread({
            val more = SmartQueue.pick(q).orEmpty()
            if (more.isNotEmpty()) main.post {
              val pl = player ?: return@post
              if (_queue.value.size != pl.mediaItemCount) return@post
              pl.addMediaItems(more.map { it.toMediaItem() })
              _queue.value = _queue.value + more
            }
          }, "StorIQ-smartqueue").start()
        }
        val sleep = sleepLevel(p)
        // Dips: while a song name or reply is spoken, while you give a voice command, while someone
        // talks to you; and bedtime's quieter level.
        val target = minOf(
          if (Announcer.speaking) 0.3f else 1f,
          if (VoiceCommands.listening) 0.15f else 1f,
          if (SmartVolume.talking.value) 0.3f else 1f
        ) * HandsFree.bedtimeLevel()
        duck += (target - duck) * (if (target < duck) 0.35f else 0.12f)
        if (kotlin.math.abs(target - duck) < 0.005f) duck = target
        val ducking = duck < 0.999f
        val rising = riseMs > 0
        if (Crossfade.tick(p, _muted.value)) applyVolume(0f)
        else if (_fadeSec.value > 0 || sleep < 1f || sleepFading || ducking || wasDucking || rising || wasRising) applyVolume(fadeLevel(p) * sleep * duck * riseLevel(p))
        wasRising = rising
        wasDucking = ducking
        sleepFading = sleep < 1f
      }
      val fx = effects
      HearingCare.tick(
        dt, player?.isPlaying == true, leveler.recentDb,
        leveler.appliedDb + (if (fx?.enabled == true) fx.loudGain / 100f else 0f) + maxOf(0f, ToneControl.bass.value, ToneControl.treble.value) * 0.4f,
        _muted.value
      )
      player?.let { p ->
        countPlay(p)
        checkLoop(p)
        refreshLook()
      }
      if (player?.isPlaying == true) main.postDelayed(this, 100) else last = 0L
    }
  }

  internal fun attach(context: Context, p: ExoPlayer) {
    player = p
    appContext = context.applicationContext
    effects = AudioEffects(context, p.audioSessionId)
    SmartVolume.init(context)
    ToneControl.init(context)
    HearingCare.init(context)
    watchRoute(context)
    p.volume = if (_muted.value) 0f else 1f
    context.getSharedPreferences("storiq_audio_fade", Context.MODE_PRIVATE).let { sp ->
      _fadeSec.value = sp.getInt("sec", 0)
      _overlap.value = sp.getBoolean("overlap", false) && _fadeSec.value > 0
    }
    prefs = context.getSharedPreferences("storiq_audio_resume", Context.MODE_PRIVATE)
    optionPrefs = context.getSharedPreferences(OPTIONS, Context.MODE_PRIVATE)
    _playOnConnect.value = optionPrefs?.getBoolean("play_on_connect", false) == true
    _finishSong.value = optionPrefs?.getBoolean("sleep_finish_song", false) == true
    _skipSilence.value = optionPrefs?.getBoolean("skip_silence", false) == true
    _car.value = optionPrefs?.let { o ->
      val d = o.getString("car_device", null); val l = o.getString("car_playlist", null)
      if (d != null && l != null) d to l else null
    }
    SmartQueue.init(context)
    _lyricsScript.value = optionPrefs?.getInt("lyrics_script", 0) ?: 0
    _lyricsLetters.value = optionPrefs?.getString("lyrics_letters", null)?.takeIf { it in Transliteration.LETTERS } ?: Transliteration.LATIN
    _lyricsOnLock.value = optionPrefs?.getBoolean("lyrics_on_lock", true) != false
    _meaningOnLock.value = optionPrefs?.getBoolean("meaning_on_lock", false) == true
    MusicLibrary.init(context)
    LyricsMeaning.init(context)
    Loudness.init(context)
    HandsFree.init(context)
    ScreenCare.init(context)
    SoundLab.init(context)
    if (SoundLab.auto.value) { SmartQueue.want(context); tuneSound(context, p.currentMediaItem) }
    Ambience.init(context)
    p.playbackParameters = androidx.media3.common.PlaybackParameters(p.playbackParameters.speed, SoundLab.loadKey(p.currentMediaItem?.mediaId))
    if (HandsFree.announce.value) Announcer.warmUp(context)
    lookId = null
    p.currentMediaItem?.mediaId?.let { loadCover(it) }
    offsetPrefs = context.getSharedPreferences("storiq_lyrics_offset", Context.MODE_PRIVATE)
    loadLyricsOffset(p.currentMediaItem?.mediaId)
    lastPrefs = context.getSharedPreferences("storiq_audio_last", Context.MODE_PRIVATE)
    p.addListener(object : Player.Listener {
      override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) saveLastQueue()
      }
      override fun onPlaybackStateChanged(state: Int) {
        if (state == Player.STATE_READY) applyBookMode(p)
      }
      override fun onIsPlayingChanged(isPlaying: Boolean) {
        isPlayingNow = isPlaying
        if (isPlaying) Crossfade.resume() else if (p.playbackState != Player.STATE_BUFFERING) Crossfade.pause()
        Ambience.onMusic(isPlaying)
        HandsFree.Motion.update(context)
        PlayerWidget.refresh(context)
        savePosition()
        saveLastPlace()
        val chor = Choreographer.getInstance()
        chor.removeFrameCallback(pump)
        main.removeCallbacks(ticker)
        if (isPlaying) {
          chor.postFrameCallback(pump)
          main.post(ticker)
        } else _spectrum.value = Spectrum.EMPTY
      }
      override fun onTracksChanged(tracks: androidx.media3.common.Tracks) = loadLyrics(p, tracks)
      override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
          lastJumpAt = SystemClock.elapsedRealtime()
        }
      }
      override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Each song plays in the key you last chose for it.
        val pitch = SoundLab.loadKey(mediaItem?.mediaId)
        if (p.playbackParameters.pitch != pitch) p.playbackParameters = androidx.media3.common.PlaybackParameters(p.playbackParameters.speed, pitch)
        // Only the song's details changed (lyric line / cover on the lock screen): not a new song.
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && mediaItem?.mediaId != null && mediaItem.mediaId == shownId) return
        // Remember how loud the song just heard was (for quiet songs and a quick Auto volume next time).
        shownId?.let { prev -> Loudness.record(prev, leveler.measuredDb()) }
        if (mediaItem?.mediaId != shownId) _loop.value = null
        shownId = mediaItem?.mediaId
        countedPlay = false
        _cover.value = null
        mediaItem?.mediaId?.let { loadCover(it) }
        val natural = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        if (natural && anchors.values.none { it.serial == serial + 1 }) {
          // Same audio stream carried on into the next song without a flush: shift its anchor.
          anchors.keys.lastOrNull()?.let { g ->
            anchors[g]?.let { a -> anchors[g] = Anchor(a.ms - itemDurationMs, serial + 1) }
          }
        }
        serial++
        PlayerWidget.refresh(context)
        saveLastPlace()
        // Crossfade: the helper already plays this song; the main player catches up and takes over.
        val handing = Crossfade.onTransition(p, mediaItem?.mediaId, natural)
        // Fade the new song in when the previous one faded out by itself (not when it carried
        // straight on, gapless, from the one before).
        fadingIn = natural && _fadeSec.value > 0 && !handing && !straightOn
        straightOn = false
        Gapless.check(context, mediaItem?.mediaId, mediaItem?.localConfiguration?.uri)
        tuneSound(context, mediaItem)
        applyBookMode(p)
        if (handing) applyVolume(0f)
        else if (_fadeSec.value > 0) applyVolume(if (fadingIn) 0f else 1f)
        if (!natural) lastJumpAt = SystemClock.elapsedRealtime()
        leveler.newTrack(Loudness.level(mediaItem?.mediaId))
        // A small memory about this song, shown for a few seconds.
        _memory.value = MusicLibrary.memoryFor(mediaItem?.mediaId)
        main.removeCallbacks(clearMemory)
        if (_memory.value != null) main.postDelayed(clearMemory, 9_000)
        _lyrics.value = null
        _lyricsLookup.value = LyricsLookup.IDLE
        loadLyricsOffset(mediaItem?.mediaId)
        _resumedFrom.value = 0L
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) main.post { resumeIfSaved() }
        main.post { refreshLook() }
        // "Priyuraali, from Aaha" in your ears (not out of the phone's speaker).
        if (HandsFree.announce.value && !_onSpeaker.value && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
          val id = mediaItem?.mediaId
          main.postDelayed({
            val song = _queue.value.firstOrNull { it.id == id }
            if (song != null && player?.currentMediaItem?.mediaId == id && player?.isPlaying == true) Announcer.announceSong(context, song)
          }, 800)
        }
      }
      override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        // The song's file is gone (deleted elsewhere): drop it and carry on with the next one.
        val missing = error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
          error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NO_PERMISSION
        val id = p.currentMediaItem?.mediaId ?: return
        if (missing) main.post {
          val keepPlaying = p.playWhenReady
          removeFromQueue(setOf(id))
          if (p.mediaItemCount > 0) {
            p.prepare()
            p.playWhenReady = keepPlaying
          }
        }
      }
      override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
          p.pauseAtEndOfMediaItems = false
          _sleepAt.value = 0L
          restoreAfterSleep()
        }
      }
    })
    main.post(saver)
  }

  internal fun detach() {
    Choreographer.getInstance().removeFrameCallback(pump)
    main.removeCallbacks(ticker)
    isPlayingNow = false
    synchronized(frames) { frames.clear() }
    anchors.clear()
    main.removeCallbacks(saver)
    main.removeCallbacks(sleepRunnable)
    main.removeCallbacks(resumeOnConnect)
    main.removeCallbacks(restoreDeviceVolume)
    Crossfade.cancel()
    shownId?.let { prev -> Loudness.record(prev, leveler.measuredDb()) }
    sleepFading = false
    savePosition()
    saveLastPlace()
    player?.let { restoreLook(it) }
    lookId = null
    shownId = null
    _cover.value = null
    unwatchRoute()
    appContext?.let { HandsFree.Motion.update(it) }
    Announcer.shutdown()
    PartyQueue.stop()
    VoiceCommands.stop()
    effects?.release()
    effects = null
    player = null
    appContext?.let { PlayerWidget.refresh(it) }
    _lyrics.value = null
    _spectrum.value = Spectrum.EMPTY
    _sleepAt.value = 0L
  }

  /** Prefers a synced .lrc beside the file, then lyrics embedded in its tags. */
  @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
  private fun loadLyrics(p: ExoPlayer, tracks: androidx.media3.common.Tracks) {
    val id = p.currentMediaItem?.mediaId ?: return
    val uri = p.currentMediaItem?.localConfiguration?.uri
    val embedded = tracks.groups.firstNotNullOfOrNull { g ->
      (0 until g.length).firstNotNullOfOrNull { LyricsReader.fromMetadata(g.getTrackFormat(it).metadata) }
    }
    val ctx = appContext
    lyricsThread.execute {
      // Lyrics the user added (online, pasted, imported) win over everything else.
      val song = queueItem(id)
      val saved = ctx?.let { c -> song?.let { LyricsStore.loadForSong(c, it) } ?: LyricsStore.load(c, id) }
      val lrc = if (saved == null && ctx != null && uri != null) LyricsReader.sidecar(ctx, uri) else null
      val found = LyricsReader.parse(saved, "saved lyrics")
        ?: LyricsReader.parse(lrc, ".lrc file")?.takeIf { it.synced }
        ?: LyricsReader.parse(embedded, "song file")
        ?: LyricsReader.parse(lrc, ".lrc file")
      // Meanings translated before (kept on the phone), for the lock screen.
      val meanings = if (found != null && ctx != null && _meaningOnLock.value && LyricsMeaning.on.value) runCatching {
        val texts = found.lines.map { it.text }
        val to = LyricsMeaning.target.value
        val from = LyricsMeaning.fromFor(ctx, id)
        if (from.startsWith("latin:") || LyricsMeaning.sourceOf(texts, to, from) == null) null else LyricsMeaning.cached(ctx, texts, to)
      }.getOrNull() else null
      main.post {
        if (player?.currentMediaItem?.mediaId == id) {
          _lyrics.value = found
          meaningFor = if (meanings != null) found else null; meaningLines = meanings
          lineKey = ""
          refreshLook()
        }
      }
    }
  }

  private fun queueItem(id: String): FileItem? = _queue.value.firstOrNull { it.id == id }

  private fun currentSong(): FileItem? {
    val id = player?.currentMediaItem?.mediaId ?: _controller.value?.currentMediaItem?.mediaId ?: return null
    return _queue.value.firstOrNull { it.id == id }
  }

  /** Looks the current song up online (LRCLIB) and saves what it finds for next time. */
  fun findLyricsOnline() {
    val ctx = appContext ?: return
    val song = currentSong() ?: return
    if (_lyricsLookup.value == LyricsLookup.SEARCHING) return
    _lyricsLookup.value = LyricsLookup.SEARCHING
    lyricsThread.execute {
      val (online, parsed) = fetchAndSave(ctx, song)
      main.post {
        if (currentSong()?.id != song.id) return@post
        if (parsed != null) {
          _lyrics.value = parsed
          _lyricsLookup.value = LyricsLookup.IDLE
        } else {
          _lyricsLookup.value = if (online == null && !isOnline(ctx)) LyricsLookup.OFFLINE else LyricsLookup.NOT_FOUND
        }
      }
    }
  }

  /** Looks [song] up online and keeps what it finds. Runs on [lyricsThread] (one network user at a time). */
  private fun fetchAndSave(ctx: Context, song: FileItem): Pair<String?, Lyrics?> {
    LyricsStore.beginFetch()
    val online = runCatching { LyricsStore.fetchOnline(song.songTitle, song.songArtist, song.songAlbum, song.durationMs, YouTubeLyrics.songLanguage(ctx, song)) }.getOrNull()
    // Found only as "the film's song of the same length": said so, in case it's the wrong one.
    val parsed = LyricsReader.parse(online, if (LyricsStore.filmMatched) "online (LRCLIB, the film's song of the same length)" else "online (LRCLIB)")
    if (parsed != null) LyricsStore.saveForSong(ctx, song, online!!)
    return online to parsed
  }

  // ---- lyrics kept for offline: favourites and playlist songs fetched ahead of time

  /** Progress of "Save lyrics for offline": songs done, songs in all, lyrics found; null when idle. */
  data class OfflineLyrics(val done: Int, val total: Int, val found: Int, val already: Int, val finished: Boolean = false, val offline: Boolean = false)
  private val _offlineLyrics = MutableStateFlow<OfflineLyrics?>(null)
  val offlineLyrics: StateFlow<OfflineLyrics?> = _offlineLyrics.asStateFlow()
  @Volatile private var offlineStop = false

  /**
   * Fetches lyrics for [songs] that have none saved yet, one after another (a short pause between
   * songs keeps it gentle on the free lyrics service). Songs with lyrics in the file are skipped.
   */
  fun saveLyricsForOffline(context: Context, songs: List<FileItem>) {
    if (_offlineLyrics.value?.finished == false) return
    val ctx = context.applicationContext
    appContext = appContext ?: ctx
    offlineStop = false
    val list = songs.distinctBy { it.id }
    _offlineLyrics.value = OfflineLyrics(0, list.size, 0, 0)
    lyricsThread.execute {
      var found = 0
      var already = 0
      for ((i, song) in list.withIndex()) {
        if (offlineStop) break
        if (!isOnline(ctx)) { _offlineLyrics.value = OfflineLyrics(i, list.size, found, already, finished = true, offline = true); return@execute }
        if (LyricsStore.loadForSong(ctx, song) != null || song.uri?.let { LyricsReader.sidecar(ctx, it) } != null) already++
        else {
          if (fetchAndSave(ctx, song).second != null) found++
          Thread.sleep(400)
        }
        _offlineLyrics.value = OfflineLyrics(i + 1, list.size, found, already)
      }
      _offlineLyrics.value = _offlineLyrics.value?.copy(finished = true)
      // The song playing now may have just got its lyrics.
      main.post { player?.let { p -> if (_lyrics.value == null) loadLyrics(p, p.currentTracks) } }
    }
  }

  fun stopOfflineLyrics() { offlineStop = true }
  fun clearOfflineLyricsResult() { if (_offlineLyrics.value?.finished == true) _offlineLyrics.value = null }

  /** Saves pasted / imported lyrics (LRC or plain text) for the current song. */
  fun saveLyrics(text: String): Boolean {
    val ctx = appContext ?: return false
    val song = currentSong() ?: return false
    val parsed = LyricsReader.parse(text, "saved lyrics") ?: return false
    lyricsThread.execute { LyricsStore.saveForSong(ctx, song, text) }
    _lyrics.value = parsed
    _lyricsLookup.value = LyricsLookup.IDLE
    return true
  }

  // ---- rising volume (music alarm): starts silent and comes up over a while

  @Volatile private var riseStart = 0L
  @Volatile private var riseMs = 0L

  /** The next playback starts silent and rises to full over [ms]. */
  fun startRising(ms: Long) { riseStart = 0L; riseMs = ms; applyVolume(0f) }

  private fun riseLevel(p: ExoPlayer): Float {
    if (riseMs <= 0) return 1f
    if (riseStart == 0L) { if (!p.isPlaying) return 0f; riseStart = SystemClock.elapsedRealtime() }
    val f = (SystemClock.elapsedRealtime() - riseStart).toFloat() / riseMs
    if (f >= 1f) { riseMs = 0; return 1f }
    return f * f
  }

  // ---- practice loop: repeat the part between A and B (to learn a line), cleared on a new song

  data class Loop(val a: Long, val b: Long?)
  private val _loop = MutableStateFlow<Loop?>(null)
  val loop: StateFlow<Loop?> = _loop.asStateFlow()

  /** First tap marks A, the second B (then it repeats), the third ends it. Returns the new loop. */
  fun stepLoop(): Loop? {
    val pos = positionNowMs()
    val l = _loop.value
    _loop.value = when {
      l == null -> Loop(pos, null)
      l.b == null -> if (pos > l.a + 1_000) Loop(l.a, pos) else l
      else -> null
    }
    _loop.value?.let { if (it.b != null) (player ?: _controller.value)?.seekTo(it.a) }
    return _loop.value
  }

  fun clearLoop() { _loop.value = null }

  private fun checkLoop(p: ExoPlayer) {
    val l = _loop.value ?: return
    val b = l.b ?: return
    if (p.currentPosition >= b || p.currentPosition < l.a - 2_000) p.seekTo(l.a)
  }

  /** Where the song is now as you hear it (main thread). */
  fun positionNowMs(): Long = player?.currentPosition ?: _controller.value?.currentPosition ?: 0L

  /** The song playing now (main thread). */
  fun currentSongItem(): FileItem? = currentSong()

  /** Title and artist of the current song, to start a search by name with. */
  fun lyricsSearchStart(): Pair<String, String>? = currentSong()?.let { it.songTitle to it.songArtist }

  /** Songs on LRCLIB matching a name the user typed. Blocking network call: run off the main thread. */
  fun searchLyricsByName(title: String, artist: String, durationMs: Long, film: String): List<LyricsStore.Found>? =
    LyricsStore.searchByName(title, artist, durationMs, film)

  /** The current song's film / album, cleaned for a lyrics search ("" when unknown). Main thread. */
  fun currentSongFilm(): String = currentSong()?.let { LyricsQuery.cleanAlbum(it.songAlbum) }.orEmpty()

  /** Length of the current song (main thread: the player can't be read from a background thread). */
  fun currentSongDurationMs(): Long = currentSong()?.durationMs ?: 0L

  /** True when the phone has a connection that reaches the internet. */
  fun hasInternet(): Boolean = appContext?.let { isOnline(it) } ?: false

  /** Uses lyrics the user picked from a search for the current song (and keeps them). */
  fun useFoundLyrics(found: LyricsStore.Found): Boolean {
    val text = found.synced ?: found.plain ?: return false
    val ctx = appContext ?: return false
    val song = currentSong() ?: return false
    val parsed = LyricsReader.parse(text, "online (LRCLIB)") ?: return false
    lyricsThread.execute { LyricsStore.saveForSong(ctx, song, text) }
    _lyrics.value = parsed
    _lyricsLookup.value = LyricsLookup.IDLE
    return true
  }

  // ---- lyrics timing: some synced lyrics run a little early or late; each song keeps its own nudge

  /** Shift for the current song's lyrics, in ms; above 0 shows each line that much sooner. */
  private val _lyricsOffset = MutableStateFlow(0L)
  val lyricsOffset: StateFlow<Long> = _lyricsOffset.asStateFlow()
  private var offsetPrefs: SharedPreferences? = null

  private fun loadLyricsOffset(id: String?) {
    _lyricsOffset.value = if (id == null) 0L else offsetPrefs?.getLong(id, 0L) ?: 0L
  }

  /** Moves the current song's lyrics [deltaMs] sooner (or later when negative), up to 10 s either way. */
  fun nudgeLyrics(deltaMs: Long) = setLyricsOffset(_lyricsOffset.value + deltaMs)

  fun setLyricsOffset(ms: Long) {
    val id = player?.currentMediaItem?.mediaId ?: return
    val v = ms.coerceIn(-10_000L, 10_000L)
    _lyricsOffset.value = v
    offsetPrefs?.edit()?.apply { if (v == 0L) remove(id) else putLong(id, v) }?.apply()
  }

  /** Forgets added lyrics for the current song (the file's own lyrics, if any, come back). */
  fun removeSavedLyrics() {
    val ctx = appContext ?: return
    val song = currentSong() ?: return
    lyricsThread.execute {
      LyricsStore.delete(ctx, song.id)
      main.post { setLyricsOffset(0) }
      main.post { player?.let { p -> loadLyrics(p, p.currentTracks) } }
    }
    _lyrics.value = null
  }

  /** Search text for the current song, e.g. "Bommali Chakri lyrics". */
  fun lyricsSearchQuery(): String? = currentSong()?.let { listOf(it.songTitle, it.songArtist, "lyrics").filter { s -> s.isNotBlank() }.joinToString(" ") }

  private fun isOnline(ctx: Context): Boolean {
    val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
    return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
  }

  // ------------------------------------------------------------ speaker vs headphones

  /**
   * True while sound comes out of the phone's own speaker. The speaker and headphones (wired, USB,
   * Bluetooth…) each keep their own equalizer, tone and boost; the right set loads automatically.
   */
  private val _onSpeaker = MutableStateFlow(false)
  val onSpeaker: StateFlow<Boolean> = _onSpeaker.asStateFlow()
  private var deviceCallback: AudioDeviceCallback? = null

  /** Outputs that aren't the phone's speaker (ints so they compile against every API level). */
  private val EXTERNAL_OUTPUTS = setOf(
    3 /* WIRED_HEADSET */, 4 /* WIRED_HEADPHONES */, 5 /* LINE_ANALOG */, 6 /* LINE_DIGITAL */,
    8 /* BLUETOOTH_A2DP */, 9 /* HDMI */, 11 /* USB_DEVICE */, 12 /* USB_ACCESSORY */, 13 /* DOCK */,
    19 /* AUX_LINE */, 22 /* USB_HEADSET */, 23 /* HEARING_AID */, 26 /* BLE_HEADSET */,
    27 /* BLE_SPEAKER */, 30 /* BLE_BROADCAST */
  )

  private fun updateRoute(am: AudioManager, first: Boolean = false) {
    val wasSpeaker = _onSpeaker.value
    val speaker = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in EXTERNAL_OUTPUTS }
    // Headphones just arrived: carry on with the paused song (after a moment, so the sound has moved over).
    // A headset arrives in several callbacks (its mic is announced too): only its leaving cancels this.
    if (speaker) main.removeCallbacks(resumeOnConnect)
    else if (!first && wasSpeaker && _playOnConnect.value) {
      main.removeCallbacks(resumeOnConnect)
      main.postDelayed(resumeOnConnect, 1_500)
    }
    // Each named pair of headphones keeps its own volume (Android only keeps one per kind).
    val namedDevice = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in NAMED_OUTPUTS }
    val named = namedDevice?.let { "${it.type}:${it.productName}" }
    val btName = namedDevice?.productName?.toString()?.takeIf { it.isNotBlank() }
    if (btName != _bluetoothName.value) {
      val arrived = btName != null && !first
      _bluetoothName.value = btName
      if (arrived && btName == _car.value?.first) startCarPlaylist()
    }
    if (named != outputName) {
      outputName = named
      volumeHoldUntil = SystemClock.elapsedRealtime() + 2_500 // don't save the new pair's level before it's restored
      main.removeCallbacks(restoreDeviceVolume)
      if (named != null && !first) main.postDelayed(restoreDeviceVolume, 1_200)
    }
    if (speaker != _onSpeaker.value) Log.i(TAG, if (speaker) "Phone speaker: speaker sound settings" else "Headphones: headphone sound settings")
    ToneControl.useSpeakerProfile(speaker)
    effects?.useSpeakerProfile(speaker)
    _onSpeaker.value = speaker
  }

  private val _bluetoothName = MutableStateFlow<String?>(null)
  /** Name of the Bluetooth (or USB) audio device in use now, e.g. the car's; null when none. */
  val bluetoothName: StateFlow<String?> = _bluetoothName.asStateFlow()

  /** Car auto-play: (device name, playlist name or [CAR_FAVOURITES]); null when off. */
  private val _car = MutableStateFlow<Pair<String, String>?>(null)
  val car: StateFlow<Pair<String, String>?> = _car.asStateFlow()
  const val CAR_FAVOURITES = "\u0000favourites"

  fun setCar(context: Context, device: String?, playlist: String?) {
    _car.value = if (device != null && playlist != null) device to playlist else null
    context.getSharedPreferences(OPTIONS, Context.MODE_PRIVATE).edit()
      .putString("car_device", device).putString("car_playlist", playlist).apply()
  }

  /** Audiobooks and podcasts (files of 20 minutes or more): silent gaps skipped when on. Songs never are. */
  const val BOOK_MIN_MS = 20 * 60_000L
  private val _skipSilence = MutableStateFlow(false)
  val skipSilence: StateFlow<Boolean> = _skipSilence.asStateFlow()

  fun setSkipSilence(context: Context, on: Boolean) {
    _skipSilence.value = on
    context.getSharedPreferences(OPTIONS, Context.MODE_PRIVATE).edit().putBoolean("skip_silence", on).apply()
    player?.let { applyBookMode(it) }
  }

  /** Called as each item starts (its length may only be known a moment later, so checked again then). */
  @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
  private fun applyBookMode(p: ExoPlayer) {
    val d = p.duration.takeIf { it > 0 } ?: p.currentMediaItem?.mediaMetadata?.durationMs ?: 0L
    val want = _skipSilence.value && d >= BOOK_MIN_MS
    if (p.skipSilenceEnabled != want) p.skipSilenceEnabled = want
  }

  /** Jumps by [ms] (±30 s in audiobook mode). */
  fun jumpBy(ms: Long) {
    val p = player ?: return
    val d = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
    p.seekTo((p.currentPosition + ms).coerceIn(0, d))
  }

  /** The car connected: play its playlist from the start, unless music is already playing. */
  private fun startCarPlaylist() {
    val (_, list) = _car.value ?: return
    val app = appContext ?: return
    if (player?.isPlaying == true) return
    main.removeCallbacks(resumeOnConnect)
    Thread({
      val all = runCatching { BrowseTree(app).songs() }.getOrDefault(emptyList())
      val byId = all.associateBy { it.id }
      val ids = if (list == CAR_FAVOURITES) MusicLibrary.favourites.value.toList() else MusicLibrary.playlists.value[list].orEmpty()
      val songs = ids.mapNotNull { byId[it] }
      if (songs.isEmpty()) return@Thread
      main.postDelayed({
        if (player?.isPlaying != true && !_onSpeaker.value) {
          Log.i(TAG, "Car connected: playing ${songs.size} songs")
          playQueue(app, songs, 0)
        }
      }, 2_000) // let the car's audio settle first
    }, "StorIQ-car").apply { isDaemon = true; start() }
  }

  /** Bluetooth, USB and LE headphones / speakers: outputs that can differ from one pair to the next. */
  private val NAMED_OUTPUTS = setOf(8, 11, 12, 22, 26, 27)
  /** "type:name" of the named headphones in use (null: speaker or wired). */
  @Volatile private var outputName: String? = null

  private fun deviceVolumePrefs() = appContext?.getSharedPreferences("storiq_device_volume", Context.MODE_PRIVATE)

  /** Called with the music volume while playing: remembered for the headphones in use. */
  private var volumeHoldUntil = 0L

  private fun rememberDeviceVolume(index: Int) {
    val name = outputName ?: return
    if (SystemClock.elapsedRealtime() < volumeHoldUntil) return
    val sp = deviceVolumePrefs() ?: return
    if (sp.getInt(name, -1) != index) sp.edit().putInt(name, index).apply()
  }

  private val restoreDeviceVolume = Runnable {
    val name = outputName ?: return@Runnable
    val am = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@Runnable
    val saved = deviceVolumePrefs()?.getInt(name, -1) ?: -1
    if (saved < 0 || am.isVolumeFixed) return@Runnable
    if (am.getStreamVolume(AudioManager.STREAM_MUSIC) != saved) {
      Log.i(TAG, "Headphones ${name.substringAfter(':')}: volume back to $saved")
      runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0) }
    }
  }

  private fun watchRoute(context: Context) {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val cb = object : AudioDeviceCallback() {
      override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = updateRoute(am)
      override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = updateRoute(am)
    }
    deviceCallback = cb
    am.registerAudioDeviceCallback(cb, main)
    updateRoute(am, first = true)
  }

  private const val OPTIONS = "storiq_audio_options"
  private var optionPrefs: SharedPreferences? = null

  private val _memory = MutableStateFlow<String?>(null)
  /** "Your most played song in March 2026" and the like, for a few seconds as a song starts. */
  val memory: StateFlow<String?> = _memory.asStateFlow()
  private val clearMemory = Runnable { _memory.value = null }

  /** Automatic sound: this song's bass and voice lift from its measured feel (measured now if new). */
  internal fun tuneSound(context: Context, item: MediaItem?) {
    if (!SoundLab.auto.value) return
    val id = item?.mediaId ?: return SoundLab.tuneFor(null)
    val known = SmartQueue.feelOf(id)
    SoundLab.tuneFor(known)
    if (known != null) return
    val uri = item.localConfiguration?.uri ?: return
    val app = context.applicationContext
    Thread({
      val f = SmartQueue.feelNow(app, id, uri, item.mediaMetadata.durationMs ?: 0L)
      main.post { if (player?.currentMediaItem?.mediaId == id) SoundLab.tuneFor(f) }
    }, "StorIQ-tune").apply { isDaemon = true; start() }
  }

  /** Turns automatic sound on or off and tunes the song playing now. */
  fun setAutoSound(context: Context, on: Boolean) {
    SoundLab.setAuto(on)
    if (on) { SmartQueue.want(context); tuneSound(context, player?.currentMediaItem) } else SoundLab.tuneFor(null)
  }

  /** Play the paused song when wired or Bluetooth headphones (or a car / speaker) connect. Off by default. */
  private val _playOnConnect = MutableStateFlow(false)
  val playOnConnect: StateFlow<Boolean> = _playOnConnect.asStateFlow()

  fun setPlayOnConnect(context: Context, on: Boolean) {
    _playOnConnect.value = on
    context.getSharedPreferences(OPTIONS, Context.MODE_PRIVATE).edit().putBoolean("play_on_connect", on).apply()
  }

  /** When the sleep timer runs out mid-song, let the song finish instead of fading it out. */
  private val _finishSong = MutableStateFlow(false)
  val finishSong: StateFlow<Boolean> = _finishSong.asStateFlow()

  fun setFinishSong(context: Context, on: Boolean) {
    _finishSong.value = on
    context.getSharedPreferences(OPTIONS, Context.MODE_PRIVATE).edit().putBoolean("sleep_finish_song", on).apply()
  }

  private val resumeOnConnect = Runnable {
    val p = player ?: return@Runnable
    if (_onSpeaker.value || p.isPlaying || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) return@Runnable
    Log.i(TAG, "Headphones connected: playing")
    if (p.playbackState == Player.STATE_IDLE) p.prepare()
    p.play()
  }

  private fun unwatchRoute() {
    val cb = deviceCallback ?: return
    deviceCallback = null
    (appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.unregisterAudioDeviceCallback(cb)
  }

  private val saver = object : Runnable {
    override fun run() {
      if (player?.isPlaying == true) {
        savePosition()
        saveLastPlace()
      }
      main.postDelayed(this, 5_000)
    }
  }

  // ------------------------------------------------------------ resume after the app was closed

  /** What was last playing, so play on the lock screen / status bar / headset can carry on. */
  internal data class LastSession(val ids: List<String>, val currentId: String?, val positionMs: Long) {
    val key: String get() = "$currentId@$positionMs"
  }

  private var lastPrefs: SharedPreferences? = null

  /** Saves the queue itself; called when it changes (not every few seconds, it can be long). */
  private fun saveLastQueue() {
    val p = player ?: return
    if (p.mediaItemCount == 0) return // keep the last real queue after Stop
    val ids = (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId }
    val sp = lastPrefs ?: return
    val old = sp.getString("ids", null)?.split("\n")?.filter { it.isNotBlank() }.orEmpty()
    // A different list replaced it (not a song added or removed): keep the old one to go back to.
    if (old.size >= 2 && isNewList(old, ids)) {
      val cur = sp.getString("current", null)?.takeIf { it in old }
      pushEarlierQueue(sp, old, cur, if (cur == null) 0L else sp.getLong("pos", 0L))
    }
    sp.edit().putString("ids", ids.joinToString("\n")).apply()
    saveLastPlace()
  }

  private fun isNewList(old: List<String>, now: List<String>): Boolean {
    val shared = now.toSet().intersect(old.toSet()).size
    return shared < minOf(old.size, now.size) / 2 + 1
  }

  // ---- earlier queues: the last few lists you played, to go back to after starting another

  /** A list played before the current one, as saved. */
  data class EarlierQueue(val ids: List<String>, val currentId: String?, val positionMs: Long, val savedAt: Long)

  private const val EARLIER_MAX = 5

  private fun pushEarlierQueue(sp: SharedPreferences, ids: List<String>, current: String?, pos: Long) {
    val list = earlierQueues(sp).filter { it.ids != ids }.toMutableList()
    list.add(0, EarlierQueue(ids, current, pos, System.currentTimeMillis()))
    val arr = org.json.JSONArray()
    list.take(EARLIER_MAX).forEach { q ->
      arr.put(org.json.JSONObject().put("ids", org.json.JSONArray(q.ids)).put("current", q.currentId ?: "").put("pos", q.positionMs).put("at", q.savedAt))
    }
    sp.edit().putString("earlier", arr.toString()).apply()
  }

  private fun earlierQueues(sp: SharedPreferences): List<EarlierQueue> = runCatching {
    val arr = org.json.JSONArray(sp.getString("earlier", "[]"))
    (0 until arr.length()).map { i ->
      val o = arr.getJSONObject(i)
      val ids = o.getJSONArray("ids").let { a -> (0 until a.length()).map { a.getString(it) } }
      EarlierQueue(ids, o.optString("current").ifBlank { null }, o.optLong("pos"), o.optLong("at"))
    }
  }.getOrDefault(emptyList())

  /** Lists played before the current one, newest first (the one playing now is not included). */
  fun earlierQueues(context: Context): List<EarlierQueue> =
    earlierQueues(context.getSharedPreferences("storiq_audio_last", Context.MODE_PRIVATE))

  /** Forgets one earlier list. */
  fun forgetEarlierQueue(context: Context, q: EarlierQueue) {
    val sp = context.getSharedPreferences("storiq_audio_last", Context.MODE_PRIVATE)
    val arr = org.json.JSONArray()
    earlierQueues(sp).filter { it.savedAt != q.savedAt }.forEach { e ->
      arr.put(org.json.JSONObject().put("ids", org.json.JSONArray(e.ids)).put("current", e.currentId ?: "").put("pos", e.positionMs).put("at", e.savedAt))
    }
    sp.edit().putString("earlier", arr.toString()).apply()
  }

  /** Saves which song and where in it; cheap, so it runs with the 5 s saver too. */
  private fun saveLastPlace() {
    val p = player ?: return
    val id = p.currentMediaItem?.mediaId ?: return
    lastPrefs?.edit()?.putString("current", id)?.putLong("pos", p.currentPosition.coerceAtLeast(0))?.apply()
  }

  internal fun lastSession(context: Context): LastSession? {
    val sp = context.getSharedPreferences("storiq_audio_last", Context.MODE_PRIVATE)
    val ids = sp.getString("ids", null)?.split("\n")?.filter { it.isNotBlank() }.orEmpty()
    if (ids.isEmpty()) return null
    val s = LastSession(ids, sp.getString("current", null), sp.getLong("pos", 0L))
    // Hidden by the user: stays hidden until another song (or another spot) is played.
    return s.takeIf { sp.getString("dismissed", null) != s.key }
  }

  /** The user closed the Continue bar for this song and spot. */
  internal fun dismissLastSession(context: Context, s: LastSession) {
    context.getSharedPreferences("storiq_audio_last", Context.MODE_PRIVATE).edit().putString("dismissed", s.key).apply()
  }

  private fun savePosition() {
    val p = player ?: return
    val id = p.currentMediaItem?.mediaId ?: return
    val d = p.duration
    if (d < RESUME_MIN_MS) return
    val pos = p.currentPosition
    prefs?.edit()?.apply {
      if (pos < 10_000 || pos > d - 15_000) remove(id) else putLong(id, pos)
    }?.apply()
  }

  private fun resumeIfSaved() {
    val p = player ?: return
    val id = p.currentMediaItem?.mediaId ?: return
    val saved = prefs?.getLong(id, 0L) ?: 0L
    if (saved > 0 && p.currentPosition < saved) {
      p.seekTo(saved)
      _resumedFrom.value = saved
    }
  }

  private val sleepRunnable = Runnable {
    val p = player
    // Finish the song first (up to 10 minutes more), then stop as "end of song" does.
    if (p != null && _finishSong.value && p.isPlaying && p.duration > 0 && p.duration - p.currentPosition in 1..FINISH_MAX_MS) {
      p.pauseAtEndOfMediaItems = true
      _sleepAt.value = -1L
      return@Runnable
    }
    player?.pause()
    _sleepAt.value = 0L
    restoreAfterSleep()
  }

  /** The sleep timer lowers the volume over its last minute (or the song's last seconds). */
  private const val SLEEP_FADE_MS = 60_000L
  private const val SLEEP_END_FADE_MS = 12_000L
  private const val FINISH_MAX_MS = 10 * 60_000L
  private var sleepFading = false

  /** 1 normally; falls towards 0 as the sleep timer runs out. */
  private fun sleepLevel(p: ExoPlayer): Float {
    val at = _sleepAt.value
    val (left, window) = when {
      at > 0 && _finishSong.value -> return 1f
      at > 0 -> (at - System.currentTimeMillis()) to SLEEP_FADE_MS
      at == -1L && p.duration > 0 && !p.isCurrentMediaItemLive -> (p.duration - p.currentPosition) to SLEEP_END_FADE_MS
      else -> return 1f
    }
    if (left >= window) return 1f
    val f = (left.toFloat() / window).coerceIn(0f, 1f)
    return f * f // eases out: most of the drop comes at the end
  }

  /** Key change for the song playing now (semitones, -6..6), remembered for that song. */
  fun setKey(semitones: Int) {
    val p = player ?: return
    val pitch = SoundLab.setKey(p.currentMediaItem?.mediaId, semitones)
    p.playbackParameters = androidx.media3.common.PlaybackParameters(p.playbackParameters.speed, pitch)
  }

  /** Full volume again once the sleep timer has paused, ready for the next time you press play. */
  private fun restoreAfterSleep() {
    Ambience.onSleep()
    main.postDelayed({
      if (player?.isPlaying != true && sleepFading) { sleepFading = false; applyVolume(1f) }
    }, 600)
  }

  fun setMuted(on: Boolean) {
    _muted.value = on
    player?.volume = if (on) 0f else 1f
  }

  /** minutes > 0: pause after that long; -1: at the end of the current song; 0: off. */
  fun setSleepTimer(minutes: Int) {
    main.removeCallbacks(sleepRunnable)
    player?.pauseAtEndOfMediaItems = false
    if (sleepFading) { sleepFading = false; player?.let { applyVolume(fadeLevel(it)) } }
    _sleepAt.value = when {
      minutes > 0 -> {
        main.postDelayed(sleepRunnable, minutes * 60_000L)
        System.currentTimeMillis() + minutes * 60_000L
      }
      minutes < 0 -> {
        player?.pauseAtEndOfMediaItems = true
        -1L
      }
      else -> 0L
    }
  }

  // ------------------------------------------------------------ UI side

  /** Connects to (and starts) the playback service; safe to call repeatedly. */
  fun connect(context: Context) {
    if (future != null) return
    val app = context.applicationContext
    val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
    val f = MediaController.Builder(app, token)
      .setListener(object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
          _controller.value = null
          future = null
        }
      })
      .buildAsync()
    future = f
    f.addListener({
      val c = runCatching { f.get() }.onFailure { Log.w(TAG, "Controller failed", it) }.getOrNull()
      if (c == null) {
        future = null
        return@addListener
      }
      _controller.value = c
      pending.toList().forEach { it(c) }
      pending.clear()
    }, ContextCompat.getMainExecutor(app))
  }

  private fun withController(context: Context, block: (MediaController) -> Unit) {
    val c = _controller.value
    if (c != null) block(c) else {
      pending += block
      connect(context)
    }
  }

  /** Plays [files] from [start], replacing the current queue. */
  fun playQueue(context: Context, files: List<FileItem>, start: Int) {
    val playable = files.filter { it.uri != null }
    if (playable.isEmpty()) return
    val first = playable.indexOfFirst { it.id == files.getOrNull(start)?.id }.coerceAtLeast(0)
    _queue.value = playable
    SmartVolume.ensureListening(context)
    withController(context) { c ->
      c.setMediaItems(playable.map { it.toMediaItem() }, first, 0L)
      c.prepare()
      c.play()
    }
  }

  /**
   * Removes deleted songs from the queue. If the song playing now is one of them, playback
   * moves straight on to the next song; an emptied queue stops the player.
   */
  fun removeFromQueue(ids: Set<String>) {
    if (ids.isEmpty() || _queue.value.none { it.id in ids }) return
    val p: Player? = player ?: _controller.value
    if (p != null) {
      for (i in p.mediaItemCount - 1 downTo 0) {
        if (p.getMediaItemAt(i).mediaId in ids) p.removeMediaItem(i)
      }
    }
    _queue.value = _queue.value.filter { it.id !in ids }
    if (_queue.value.isEmpty()) stop()
  }

  enum class Enqueued { PLAYING_NOW, NEXT, LAST, ALREADY_PLAYING }

  /** Carries on with [files] (the last session's queue) from song [start] at [positionMs]. */
  fun resumeQueue(context: Context, files: List<FileItem>, start: Int, positionMs: Long) {
    val playable = files.filter { it.uri != null }
    if (playable.isEmpty()) return
    val first = playable.indexOfFirst { it.id == files.getOrNull(start)?.id }.coerceAtLeast(0)
    _queue.value = playable
    SmartVolume.ensureListening(context)
    withController(context) { c ->
      c.setMediaItems(playable.map { it.toMediaItem() }, first, positionMs.coerceAtLeast(0))
      c.prepare()
      c.play()
    }
  }

  /** Puts [file] right after the current song (moving it there if it's already queued). */
  fun playNext(context: Context, file: FileItem): Enqueued = enqueue(context, file, next = true)

  /** Puts [file] at the end of the queue (moving it there if it's already queued). */
  fun addToQueue(context: Context, file: FileItem): Enqueued = enqueue(context, file, next = false)

  private fun enqueue(context: Context, file: FileItem, next: Boolean): Enqueued {
    val p = player
    if (p == null || p.mediaItemCount == 0 || _queue.value.size != p.mediaItemCount) {
      // Nothing queued yet: just play it.
      playQueue(context, listOf(file), 0)
      return Enqueued.PLAYING_NOW
    }
    val q = _queue.value.toMutableList()
    val cur = p.currentMediaItemIndex
    val existing = q.indexOfFirst { it.id == file.id }
    if (existing == cur) return Enqueued.ALREADY_PLAYING
    // Each song appears once in the queue, so a queued one is moved rather than added again.
    val target: Int
    if (existing >= 0) {
      target = when {
        !next -> q.size - 1
        existing < cur -> cur // the current song shifts left once this one is taken out
        else -> cur + 1
      }
      p.moveMediaItem(existing, target)
      q.add(target, q.removeAt(existing))
    } else {
      target = if (next) cur + 1 else q.size
      p.addMediaItem(target, file.toMediaItem())
      q.add(target, file)
    }
    _queue.value = q
    if (p.shuffleModeEnabled) placeInShuffle(p, target, next)
    return if (next) Enqueued.NEXT else Enqueued.LAST
  }

  /** With shuffle on, the song still plays next (or last) rather than at a random spot. */
  @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
  private fun placeInShuffle(p: ExoPlayer, index: Int, next: Boolean) {
    val tl = p.currentTimeline
    val order = ArrayList<Int>(tl.windowCount)
    var i = tl.getFirstWindowIndex(true)
    while (i != androidx.media3.common.C.INDEX_UNSET && order.size < tl.windowCount) {
      order += i
      i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
    }
    if (order.size != tl.windowCount) return
    order.remove(index)
    val at = if (next) order.indexOf(p.currentMediaItemIndex) + 1 else order.size
    order.add(at.coerceIn(0, order.size), index)
    p.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(order.toIntArray(), SystemClock.elapsedRealtime()))
  }

  /** Id of the song playing now (null when nothing is). */
  fun currentId(): String? = player?.currentMediaItem?.mediaId

  /** A car screen (Android Auto) started a list: show the same queue in the app. */
  /** Songs the player added at the end of the queue (Next on the last song), for the queue list and art. */
  internal fun appendFromLibrary(files: List<FileItem>) {
    _queue.value = _queue.value + files
  }

  internal fun setQueueFromBrowser(files: List<FileItem>) {
    _queue.value = files
  }

  // ------------------------------------------------------------ home-screen widget

  data class NowPlaying(val title: String, val artist: String, val playing: Boolean)

  internal fun widgetNowPlaying(): NowPlaying? {
    val p = player ?: return null
    val item = p.currentMediaItem ?: return null
    val song = _queue.value.firstOrNull { it.id == item.mediaId }
    return NowPlaying(
      song?.songTitle ?: item.mediaMetadata.title?.toString().orEmpty(),
      song?.songArtist ?: item.mediaMetadata.artist?.toString().orEmpty(),
      p.isPlaying
    )
  }

  /** false when the player isn't running (nothing queued), so the widget opens the app instead. */
  internal fun widgetTogglePlay(): Boolean {
    val p = player ?: return false
    if (p.mediaItemCount == 0) return false
    if (p.isPlaying) p.pause() else {
      if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED) p.prepare()
      p.play()
    }
    return true
  }

  internal fun widgetNext(): Boolean {
    val p = player ?: return false
    if (p.mediaItemCount == 0) return false
    if (p.hasNextMediaItem()) p.seekToNextMediaItem()
    return true
  }

  internal fun widgetPrevious(): Boolean {
    val p = player ?: return false
    if (p.mediaItemCount == 0) return false
    p.seekToPrevious()
    return true
  }

  /** Stops playback and clears the queue (the notification goes away). */
  fun stop() {
    _controller.value?.run {
      stop()
      clearMediaItems()
    }
    _queue.value = emptyList()
    setSleepTimer(0)
  }

  // ------------------------------------------------------------ play history

  private var countedPlay = false

  /** Counts a play once the song has played half a minute (or half of a short song). */
  private fun countPlay(p: ExoPlayer) {
    if (countedPlay || !p.isPlaying) return
    val dur = p.duration.takeIf { it > 0 } ?: return
    if (p.currentPosition < minOf(30_000L, dur / 2)) return
    countedPlay = true
    p.currentMediaItem?.mediaId?.let { MusicLibrary.recordPlay(it) }
  }

  // ------------------------------------------------------------ lyrics in English letters

  /** How lyrics are shown: [SCRIPT_ORIGINAL], [SCRIPT_LATIN] or [SCRIPT_BOTH]. */
  private val _lyricsScript = MutableStateFlow(SCRIPT_ORIGINAL)
  val lyricsScript: StateFlow<Int> = _lyricsScript.asStateFlow()

  private val _lyricsLetters = MutableStateFlow(Transliteration.LATIN)
  /** The letters lyrics are converted to when not shown as written (English, Telugu, Hindi…). */
  val lyricsLetters: StateFlow<String> = _lyricsLetters.asStateFlow()

  fun setLyricsLetters(letters: String) {
    if (letters !in Transliteration.LETTERS) return
    _lyricsLetters.value = letters
    optionPrefs?.edit()?.putString("lyrics_letters", letters)?.apply()
    latinFor = null; lineKey = ""
    refreshLook()
  }

  fun setLyricsScript(mode: Int) {
    _lyricsScript.value = mode
    optionPrefs?.edit()?.putInt("lyrics_script", mode)?.apply()
    refreshLook()
  }

  /** Whether the line being sung replaces the artist on the lock screen and notification. */
  private val _lyricsOnLock = MutableStateFlow(true)
  val lyricsOnLock: StateFlow<Boolean> = _lyricsOnLock.asStateFlow()

  private val _meaningOnLock = MutableStateFlow(false)
  /** The line's meaning (translated) after it on the lock screen and notification. */
  val meaningOnLock: StateFlow<Boolean> = _meaningOnLock.asStateFlow()
  @Volatile private var meaningFor: Lyrics? = null
  @Volatile private var meaningLines: List<String?>? = null

  fun setMeaningOnLock(on: Boolean) {
    _meaningOnLock.value = on
    optionPrefs?.edit()?.putBoolean("meaning_on_lock", on)?.apply()
    lineKey = ""; refreshLook()
  }

  /** Meanings known for [l] (the lyrics screen worked them out), else null. */
  fun meaningsFor(l: Lyrics?): List<String?>? = if (l != null && meaningFor === l) meaningLines else null

  /** The meanings of these lyrics, worked out by the lyrics screen (or kept from before). */
  fun setMeaningLines(lyrics: Lyrics?, lines: List<String?>?) {
    if (lyrics != null && lyrics !== _lyrics.value) return
    meaningFor = lyrics; meaningLines = lines
    lineKey = ""; main.post { refreshLook() }
  }

  fun setLyricsOnLock(on: Boolean) {
    _lyricsOnLock.value = on
    optionPrefs?.edit()?.putBoolean("lyrics_on_lock", on)?.apply()
    refreshLook()
  }

  // ------------------------------------------------------------ album covers

  /** A cover found online for song [id] (the song file is not changed). */
  class Cover(val id: String, val file: java.io.File, val bytes: ByteArray)

  private val _cover = MutableStateFlow<Cover?>(null)
  val cover: StateFlow<Cover?> = _cover.asStateFlow()

  private val artThread = java.util.concurrent.Executors.newSingleThreadExecutor()

  /** Uses a cover found before, or looks one up when the song has no picture or a site's banner. */
  private fun loadCover(id: String, force: Boolean = false) {
    val ctx = appContext ?: return
    val song = _queue.value.firstOrNull { it.id == id }
    artThread.execute {
      val file = runCatching {
        if (AlbumArtStore.keepsOwn(ctx, id) && !force) return@runCatching null
        AlbumArtStore.cached(ctx, id)?.takeUnless { force } ?: run {
          if (song == null || !isOnline(ctx)) null
          else if (force || (AlbumArtStore.shouldLook(ctx, id) && AlbumArtStore.needsCover(ctx, song))) AlbumArtStore.find(ctx, song)
          else null
        }
      }.onFailure { Log.w(TAG, "Cover lookup failed", it) }.getOrNull()
      val bytes = file?.let { runCatching { it.readBytes() }.getOrNull() }
      main.post {
        if (player?.currentMediaItem?.mediaId != id && _controller.value?.currentMediaItem?.mediaId != id) return@post
        _cover.value = if (file != null && bytes != null) Cover(id, file, bytes) else null
        if (force) _coverSearch.value = if (file != null) CoverSearch.FOUND else CoverSearch.NOT_FOUND
        refreshLook()
      }
    }
  }

  enum class CoverSearch { IDLE, SEARCHING, FOUND, NOT_FOUND, OFFLINE }
  private val _coverSearch = MutableStateFlow(CoverSearch.IDLE)
  val coverSearch: StateFlow<CoverSearch> = _coverSearch.asStateFlow()

  /** Looks the playing song's cover up online now (from the song's menu). */
  fun findCoverOnline() {
    val ctx = appContext ?: return
    val id = currentId() ?: return
    if (!isOnline(ctx)) { _coverSearch.value = CoverSearch.OFFLINE; return }
    _coverSearch.value = CoverSearch.SEARCHING
    loadCover(id, force = true)
  }

  /** Goes back to the picture inside the song file for the playing song. */
  fun useOwnCover() {
    val ctx = appContext ?: return
    val id = currentId() ?: return
    AlbumArtStore.useOwn(ctx, id)
    _cover.value = null
    _coverSearch.value = CoverSearch.IDLE
    refreshLook()
  }

  // ------------------------------------------------------------ lock screen / notification look

  /** Song whose details we may have changed, and its details as they were. */
  private var lookId: String? = null
  private var lookBase: MediaMetadata? = null
  /** The song the app last treated as "now playing" (to tell detail updates from new songs). */
  private var shownId: String? = null
  private var lineKey = ""
  private var lineText = ""

  /**
   * Shows the line being sung in place of the artist, and the found cover, on the lock screen,
   * notification and car screen. The song is swapped for itself with new details, which doesn't
   * interrupt playback; the old details go back when the next song starts.
   */
  private fun refreshLook() {
    val p = player ?: return
    val index = p.currentMediaItemIndex
    val item = p.currentMediaItem ?: return
    val id = item.mediaId
    if (lookId != id) {
      restoreLook(p)
      lookId = id
      lookBase = item.mediaMetadata
    }
    val base = lookBase ?: return
    val ly = _lyrics.value
    val idx = if (_lyricsOnLock.value && ly != null && ly.synced) ly.indexAt(p.currentPosition + _lyricsOffset.value) else -1
    val key = "$id/$idx/${_lyricsScript.value}"
    if (key != lineKey) {
      lineKey = key
      val raw = ly?.lines?.getOrNull(idx)?.text?.trim().orEmpty()
      lineText = if (raw.isNotEmpty() && _lyricsScript.value != SCRIPT_ORIGINAL) latinLine(ly!!, idx) ?: raw else raw
      // "line · its meaning", when asked for and known.
      if (lineText.isNotEmpty() && _meaningOnLock.value && meaningFor === ly) {
        meaningLines?.getOrNull(idx)?.takeIf { it.isNotBlank() && it != lineText }?.let { lineText = "$lineText  ·  $it" }
      }
    }
    appContext?.let { app -> if (LyricsWidget.placed(app)) feedLyricsWidget(app, p, base, ly) }
    val cover = _cover.value?.takeIf { it.id == id }
    val artist = if (lineText.isNotEmpty()) "\u266A $lineText" else base.artist?.toString()
    val artUri = cover?.let { android.net.Uri.fromFile(it.file) } ?: base.artworkUri
    val now = item.mediaMetadata
    if (now.artist?.toString() == artist && now.artworkUri == artUri) return
    val b = base.buildUpon()
      .setArtist(artist)
      .setExtras(android.os.Bundle().apply { putString(BASE_ARTIST, base.artist?.toString().orEmpty()) })
    if (cover != null) b.setArtworkData(cover.bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER).setArtworkUri(artUri)
    runCatching { p.replaceMediaItem(index, item.buildUpon().setMediaMetadata(b.build()).build()) }
      .onFailure { Log.w(TAG, "Couldn't update the song details", it) }
  }

  /** The home-screen lyrics widget: this line, the next and the meaning (only when the line moves). */
  private fun feedLyricsWidget(app: Context, p: ExoPlayer, base: MediaMetadata, ly: Lyrics?) {
    val song = listOfNotNull(base.title?.toString()?.ifBlank { null }, base.artist?.toString()?.ifBlank { null }).joinToString(" · ")
    if (ly == null || !ly.synced) { LyricsWidget.show(app, LyricsWidget.Shown(song, "", "", "")); return }
    val i = ly.indexAt(p.currentPosition + _lyricsOffset.value)
    fun at(k: Int): String {
      val raw = ly.lines.getOrNull(k)?.text?.trim().orEmpty()
      if (raw.isEmpty() || _lyricsScript.value == SCRIPT_ORIGINAL) return raw
      return (if (latinFor === ly) latinLines?.getOrNull(k) else null) ?: raw
    }
    val line = at(i)
    val meaning = if (meaningFor === ly) meaningLines?.getOrNull(i)?.takeIf { it.isNotBlank() && it != line }.orEmpty() else ""
    LyricsWidget.show(app, LyricsWidget.Shown(song, line, at(i + 1), meaning))
  }

  // The lyrics in English letters for the lock screen, worked out once per song off the player's
  // thread (converting on it at each line change held up playback and the lyrics).
  private var latinFor: Lyrics? = null
  private var latinLines: List<String?>? = null

  /** Line [idx] in English letters, or null (not ready yet: the original shows meanwhile). */
  private fun latinLine(ly: Lyrics, idx: Int): String? {
    if (latinFor === ly) return latinLines?.getOrNull(idx)
    latinFor = ly
    latinLines = null
    Thread({
      val letters = _lyricsLetters.value
      val list = ly.lines.map { Transliteration.convert(it.text, letters) }
      main.post {
        if (latinFor === ly) { latinLines = list; lineKey = ""; refreshLook() }
      }
    }, "StorIQ-latin").apply { priority = Thread.MIN_PRIORITY; start() }
    return null
  }

  /** Puts the song's own details back on the song we changed (it may have moved or gone). */
  private fun restoreLook(p: ExoPlayer) {
    val id = lookId ?: return
    val base = lookBase ?: return
    lookId = null
    lookBase = null
    lineKey = ""
    for (i in 0 until p.mediaItemCount) {
      val it = p.getMediaItemAt(i)
      if (it.mediaId == id && it.mediaMetadata != base) {
        runCatching { p.replaceMediaItem(i, it.buildUpon().setMediaMetadata(base).build()) }
        return
      }
    }
  }

  /**
   * The user edited a song's details: show them on the notification, lock screen and car screen
   * too (the queue keeps the details it was given when the song was added).
   */
  fun songDetailsChanged(id: String) {
    val p = player ?: return
    val f = _queue.value.firstOrNull { it.id == id } ?: return
    for (i in 0 until p.mediaItemCount) {
      val item = p.getMediaItemAt(i)
      if (item.mediaId != id) continue
      fun MediaMetadata.retag() = buildUpon().setTitle(f.songTitle).setArtist(f.songArtist.ifBlank { null }).setAlbumTitle(f.songAlbum.ifBlank { null }).build()
      if (lookId == id && i == p.currentMediaItemIndex) {
        // Shown with a lyric line or a found cover: change the details underneath and redo them.
        lookBase = lookBase?.retag()
        lineKey = ""
        lookBase?.let { base -> runCatching { p.replaceMediaItem(i, item.buildUpon().setMediaMetadata(base).build()) } }
      } else runCatching { p.replaceMediaItem(i, item.buildUpon().setMediaMetadata(item.mediaMetadata.retag()).build()) }
    }
    refreshLook()
  }

  // ------------------------------------------------------------ hands-free (voice, gestures, headset)

  internal fun handsFreeNext() = main.post { player?.let { if (it.mediaItemCount > 0) it.seekToNext() } }
  internal fun handsFreePrevious() = main.post { player?.seekToPrevious() }
  internal fun handsFreePause() = main.post { player?.pause() }
  internal fun handsFreePlay() = main.post { player?.let { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } }
  internal fun handsFreeShuffle(on: Boolean) = main.post { player?.shuffleModeEnabled = on }
  internal fun handsFreeRepeat(mode: Int) = main.post { player?.repeatMode = mode }

  /** Plays songs found by a voice command, replacing the queue. */
  internal fun playFromVoice(files: List<FileItem>) = main.post {
    val p = player ?: return@post
    _queue.value = files
    p.setMediaItems(files.map { it.toMediaItem() })
    p.prepare()
    p.play()
  }

  /** "Priyuraali from Aaha, by Vandemataram Srinivas" for "what's playing". */
  internal fun nowPlayingWords(): String? {
    val song = currentSong() ?: return null
    val film = LyricsQuery.cleanAlbum(song.songAlbum)
    val artist = song.songArtist.substringBefore(',').trim()
    return buildString {
      append(song.songTitle)
      if (film.isNotBlank()) append(" from ").append(film)
      if (artist.isNotBlank()) append(", by ").append(artist)
    }
  }

  const val SCRIPT_ORIGINAL = 0
  const val SCRIPT_LATIN = 1
  const val SCRIPT_BOTH = 2
  /** Metadata extra holding the real artist while the lock screen shows a lyric line instead. */
  const val BASE_ARTIST = "storiq_artist"

  private fun FileItem.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(uri)
    .setMediaMetadata(
      MediaMetadata.Builder()
        .setTitle(songTitle)
        .setArtist(songArtist.ifBlank { null })
        .setAlbumTitle(songAlbum.ifBlank { null })
        .setIsPlayable(true)
        .setIsBrowsable(false)
        .build()
    )
    .build()
}
