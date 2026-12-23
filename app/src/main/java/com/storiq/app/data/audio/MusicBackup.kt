package com.storiq.app.data.audio

import android.content.Context
import android.net.Uri
import com.storiq.app.data.FileItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * Backs up everything you've built up in the music player to one file you choose (Downloads,
 * Drive…): favourites, playlists, play counts, saved lyrics and their timing, song keys, sound
 * settings (equalizer, tone, hearing, sound lab), LED and screen choices, and where long files stopped.
 *
 * Songs are known to Android by a number that's different on another phone or after the music is
 * copied again, so each song is also saved by its name, singer and length and matched back on restore.
 */
object MusicBackup {
  private const val FORMAT = "storiq-music-backup"
  private const val VERSION = 1

  /** Settings files that hold music data (the current queue and cached covers are left out). */
  private val PREFS = listOf(
    "storiq_music_library", "storiq_lyrics_offset", "storiq_audio_resume", "storiq_audio_fx",
    "storiq_audio_tone", "storiq_audio_fade", "storiq_audio_options", "storiq_audio_smart",
    "storiq_hearing", "storiq_led_display", "storiq_sound_lab", "storiq_song_tags",
    "storiq_player_look", "storiq_hands_free", "storiq_screen", "storiq_audio_ui", "storiq_ambience",
    "storiq_other_lyrics", "storiq_loudness", "storiq_device_volume", "storiq_video_resume"
  )

  private val SONG_ID = Regex("""content://media/external/audio/media/\d+""")

  data class Summary(val songs: Int, val favourites: Int, val playlists: Int, val lyrics: Int, val settings: Int)

  /** Writes the backup to [uri]. Blocking: run off the main thread. */
  fun export(context: Context, uri: Uri, audio: List<FileItem>): Summary {
    val root = JSONObject().put("format", FORMAT).put("version", VERSION).put("savedAt", System.currentTimeMillis())
    val prefs = JSONObject()
    var settings = 0
    PREFS.forEach { name ->
      val all = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
      if (all.isEmpty()) return@forEach
      val o = JSONObject()
      all.forEach { (k, v) ->
        val e = when (v) {
          is Boolean -> JSONObject().put("t", "b").put("v", v)
          is Int -> JSONObject().put("t", "i").put("v", v)
          is Long -> JSONObject().put("t", "l").put("v", v)
          is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
          is String -> JSONObject().put("t", "s").put("v", v)
          is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
          else -> null
        }
        if (e != null) { o.put(k, e); settings++ }
      }
      prefs.put(name, o)
    }
    root.put("prefs", prefs)
    // Every song the backup mentions, by name, so it can be found again.
    val text = prefs.toString()
    val used = SONG_ID.findAll(text).map { it.value }.toHashSet()
    val lyrics = JSONObject()
    audio.forEach { f -> LyricsStore.load(context, f.id)?.let { lyrics.put(f.id, it); used += f.id } }
    root.put("lyrics", lyrics)
    val songs = JSONObject()
    audio.filter { it.id in used }.forEach { f ->
      songs.put(f.id, JSONObject().put("title", f.songTitle).put("artist", f.songArtist).put("album", f.songAlbum)
        .put("name", f.title).put("sec", f.durationMs / 1000))
    }
    root.put("songs", songs)
    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(root.toString().toByteArray()) }
    MusicLibrary.init(context)
    return Summary(songs.length(), MusicLibrary.favourites.value.size, MusicLibrary.playlists.value.size, lyrics.length(), settings)
  }

  data class Restored(val summary: Summary, val matched: Int, val missing: Int)

  /**
   * Reads a backup from [uri] and puts it in place, matching songs to [audio] (this phone's songs).
   * StorIQ must restart afterwards to use it. Blocking: run off the main thread. Null if the file
   * isn't a StorIQ music backup.
   */
  fun restore(context: Context, uri: Uri, audio: List<FileItem>): Restored? {
    val root = context.contentResolver.openInputStream(uri)?.use { JSONObject(it.readBytes().decodeToString()) } ?: return null
    if (root.optString("format") != FORMAT) return null
    // Old id → this phone's id: same id with the same song first, else same name and length (±2 s).
    val songs = root.optJSONObject("songs") ?: JSONObject()
    val byId = audio.associateBy { it.id }
    fun key(t: String, a: String) = MusicLibrary.normalTitle(t) + "|" + a.lowercase().trim()
    val byName = audio.groupBy { key(it.songTitle, it.songArtist) }
    val byFile = audio.groupBy { it.title.lowercase() }
    val map = HashMap<String, String>()
    var missing = 0
    songs.keys().forEach { old ->
      val s = songs.getJSONObject(old)
      val sec = s.optLong("sec")
      fun close(f: FileItem) = kotlin.math.abs(f.durationMs / 1000 - sec) <= 2
      val same = byId[old]?.takeIf { it.songTitle == s.optString("title") && close(it) }
      val found = same
        ?: byName[key(s.optString("title"), s.optString("artist"))]?.firstOrNull(::close)
        ?: byFile[s.optString("name").lowercase()]?.firstOrNull(::close)
      if (found != null) map[old] = found.id else missing++
    }
    fun remap(text: String) = SONG_ID.replace(text) { m -> map[m.value] ?: m.value }

    val prefs = root.optJSONObject("prefs") ?: JSONObject()
    var settings = 0
    prefs.keys().forEach { name ->
      if (name !in PREFS) return@forEach
      val o = prefs.getJSONObject(name)
      val ed = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
      o.keys().forEach { k0 ->
        val e = o.getJSONObject(k0)
        val k = remap(k0)
        when (e.optString("t")) {
          "b" -> ed.putBoolean(k, e.getBoolean("v"))
          "i" -> ed.putInt(k, e.getInt("v"))
          "l" -> ed.putLong(k, e.getLong("v"))
          "f" -> ed.putFloat(k, e.getDouble("v").toFloat())
          "s" -> ed.putString(k, remap(e.getString("v")))
          "ss" -> ed.putStringSet(k, e.getJSONArray("v").let { a -> (0 until a.length()).map { remap(a.getString(it)) }.toSet() })
        }
        settings++
      }
      ed.commit()
    }
    val lyrics = root.optJSONObject("lyrics") ?: JSONObject()
    var lyricCount = 0
    lyrics.keys().forEach { old ->
      val id = map[old] ?: return@forEach
      LyricsStore.save(context, id, lyrics.getString(old))
      lyricCount++
    }
    val lib = context.getSharedPreferences("storiq_music_library", Context.MODE_PRIVATE)
    val favCount = lib.getStringSet("favourites", emptySet())?.size ?: 0
    val listCount = runCatching { JSONObject(lib.getString("playlists", "{}")!!).length() }.getOrDefault(0)
    return Restored(Summary(songs.length(), favCount, listCount, lyricCount, settings), map.size, missing)
  }

  /** Starts StorIQ again so every part reads the restored settings. */
  fun restartApp(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
      ?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK) ?: return
    context.startActivity(intent)
    android.os.Process.killProcess(android.os.Process.myPid())
  }
}
