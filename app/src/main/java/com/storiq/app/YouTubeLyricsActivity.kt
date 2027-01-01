package com.storiq.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.storiq.app.data.AppThemeMode
import com.storiq.app.data.audio.YouTubeLyrics
import com.storiq.app.ui.screens.NotYouTubeNotice
import com.storiq.app.ui.screens.YouTubeLyricsScreen
import com.storiq.app.ui.theme.StorIQTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * "Share → StorIQ lyrics" from YouTube (or a link pasted in the music menu): the video in
 * YouTube's own player with its lyrics underneath.
 */
class YouTubeLyricsActivity : ComponentActivity() {
  /** (video id or "" for a playlist-only link, playlist id or null); null when it's not a YouTube link. */
  private var link by mutableStateOf<Pair<String, String?>?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    link = linkFrom(intent)
    enableEdgeToEdge()
    val settings = runBlocking { (application as StorIQApp).settings.settings.first() }
    setContent {
      val dark = when (settings.themeMode) {
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
        AppThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
      }
      StorIQTheme(darkTheme = dark, colorTheme = settings.colorTheme) {
        val l = link
        if (l == null) NotYouTubeNotice(onClose = ::finish) else YouTubeLyricsScreen(
          l.first, onClose = ::finish, listId = l.second,
          // Debug builds only: start muted, for silent checks on a test phone.
          muted = BuildConfig.DEBUG && intent?.getBooleanExtra("storiq_test_mute", false) == true
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    linkFrom(intent)?.let { link = it }
  }

  private fun linkFrom(i: Intent?): Pair<String, String?>? {
    val text = i?.getStringExtra(Intent.EXTRA_TEXT) ?: i?.dataString
    val id = YouTubeLyrics.videoId(text)
    val list = YouTubeLyrics.listId(text)
    return if (id == null && list == null) null else (id ?: "") to list
  }
}
