package com.storiq.app.data.audio

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Voice commands: hold the headset button (or tap the mic in the player) and say "next",
 * "volume 40", "shuffle on", "repeat one", "play Priyuraali"… Listening happens only then, never
 * in the background, using the phone's speech recogniser (on the phone itself where it can).
 */
object VoiceCommands {
  private const val TAG = "StorIQVoice"

  sealed class Command {
    object Next : Command()
    object Previous : Command()
    object Pause : Command()
    object Play : Command()
    object Louder : Command()
    object Quieter : Command()
    object Mute : Command()
    object WhatsPlaying : Command()
    data class Volume(val percent: Int) : Command()
    data class Shuffle(val on: Boolean) : Command()
    /** Player.REPEAT_MODE_OFF / ONE / ALL. */
    data class Repeat(val mode: Int) : Command()
    data class Karaoke(val on: Boolean) : Command()
    data class Sleep(val minutes: Int) : Command()
    data class PlaySongs(val query: String) : Command()
  }

  // ------------------------------------------------------------ understanding

  private val numberWords = mapOf(
    "zero" to 0, "ten" to 10, "twenty" to 20, "thirty" to 30, "forty" to 40, "fourty" to 40, "fifty" to 50, "half" to 50,
    "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90, "hundred" to 100, "full" to 100, "max" to 100, "maximum" to 100
  )

  private fun has(t: String, vararg words: String) = words.any { w -> Regex("""(^|\s)${Regex.escape(w)}(\s|$)""").containsMatchIn(t) }

  /** What a spoken sentence asks for, or null when it isn't a command. English, with a few Telugu / Hindi words. */
  fun parse(spoken: String): Command? {
    val t = spoken.lowercase().replace(Regex("""[^a-z0-9% ]"""), " ").replace(Regex("""\s+"""), " ").trim()
    if (t.isEmpty()) return null
    val number = Regex("""\b(\d{1,3})\b""").find(t)?.groupValues?.get(1)?.toInt()
      ?: numberWords.entries.firstOrNull { has(t, it.key) }?.value

    // "play …" with a name is a request for songs; bare "play" is play.
    Regex("""^(?:please )?(?:play|put on|start|chalao|pettu|vinipinchu)\s+(?:the |some |a )?(?:song |songs )?(.+?)(?:\s+(?:song|songs|please|chalao|pettu))*$""").find(t)?.let { m ->
      val q = m.groupValues[1].trim()
      if (q.isNotEmpty() && q !in setOf("music", "it", "again", "next", "previous", "song", "songs")) return Command.PlaySongs(q)
    }
    return when {
      has(t, "what", "which") && has(t, "song", "playing", "this") -> Command.WhatsPlaying
      has(t, "karaoke") -> Command.Karaoke(!has(t, "off", "stop", "disable"))
      has(t, "shuffle") -> Command.Shuffle(!has(t, "off", "stop", "disable", "no"))
      has(t, "repeat", "loop") -> when {
        has(t, "off", "stop", "no", "disable") -> Command.Repeat(0)
        has(t, "all", "everything", "playlist", "queue") -> Command.Repeat(2)
        else -> Command.Repeat(1)
      }
      has(t, "sleep", "timer") && number != null && number > 0 -> Command.Sleep(number)
      has(t, "mute", "silent") -> Command.Mute
      has(t, "volume", "sound") && number != null -> Command.Volume(number.coerceIn(0, 100))
      has(t, "louder", "increase", "up", "raise", "more", "badhao", "penchu") && has(t, "volume", "sound", "louder", "it") -> Command.Louder
      has(t, "louder") -> Command.Louder
      has(t, "quieter", "softer", "lower", "decrease", "down", "reduce", "kam", "tagginchu") && has(t, "volume", "sound", "quieter", "softer", "it", "karo") -> Command.Quieter
      has(t, "quieter", "softer") -> Command.Quieter
      has(t, "next", "skip", "agla", "agala", "taruvata", "tarvata") -> Command.Next
      has(t, "previous", "back", "last", "before", "pichla", "mundu", "mundhu") -> Command.Previous
      has(t, "pause", "stop", "wait", "ruko", "band", "aapu", "apu", "aapandi") -> Command.Pause
      has(t, "play", "resume", "continue", "start", "chalao") -> Command.Play
      else -> null
    }
  }

