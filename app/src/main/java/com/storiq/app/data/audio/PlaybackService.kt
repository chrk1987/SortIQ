package com.storiq.app.data.audio

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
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
    val renderers = tappedRenderers(this, SpectrumAnalyzer(AudioHub.tap), ToneProcessor())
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
    session = MediaLibrarySession.Builder(this, player, object : MediaLibrarySession.Callback {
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
  }

  private companion object {
    const val TAG = "StorIQAudio"
    /** Same id Media3 uses for its player notification, so it simply replaces ours. */
    const val NOTIFICATION_ID = 1001
    const val START_CHANNEL = "storiq_playback_start"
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
