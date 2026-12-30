package com.storiq.app.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Speaks short things over the music: the song's name as it starts, and replies to voice commands.
 * Uses the phone's own text-to-speech, so nothing goes online. The music dips while it speaks.
 */
object Announcer {
  private const val TAG = "StorIQSpeak"
  private var tts: TextToSpeech? = null
  private var ready = false
  private var pending: String? = null
  private var counter = 0

  /** True while speaking (the music dips). */
  @Volatile var speaking = false
    private set

  /** Starts the speech engine early so the first announcement isn't late. */
  fun warmUp(context: Context) {
    if (tts != null) return
    tts = TextToSpeech(context.applicationContext) { status ->
      ready = status == TextToSpeech.SUCCESS
      if (!ready) { Log.w(TAG, "Text to speech unavailable ($status)"); return@TextToSpeech }
      val t = tts ?: return@TextToSpeech
      // Indian English reads Indian song names more naturally; fall back to the phone's language.
      val india = Locale("en", "IN")
      if (t.isLanguageAvailable(india) >= TextToSpeech.LANG_AVAILABLE) t.language = india
      t.setSpeechRate(1.05f)
      t.setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
      )
      t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) { speaking = true }
        override fun onDone(utteranceId: String?) { speaking = false }
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) { speaking = false }
        override fun onError(utteranceId: String?, errorCode: Int) { speaking = false }
      })
      val lang = pendingLang
      pending?.let { if (lang != null) sayIn(context, it, lang) else say(context, it) }
      pending = null; pendingLang = null
    }
  }

  @Volatile private var pendingLang: String? = null

  /**
   * Says [text] in [language] (a code such as "te", "hi", "ml") when the phone has that voice,
   * else in the usual voice. False when the phone has no voice for it.
   */
  fun sayIn(context: Context, text: String, language: String): Boolean {
    val t = tts
    if (t == null || !ready) { pendingLang = language; pending = text; warmUp(context); return true }
    val loc = if (language == "en") Locale("en", "IN") else Locale(language, "IN")
    val ok = t.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE || t.isLanguageAvailable(Locale(language)) >= TextToSpeech.LANG_AVAILABLE
    if (ok) t.language = if (t.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE) loc else Locale(language)
    speaking = true
    t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "storiq${counter++}")
    return ok
  }

  /** Says [text] now, replacing anything still being said. */
  fun say(context: Context, text: String) {
    val t = tts
    if (t == null || !ready) { pending = text; warmUp(context); return }
    // Back to the usual voice after a meaning was read in another language.
    Locale("en", "IN").let { if (t.language?.language != "en" && t.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE) t.language = it }
    speaking = true // dip right away; the engine takes a moment to start
    t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "storiq${counter++}")
  }

  /** "Priyuraali, from Aaha": the song as it starts. */
  fun announceSong(context: Context, song: com.storiq.app.data.FileItem) {
    val title = song.songTitle
    val film = LyricsQuery.cleanAlbum(song.songAlbum)
    val artist = song.songArtist.substringBefore(',').trim()
    say(context, when {
      film.isNotBlank() -> "$title, from $film"
      artist.isNotBlank() -> "$title, by $artist"
      else -> title
    })
  }

  fun shutdown() {
    tts?.shutdown()
    tts = null
    ready = false
    speaking = false
  }
}
