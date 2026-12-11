package com.storiq.app.data.audio

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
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

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

  /** Swiping the app away keeps music playing; if it is paused, the service goes away too. */
  override fun onTaskRemoved(rootIntent: Intent?) {
    val p = session?.player
    if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
  }

  override fun onDestroy() {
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
