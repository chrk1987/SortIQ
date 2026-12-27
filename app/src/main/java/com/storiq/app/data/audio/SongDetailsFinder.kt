package com.storiq.app.data.audio

import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Fills in missing song details (singer, film / album, year) from iTunes' public search, for
 * downloads saved without them. Only the song's name is sent. Nothing changes until the user
 * accepts a suggestion; accepted details are kept in StorIQ ([SongTags]), the file isn't touched.
 */
object SongDetailsFinder {
  data class Suggestion(val song: FileItem, val artist: String, val album: String, val year: String)

  data class Progress(val done: Int, val total: Int, val found: List<Suggestion>, val finished: Boolean = false)
  private val _progress = MutableStateFlow<Progress?>(null)
  val progress: StateFlow<Progress?> = _progress.asStateFlow()
  @Volatile private var stop = false

  /** Songs worth looking up: no singer or no album. */
  fun missing(audio: List<FileItem>): List<FileItem> = audio.filter {
    it.groupTag == com.storiq.app.data.StorageScanner.AUDIO_MUSIC && it.durationMs >= 60_000 &&
      (it.songArtist.isBlank() || it.songAlbum.isBlank() || it.songAlbum.equals(it.folder, ignoreCase = true))
  }

  fun stop() { stop = true }
  fun clear() { if (_progress.value?.finished != false) _progress.value = null }

  /** Looks up to [max] songs up (about 3 s each). Blocking: run on a background thread. */
  fun run(songs: List<FileItem>, max: Int = 60) {
    stop = false
    val list = songs.take(max)
    val found = mutableListOf<Suggestion>()
    _progress.value = Progress(0, list.size, emptyList())
    for ((i, s) in list.withIndex()) {
      if (stop) break
      lookup(s)?.let { found += it }
      _progress.value = Progress(i + 1, list.size, found.toList())
    }
    _progress.value = Progress(_progress.value?.done ?: 0, list.size, found.toList(), finished = true)
  }

  private fun lookup(song: FileItem): Suggestion? {
    val title = Transliteration.toLatin(song.songTitle) ?: song.songTitle
    val term = listOf(title, song.songArtist.substringBefore(',')).filter { it.isNotBlank() }.joinToString(" ")
    val body = AlbumArtStore.get("https://itunes.apple.com/search?entity=song&limit=15&country=IN&term=" + URLEncoder.encode(term, "UTF-8")) ?: return null
    val results = runCatching { JSONObject(body).getJSONArray("results") }.getOrNull() ?: return null
    val sec = song.durationMs / 1000
    for (i in 0 until results.length()) {
      val r = results.getJSONObject(i)
      val len = r.optLong("trackTimeMillis") / 1000
      if (!LyricsQuery.soundsAlike(LyricsQuery.coreTitle(r.optString("trackName")), title)) continue
      if (sec > 0 && len > 0 && abs(len - sec) > 5) continue
      val album = r.optString("collectionName")
        .replace(Regex("""\s*\((Original Motion Picture Soundtrack|From [^)]*|OST)\)""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+-\s+(EP|Single)$""", RegexOption.IGNORE_CASE), "").trim()
      val artist = r.optString("artistName").trim()
      val year = r.optString("releaseDate").take(4)
      // Nothing new to offer: skip.
      if (artist.equals(song.songArtist, ignoreCase = true) && album.equals(song.songAlbum, ignoreCase = true)) return null
      return Suggestion(song, artist, album, year)
    }
    return null
  }

  /** Keeps the accepted suggestions as the songs' details (the title stays as it is). */
  fun apply(list: List<Suggestion>) {
    list.forEach { s ->
      val old = SongTags.of(s.song.id)
      val album = if (s.year.isNotBlank() && !s.album.contains(s.year)) "${s.album} (${s.year})" else s.album
      SongTags.set(s.song.id, SongTags.Tags(old?.title, s.artist.ifBlank { null }, album.ifBlank { null }))
      AudioHub.songDetailsChanged(s.song.id)
    }
  }
}
