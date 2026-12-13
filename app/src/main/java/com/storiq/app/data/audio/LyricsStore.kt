package com.storiq.app.data.audio

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.abs

/**
 * Lyrics the user added (found online, pasted or imported), kept in StorIQ's private storage per
 * song and reused every time it plays. Online lookups use LRCLIB (lrclib.net), a free, open lyrics
 * database with synced lyrics: only the song title, artist, album and length are sent.
 */
object LyricsStore {
  private const val TAG = "StorIQLyrics"
  private const val API = "https://lrclib.net/api"
  private const val AGENT = "StorIQ-Android/1.0"

  private fun file(context: Context, songId: String): File {
    val hash = MessageDigest.getInstance("SHA-1").digest(songId.toByteArray()).joinToString("") { "%02x".format(it) }
    return File(File(context.filesDir, "lyrics").apply { mkdirs() }, "$hash.lrc")
  }

  fun load(context: Context, songId: String): String? =
    file(context, songId).takeIf { it.exists() }?.runCatching { readText() }?.getOrNull()?.takeIf { it.isNotBlank() }

  fun save(context: Context, songId: String, text: String) {
    runCatching { file(context, songId).writeText(text) }.onFailure { Log.w(TAG, "Save failed", it) }
  }

  fun delete(context: Context, songId: String) { file(context, songId).delete() }

  /**
   * Looks the song up on LRCLIB; prefers synced lyrics and a length within a few seconds.
   * Blocking network call: run off the main thread. Null when nothing suitable was found.
   */
  fun fetchOnline(title: String, artist: String, album: String, durationMs: Long): String? {
    if (title.isBlank()) return null
    val sec = durationMs / 1000
    val titles = LyricsQuery.titleVariants(title, latin(title))
    val artists = LyricsQuery.artistVariants(artist)
    val movie = LyricsQuery.cleanAlbum(album)
    // Most likely first; stops at the first hit. A cap keeps a song with no lyrics from taking long.
    var budget = 10
    val tried = HashSet<String>()
    fun attempt(url: String, read: (String) -> String?): String? {
      if (budget <= 0 || !tried.add(url)) return null
      budget--
      return get(url)?.let { runCatching { read(it) }.getOrNull() }
    }
    fun exact(t: String, a: String) = if (a.isBlank() || sec <= 0) null else attempt(
      "$API/get?track_name=${enc(t)}&artist_name=${enc(a)}" +
        (if (movie.isNotBlank()) "&album_name=${enc(movie)}" else "") + "&duration=$sec"
    ) { pick(JSONObject(it)) }
    fun search(query: String, sameName: String? = null) = attempt("$API/search?$query") { pickFromSearch(it, sec, sameName) }

    val t0 = titles.first()
    // 1. Exact match: full artist list, then just the main artist ("Arijit Singh, Pritam" → "Arijit Singh").
    artists.forEach { a -> exact(t0, a)?.let { return it } }
    // 2. Same film, title spelled another way ("Priya Ragale" / "Priya Raagale"): search the film for
    //    the title's first word and keep only a song that sounds the same and is as long.
    val latinTitle = titles.firstOrNull { t -> t.none { it.isLetter() && it.code > 0x24F } }
    val word = latinTitle?.let { LyricsQuery.keyWord(it) }
    if (movie.isNotBlank() && word != null) {
      search("track_name=${enc(word)}&album_name=${enc(movie)}", sameName = latinTitle)?.let { return it }
    }
    // 3. Each title form with each artist form, then free text with the film / album, then the title alone.
    titles.forEach { t ->
      artists.filter { it.isNotBlank() }.forEach { a -> search("track_name=${enc(t)}&artist_name=${enc(a)}")?.let { return it } }
      if (movie.isNotBlank()) search("q=${enc("$t $movie")}")?.let { return it }
      search("q=${enc(t)}")?.let { return it }
    }
    return null
  }

  /** One song from a search by name: what the list shows, and its lyrics. */
  class Found(
    val title: String, val artist: String, val album: String, val durationSec: Int,
    val synced: String?, val plain: String?
  )