  /**
   * Songs for "play …": a song by that name, else every song of that film, else of that singer.
   * Spelling may differ ("Priyuraali" / "priyurali").
   */
  fun findSongs(query: String, songs: List<FileItem>): List<FileItem> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val qKey = LyricsQuery.soundKey(q)
    val byTitle = songs.filter { LyricsQuery.soundsAlike(it.songTitle, q) }
      .ifEmpty { if (qKey.length >= 4) songs.filter { LyricsQuery.soundKey(it.songTitle).contains(qKey) } else emptyList() }
    if (byTitle.isNotEmpty()) return byTitle
    val film = q.replace(Regex("""\b(movie|film|songs?)\b""", RegexOption.IGNORE_CASE), "").trim()
    val byFilm = songs.filter { s -> LyricsQuery.cleanAlbum(s.songAlbum).let { it.isNotBlank() && LyricsQuery.soundsAlike(it, film) } }
    if (byFilm.isNotEmpty()) return byFilm
    val words = film.lowercase().split(' ').filter { it.length >= 3 }
    if (words.isEmpty()) return emptyList()
    return songs.filter { s -> s.songArtist.lowercase().let { a -> words.all { it in a } } }
  }

  // ------------------------------------------------------------ listening

  enum class Phase { IDLE, LISTENING, DONE, FAILED }
  class State(val phase: Phase, val heard: String = "", val reply: String = "")

  private val _state = MutableStateFlow(State(Phase.IDLE))
  val state: StateFlow<State> = _state.asStateFlow()

  /** True while the microphone is open (the music dips so you can be heard). */
  @Volatile var listening = false
    private set

  private val main by lazy { Handler(Looper.getMainLooper()) }
  private var recognizer: SpeechRecognizer? = null
  private var spokenReplies = false

  /**
   * Listens for one command. [spoken]: reply out loud too (headset button, screen off); from the
   * player the reply shows on screen.
   */
  fun listen(context: Context, spoken: Boolean = false) = main.post {
    val ctx = context.applicationContext
    if (listening) { stop(); return@post }
    spokenReplies = spoken
    if (!SmartVolume.hasMicPermission(ctx)) {
      finish(ctx, Phase.FAILED, "", "Allow the microphone for StorIQ to use voice commands")
      return@post
    }
    // On the phone first (works offline); Indian English, else US English, else the online recogniser.
    val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
    val attempts = buildList {
      if (onDevice) { add(true to "en-IN"); add(true to "en-US") }
      if (SpeechRecognizer.isRecognitionAvailable(ctx)) add(false to "en-IN")
    }
    if (attempts.isEmpty()) {
      finish(ctx, Phase.FAILED, "", "This phone has no speech recogniser")
      return@post
    }
    listening = true
    _state.value = State(Phase.LISTENING)
    attempt(ctx, attempts, 0)
  }

  private fun attempt(ctx: Context, attempts: List<Pair<Boolean, String>>, index: Int) {
    val (onDevice, language) = attempts[index]
    recognizer?.let { runCatching { it.destroy() } }
    val r = runCatching {
      if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
      else SpeechRecognizer.createSpeechRecognizer(ctx)
    }.getOrNull() ?: run { finish(ctx, Phase.FAILED, "", "Voice commands aren't available"); return }
    recognizer = r
    r.setRecognitionListener(object : RecognitionListener {
      override fun onResults(results: Bundle?) {
        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        handle(ctx, heard)
      }
      override fun onError(error: Int) {
        Log.i(TAG, "Recognition error $error (${if (onDevice) "on phone" else "online"}, $language)")
        // That language isn't on the phone (12, 13) or the engine is busy: try the next way.
        val tryNext = error == 12 || error == 13 || error == SpeechRecognizer.ERROR_CLIENT || error == 11 /* server disconnected */
        if (tryNext && index + 1 < attempts.size && listening) { main.post { attempt(ctx, attempts, index + 1) }; return }
        finish(ctx, Phase.FAILED, "", when (error) {
          SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that. Try \"next\" or \"volume 40\""
          SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow the microphone for StorIQ to use voice commands"
          SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice commands need the internet on this phone"
          else -> "Voice commands didn't work this time"
        })
      }
      override fun onPartialResults(partialResults: Bundle?) {
        val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        if (p.isNotBlank()) _state.value = State(Phase.LISTENING, p)
      }
      override fun onReadyForSpeech(params: Bundle?) = Unit
      override fun onBeginningOfSpeech() = Unit
      override fun onRmsChanged(rmsdB: Float) = Unit
      override fun onBufferReceived(buffer: ByteArray?) = Unit
      override fun onEndOfSpeech() = Unit
      override fun onEvent(eventType: Int, params: Bundle?) = Unit
    })
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
      .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
      .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
      .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
      .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
      .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
    runCatching { r.startListening(intent) }.onFailure {
      Log.w(TAG, "Couldn't listen", it)
      finish(ctx, Phase.FAILED, "", "Voice commands didn't work this time")
    }
  }

  /** Stops listening without doing anything. */
  fun stop() {
    recognizer?.let { runCatching { it.cancel(); it.destroy() } }
    recognizer = null
    listening = false
    _state.value = State(Phase.IDLE)
  }

  private fun handle(ctx: Context, heard: List<String>) {
    val text = heard.firstOrNull().orEmpty()
    // The recogniser's other guesses help when the first isn't a command ("next song" vs "nick song").
    val cmd = heard.firstNotNullOfOrNull { parse(it) }
    if (cmd == null) {
      finish(ctx, Phase.FAILED, text, if (text.isBlank()) "Didn't catch that" else "\"$text\" isn't a command I know")
      return
    }
    if (cmd is Command.PlaySongs) {
      // Reading the library takes a moment: off the main thread.
      Thread {
        val songs = runCatching { BrowseTree(ctx).songs() }.getOrDefault(emptyList())
        val found = findSongs(cmd.query, songs)
        main.post {
          if (found.isEmpty()) finish(ctx, Phase.FAILED, text, "Couldn't find \"${cmd.query}\" on this phone")
          else {
            AudioHub.playFromVoice(found)
            finish(ctx, Phase.DONE, text, if (found.size == 1) "Playing ${found[0].songTitle}" else "Playing ${found.size} songs")
          }
        }
      }.start()
      return
    }
    finish(ctx, Phase.DONE, text, run(ctx, cmd))
  }

  /** Carries out a command and returns what to tell the user. */
  private fun run(ctx: Context, cmd: Command): String {
    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    fun setVolume(percent: Int) = am.setStreamVolume(AudioManager.STREAM_MUSIC, (percent * max + 50) / 100, 0)
    fun nowPercent() = am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max.coerceAtLeast(1)
    return when (cmd) {
      Command.Next -> { AudioHub.handsFreeNext(); "Next song" }
      Command.Previous -> { AudioHub.handsFreePrevious(); "Previous song" }
      Command.Pause -> { AudioHub.handsFreePause(); "Paused" }
      Command.Play -> { AudioHub.handsFreePlay(); "Playing" }
      Command.Louder -> { setVolume((nowPercent() + 15).coerceAtMost(100)); "Volume ${nowPercent()}" }
      Command.Quieter -> { setVolume((nowPercent() - 15).coerceAtLeast(0)); "Volume ${nowPercent()}" }
      Command.Mute -> { setVolume(0); "Muted" }
      is Command.Volume -> { setVolume(cmd.percent); "Volume ${cmd.percent}" }
      is Command.Shuffle -> { AudioHub.handsFreeShuffle(cmd.on); if (cmd.on) "Shuffle on" else "Shuffle off" }
      is Command.Repeat -> {
        AudioHub.handsFreeRepeat(cmd.mode)
        when (cmd.mode) { 1 -> "Repeating this song"; 2 -> "Repeating all"; else -> "Repeat off" }
      }
      is Command.Karaoke -> { Karaoke.set(cmd.on); if (cmd.on) "Karaoke on" else "Karaoke off" }
      is Command.Sleep -> { AudioHub.setSleepTimer(cmd.minutes); "Stopping in ${cmd.minutes} minutes" }
      Command.WhatsPlaying -> AudioHub.nowPlayingWords() ?: "Nothing is playing"
      is Command.PlaySongs -> ""
    }
  }

  private fun finish(ctx: Context, phase: Phase, heard: String, reply: String) {
    recognizer?.let { runCatching { it.destroy() } }
    recognizer = null
    listening = false
    _state.value = State(phase, heard, reply)
    // From the headset the reply is spoken; in the player it shows on screen.
    if (spokenReplies && reply.isNotBlank()) Announcer.say(ctx, reply)
    // The note on screen goes away by itself.
    main.postDelayed({ if (_state.value.reply == reply && !listening) _state.value = State(Phase.IDLE) }, 4_000)
  }
}
