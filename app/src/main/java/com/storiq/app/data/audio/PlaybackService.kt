package com.storiq.app.data.audio

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.storiq.app.MainActivity

/**
 * Background music: owns the player and a media session, so playback continues with the app closed
 * and shows the standard media notification (also lock screen, headset buttons, Bluetooth, Wear).
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
  private var session: MediaSession? = null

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
    session = MediaSession.Builder(this, player)
      .setSessionActivity(open)
      .setCallback(object : MediaSession.Callback {
        // Items from a controller may arrive without their URI; it is kept in the media id.
        override fun onAddMediaItems(
          mediaSession: MediaSession,
          controller: MediaSession.ControllerInfo,
          mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
          mediaItems.map { it.buildUpon().setUri(it.localConfiguration?.uri ?: Uri.parse(it.mediaId)).build() }.toMutableList()
        )
      })
      .build()
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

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
    super.onDestroy()
  }
}