  /**
   * Searches LRCLIB for a name the user typed (the song's own tags may be spelled differently).
   * Songs as long as this one come first, then those with synced lyrics. Null when offline.
   */
  fun searchByName(title: String, artist: String, durationMs: Long): List<Found>? {
    if (title.isBlank()) return emptyList()
    val sec = durationMs / 1000
    val query = if (artist.isBlank()) "q=${enc(title.trim())}"
      else "track_name=${enc(title.trim())}&artist_name=${enc(artist.trim())}"
    var body = get("$API/search?$query") ?: return null
    // Nothing yet: the words together (matches film names), then the first word of the title within
    // that film (other spellings: "Ragale" / "Raagale"), then the title alone.
    val more = buildList {
      if (artist.isNotBlank()) {
        add("q=${enc("${title.trim()} ${artist.trim()}")}")
        LyricsQuery.keyWord(title)?.let { add("track_name=${enc(it)}&album_name=${enc(artist.trim())}") }
      }
      add("q=${enc(title.trim())}")
    }
    for (q in more) {
      if (body.trim() != "[]") break
      body = get("$API/search?$q") ?: body
    }
    val results = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
    fun text(o: JSONObject, key: String) = if (o.isNull(key)) null else o.optString(key).takeIf { it.isNotBlank() }
    return (0 until results.length()).map { results.getJSONObject(it) }
      .filter { !it.optBoolean("instrumental", false) }
      .map {
        Found(
          it.optString("trackName"), it.optString("artistName"), text(it, "albumName").orEmpty(),
          it.optDouble("duration", 0.0).toInt(), text(it, "syncedLyrics"), text(it, "plainLyrics")
        )
      }
      .filter { it.synced != null || it.plain != null }
      .sortedWith(
        compareBy<Found> { if (sec > 0 && abs(it.durationSec - sec) <= 6) 0 else 1 }
          .thenBy { if (it.synced != null) 0 else 1 }
      )
      .take(30)
  }

  /**
   * Song names written in another script (Hindi in Devanagari, Telugu, Tamil…) as plain Latin letters,
   * since most online lyrics are listed that way. Hindi drops the unspoken final "a" (तुम → "tum").
   * Null when the title is already Latin or the phone can't transliterate (before Android 10).
   */
  private fun latin(title: String): String? {
    if (title.none { it.isLetter() && it.code > 0x24F }) return null
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return null
    return runCatching {
      val tr = android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII")
      title.split(Regex("\\s+")).joinToString(" ") { word ->
        var w = tr.transliterate(word).lowercase()
        // Last Devanagari mark: a bare consonant (no vowel sign, no virama) carries the unspoken "a".
        val last = word.lastOrNull { it.isLetter() || it.code in 0x0900..0x097F }?.code
        val bareConsonant = last != null && (last in 0x0915..0x0939 || last in 0x0958..0x095F)
        if (bareConsonant && w.endsWith("a") && w.length > 2) w = w.dropLast(1)
        w
      }.trim().ifBlank { null }
    }.getOrNull()
  }

  /** Best result from a search: same length (±6 s), synced first; [sameName] also requires a sound-alike title. */
  private fun pickFromSearch(body: String, sec: Long, sameName: String? = null): String? {
    val results = runCatching { JSONArray(body) }.getOrNull() ?: return null
    val candidates = (0 until results.length()).map { results.getJSONObject(it) }
      .filter { !it.optBoolean("instrumental", false) }
      .filter { sameName == null || LyricsQuery.soundsAlike(it.optString("trackName"), sameName) }
      .filter { sec <= 0 || abs(it.optDouble("duration", 0.0) - sec) <= 6 }
      .sortedWith(
        compareBy<JSONObject> { if (it.optString("syncedLyrics").isNullOrBlank() || it.isNull("syncedLyrics")) 1 else 0 }
          .thenBy { abs(it.optDouble("duration", 0.0) - sec) }
      )
    return candidates.firstNotNullOfOrNull { pick(it) }
  }

  private fun pick(o: JSONObject): String? {
    val synced = if (o.isNull("syncedLyrics")) null else o.optString("syncedLyrics")
    val plain = if (o.isNull("plainLyrics")) null else o.optString("plainLyrics")
    return synced?.takeIf { it.isNotBlank() } ?: plain?.takeIf { it.isNotBlank() }
  }

  private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

  private fun get(url: String): String? = runCatching {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 8_000
    c.readTimeout = 10_000
    c.setRequestProperty("User-Agent", AGENT)
    c.setRequestProperty("Accept", "application/json")
    try {
      if (c.responseCode != 200) null else c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
  }.onFailure { Log.w(TAG, "Lyrics lookup failed", it) }.getOrNull()
}
