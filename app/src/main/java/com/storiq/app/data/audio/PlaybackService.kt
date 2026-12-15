package com.storiq.app.data.audio

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.Player
import com.storiq.app.R
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Executors
import com.storiq.app.MainActivity

/**
 * Background music: owns the player and a media session, so playback continues with the app closed
 * and shows the standard media notification (also lock screen, headset buttons, Bluetooth, Wear).
 * It is also a media library, so Android Auto can browse songs, favourites and playlists.
 */
@UnstableApi
class PlaybackService : MediaLibraryService() {
  private var session: MediaLibrarySession? = null
  private val io = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())
  private lateinit var tree: BrowseTree

  override fun onCreate() {
    super.onCreate()
    // A tee in the audio pipeline feeds the LED visualiser with what is actually being played.
    val renderers = tappedRenderers(this, SpectrumAnalyzer(AudioHub.tap), ToneProcessor(), KaraokeProcessor(), SoundLabProcessor())
    val player = ExoPlayer.Builder(this, renderers)
      .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
      .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
      .setWakeMode(C.WAKE_MODE_LOCAL)
      .setSeekBackIncrementMs(10_000)
      .setSeekForwardIncrementMs(10_000)
      .build()
    AudioHub.attach(this, player)

    val open = PendingIntent.getActivity(
      this, 0,
      Intent(this, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_OPEN_PLAYER, true)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    tree = BrowseTree(this)
    MusicLibrary.init(this)
    session = MediaLibrarySession.Builder(this, AlwaysNext(player), object : MediaLibrarySession.Callback {
        // Lock screen, notification, watch and car get two extra buttons: favourite and shuffle.
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
          val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
            .add(CMD_FAVOURITE).add(CMD_SHUFFLE).build()
          return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(commands)
            .setCustomLayout(extraButtons())
            .build()
        }

        // The headset's button: 1 press play / pause, 2 next, 3 previous, hold for a voice command.
        // Only real buttons (a wired or Bluetooth headset); the notification's own buttons act at once.
        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
          @Suppress("DEPRECATION")
          val key = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)) ?: return false
          val fromHeadset = key.deviceId > 0 || key.keyCode == android.view.KeyEvent.KEYCODE_HEADSETHOOK
          return fromHeadset && HandsFree.Headset.onKey(this@PlaybackService, session.player, key)
        }

        override fun onCustomCommand(
          session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle
        ): ListenableFuture<SessionResult> {
          val p = session.player
          when (customCommand.customAction) {
            ACTION_FAVOURITE -> p.currentMediaItem?.mediaId?.let { MusicLibrary.toggleFavourite(it) }
            ACTION_SHUFFLE -> p.shuffleModeEnabled = !p.shuffleModeEnabled
            else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
          }
          refreshButtons()
          return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
          session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(tree.root(), params))

        override fun onGetChildren(
          session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String,
          page: Int, pageSize: Int, params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = io.submit<LibraryResult<ImmutableList<MediaItem>>> {
          val all = tree.children(parentId)
          val from = (page * pageSize).coerceAtMost(all.size)
          val to = (from + pageSize).coerceAtMost(all.size)
          LibraryResult.ofItemList(ImmutableList.copyOf(all.subList(from, to)), params)
        }

        override fun onGetItem(
          session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> = io.submit<LibraryResult<MediaItem>> {
          tree.item(mediaId)?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        // A single song tapped in the car: play its whole list from that song.
        override fun onSetMediaItems(
          mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
          mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
          val single = mediaItems.singleOrNull()
          // StorIQ itself always sends the full list; only car / browser taps are expanded.
          if (single == null || controller.packageName == packageName) {
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
          }
          return io.submit<MediaSession.MediaItemsWithStartPosition> {
            val found = tree.listContaining(single.mediaId)
            if (found == null) {
              MediaSession.MediaItemsWithStartPosition(
                listOf(single.buildUpon().setUri(Uri.parse(single.mediaId)).build()), 0, startPositionMs
              )
            } else {
              val (files, index) = found
              mainExecutor.execute { AudioHub.setQueueFromBrowser(files) }
              MediaSession.MediaItemsWithStartPosition(tree.toMediaItems(files), index, startPositionMs)
            }
          }
        }

        // Play pressed on the lock screen, status bar card, headset or car after the app was
        // closed (or after Stop): carry on with the last queue, song and position.
        override fun onPlaybackResumption(
          mediaSession: MediaSession, controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
          resuming = true
          val future = io.submit<MediaSession.MediaItemsWithStartPosition> { resumeItems(controller) }
          // Media3 starts playing just after the future completes; give it a moment before the guard looks.
          future.addListener({ main.postDelayed({ resuming = false }, 1_000) }, mainExecutor)
          return future
        }

        private fun resumeItems(controller: MediaSession.ControllerInfo): MediaSession.MediaItemsWithStartPosition {
          val last = AudioHub.lastSession(this@PlaybackService)
          val files = tree.resumeList(last?.ids.orEmpty())
          if (files.isEmpty()) throw IllegalStateException("No songs on the phone")
          val index = files.indexOfFirst { it.id == last?.currentId }
          val start = if (index >= 0) index else 0
          val pos = if (index >= 0) last?.positionMs ?: 0L else 0L
          Log.i(TAG, "Resuming ${files.size} songs at #$start from ${pos / 1000}s for ${controller.packageName}")
          mainExecutor.execute { AudioHub.setQueueFromBrowser(files) }
          return MediaSession.MediaItemsWithStartPosition(tree.toMediaItems(files), start, pos)
        }

        // Items from a controller may arrive without their URI; it is kept in the media id.
        override fun onAddMediaItems(
          mediaSession: MediaSession,
          controller: MediaSession.ControllerInfo,
          mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
          mediaItems.map { it.buildUpon().setUri(it.localConfiguration?.uri ?: Uri.parse(it.mediaId)).build() }.toMutableList()
        )
      })
      .setSessionActivity(open)
      .build()

    // Keep the heart and shuffle buttons in step with the song, the shuffle switch and the app.
    player.addListener(object : Player.Listener {
      override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refreshButtons()
      override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = refreshButtons()
    })
    scope.launch { MusicLibrary.favourites.collect { refreshButtons() } }
  }

  private val scope = MainScope()

  /**
   * Next is always offered (lock screen, notification, headset, car), even on the last song of the
   * queue or a single song played from a search: there it carries on with the songs after it in
   * the library (A–Z), instead of the button vanishing.
   */
  private inner class AlwaysNext(private val exo: ExoPlayer) : androidx.media3.common.ForwardingPlayer(exo) {
    private fun nextCommand(c: Int) = c == Player.COMMAND_SEEK_TO_NEXT || c == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM

    override fun getAvailableCommands(): Player.Commands {
      val c = super.getAvailableCommands()
      return if (exo.mediaItemCount > 0) c.buildUpon().addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).build() else c
    }

    override fun isCommandAvailable(command: Int): Boolean =
      super.isCommandAvailable(command) || (nextCommand(command) && exo.mediaItemCount > 0)

    override fun seekToNext() {
      if (!exo.hasNextMediaItem() && continueWithLibrary()) exo.seekToNextMediaItem() else super.seekToNext()
    }

    override fun seekToNextMediaItem() {
      if (!exo.hasNextMediaItem() && continueWithLibrary()) exo.seekToNextMediaItem() else super.seekToNextMediaItem()
    }

    /** Adds the library's songs after the current one (A–Z, wrapping round), skipping any already queued. */
    private fun continueWithLibrary(): Boolean {
      val id = exo.currentMediaItem?.mediaId ?: return false
      val all = tree.resumeList(emptyList())
      val at = all.indexOfFirst { it.id == id }
      val queued = (0 until exo.mediaItemCount).map { exo.getMediaItemAt(it).mediaId }.toSet()
      val rest = (if (at >= 0) all.drop(at + 1) + all.take(at) else all).filter { it.id !in queued }
      if (rest.isEmpty()) return false
      exo.addMediaItems(tree.toMediaItems(rest))
      AudioHub.appendFromLibrary(rest)
      return true
    }
  }

  private fun extraButtons(): ImmutableList<CommandButton> {
    val p = session?.player
    val id = p?.currentMediaItem?.mediaId
    val fav = id != null && MusicLibrary.isFavourite(id)
    val shuffle = p?.shuffleModeEnabled == true
    @Suppress("DEPRECATION")
    return ImmutableList.of(
      CommandButton.Builder()
        .setDisplayName(if (fav) "Remove from favourites" else "Add to favourites")
        .setIconResId(if (fav) R.drawable.ic_notif_favorite else R.drawable.ic_notif_favorite_border)
        .setSessionCommand(CMD_FAVOURITE)
        .build(),
      CommandButton.Builder()
        .setDisplayName(if (shuffle) "Turn shuffle off" else "Turn shuffle on")
        .setIconResId(if (shuffle) R.drawable.ic_notif_shuffle_on else R.drawable.ic_notif_shuffle_off)
        .setSessionCommand(CMD_SHUFFLE)
        .build()
    )
  }

  private fun refreshButtons() {
    session?.setCustomLayout(extraButtons())
  }

  private companion object {
    const val TAG = "StorIQAudio"
    /** Same id Media3 uses for its player notification, so it simply replaces ours. */
    const val NOTIFICATION_ID = 1001
    const val START_CHANNEL = "storiq_playback_start"
    const val ACTION_FAVOURITE = "storiq.favourite"
    const val ACTION_SHUFFLE = "storiq.shuffle"
    val CMD_FAVOURITE = SessionCommand(ACTION_FAVOURITE, Bundle.EMPTY)
    val CMD_SHUFFLE = SessionCommand(ACTION_SHUFFLE, Bundle.EMPTY)
  }

  // ------------------------------------------------------------ "keeps stopping" guard
  //
  // Play/pause on the lock screen, status bar card or a headset while StorIQ is closed makes
  // Android start this service with startForegroundService(). Android then kills the app
  // ("StorIQ keeps stopping") unless a foreground notification appears within seconds. Media3
  // only shows one once music actually plays, so when nothing plays (nothing to resume, songs
  // missing, a pause key) we show a quiet one ourselves and then step down.

  private val main = Handler(Looper.getMainLooper())
  @Volatile private var resuming = false
  private var guardChecks = 0
  private var placeholder = false

  private val startGuard = object : Runnable {
    override fun run() {
      if (playbackOngoing()) return // Media3 is in the foreground with the player notification
      if (!placeholder) runCatching {
        ServiceCompat.startForeground(
          this@PlaybackService, NOTIFICATION_ID, startingNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
        placeholder = true
      }.onFailure { Log.w(TAG, "Could not show the starting notification", it) }
      if (resuming && guardChecks++ < 10) {
        main.postDelayed(this, 1_500) // still loading the last queue: look again shortly
        return
      }
      if (!playbackOngoing()) {
        Log.i(TAG, "Nothing to play after a media button; stepping down")
        ServiceCompat.stopForeground(this@PlaybackService, ServiceCompat.STOP_FOREGROUND_REMOVE)
        placeholder = false
        stopSelf()
      }
    }
  }

  private fun playbackOngoing(): Boolean {
    val p = session?.player ?: return false
    return p.mediaItemCount > 0 && p.playWhenReady &&
      (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)
  }

  private fun startingNotification(): android.app.Notification {
    NotificationManagerCompat.from(this).createNotificationChannel(
      NotificationChannelCompat.Builder(START_CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW).setName("Music starting").build()
    )
    return NotificationCompat.Builder(this, START_CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_storiq)
      .setContentTitle("StorIQ music")
      .setContentText("Starting…")
      .setSilent(true)
      .build()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val result = super.onStartCommand(intent, flags, startId)
    // Only when the button itself brought the service up (first start); later presses reach a
    // service that already has its notification.
    if (intent?.action == Intent.ACTION_MEDIA_BUTTON && startId == 1) {
      guardChecks = 0
      main.removeCallbacks(startGuard)
      main.postDelayed(startGuard, 2_000)
    }
    return result
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

  /** Swiping the app away keeps music playing; if it is paused, the service goes away too. */
  override fun onTaskRemoved(rootIntent: Intent?) {
    val p = session?.player
    if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
  }

  override fun onDestroy() {
    scope.cancel()
    main.removeCallbacksAndMessages(null)
    AudioHub.detach()
    session?.run {
      player.release()
      release()
    }
    session = null
    io.shutdown()
    super.onDestroy()
  }
}
