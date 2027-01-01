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
    LyricSearch.forget(songId)
    runCatching { file(context, songId).writeText(text) }.onFailure { Log.w(TAG, "Save failed", it) }
  }

  fun delete(context: Context, songId: String) { file(context, songId).delete() }

  /** The same song after a move, rename of its folder or re-index: its file name (its length is checked too). */
  internal fun nameKey(fileName: String): String = fileName.substringBeforeLast('.').lowercase().trim()

  /** Within 3 s: the same recording (a re-index can round the length differently). */
  internal fun sameLength(a: Long, b: Long): Boolean = a <= 0 || b <= 0 || abs(a - b) <= 3_000

  private const val LENGTH_TAG = "#storiq-length:"

  private fun byName(context: Context, song: com.storiq.app.data.FileItem) = file(context, "name:" + nameKey(song.title))

  /**
   * Keeps lyrics you pasted or picked for good: in StorIQ (by the song and by its name and length,
   * so a moved or re-indexed song still finds them) and as a standard .lrc file next to the song,
   * which survives reinstalling StorIQ, travels with the song when you share it, and other players
   * read too. The .lrc needs All files access (Android 11+); skipped quietly without it.
   */
  fun saveForSong(context: Context, song: com.storiq.app.data.FileItem, text: String): Boolean {
    save(context, song.id, text)
    runCatching { byName(context, song).writeText("$LENGTH_TAG${song.durationMs}\n$text") }
    return writeSidecar(context, song, text)
  }

  /** Lyrics that arrived as a .lrc file (for example with received songs): found by the song's name. */
  fun saveByName(context: Context, songFileName: String, text: String) {
    runCatching { file(context, "name:" + nameKey(songFileName)).writeText("${LENGTH_TAG}0\n$text") }
  }

  /** Saved lyrics for [song]: by its id, else by its name and length. */
  fun loadForSong(context: Context, song: com.storiq.app.data.FileItem): String? = load(context, song.id) ?: runCatching {
    val f = byName(context, song).takeIf { it.exists() } ?: return null
    val all = f.readText()
    val length = all.substringBefore('\n').removePrefix(LENGTH_TAG).toLongOrNull() ?: 0L
    if (!sameLength(length, song.durationMs)) return null
    all.substringAfter('\n').takeIf { it.isNotBlank() }
  }.getOrNull()

  @Suppress("DEPRECATION")
  private fun writeSidecar(context: Context, song: com.storiq.app.data.FileItem, text: String): Boolean = runCatching {
    val path = song.filePath ?: song.uri?.let { uri ->
      context.contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DATA), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } ?: return false
    val audio = File(path)
    val lrc = File(audio.parentFile ?: return false, audio.nameWithoutExtension + ".lrc")
    lrc.writeText(text)
    true
  }.onFailure { Log.i(TAG, "No .lrc next to the song: ${it.message}") }.getOrDefault(false)

  /**
   * Looks the song up on LRCLIB; prefers synced lyrics and a length within a few seconds.
   * Blocking network call: run off the main thread. Null when nothing suitable was found.
   */
  fun fetchOnline(title: String, artist: String, album: String, durationMs: Long, lang: String? = null): String? {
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
    ) { o -> JSONObject(o).let { j -> if (otherLanguage(j, lang)) null else pick(j) } }
    fun search(query: String, sameName: String? = null) = attempt("$API/search?$query") { pickFromSearch(it, sec, sameName, lang) }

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
    // 4. Last: the film's own songs, for titles listed under a very different spelling. Only a song
    //    almost exactly as long (±3 s) is taken, and only when every song that close is the same one.
    if (movie.isNotBlank() && sec > 0) {
      budget = maxOf(budget, 1)
      attempt("$API/search?q=${enc(movie)}") { pickByLength(it, sec, lang) }?.let { filmMatched = true; return it }
    }
    return null
  }

  /** Set by the last [fetchOnline] when its lyrics came from step 4 (the film's song of the same length). */
  @Volatile var filmMatched = false
    private set

  /** Resets [filmMatched]; call before [fetchOnline]. */
  fun beginFetch() { filmMatched = false }

  private fun pickByLength(body: String, sec: Long, lang: String? = null): String? {
    val results = runCatching { JSONArray(body) }.getOrNull() ?: return null
    val close = (0 until results.length()).map { results.getJSONObject(it) }
      .filter { !it.optBoolean("instrumental", false) }
      .filter { !otherLanguage(it, lang) }
      .filter { abs(it.optDouble("duration", 0.0) - sec) <= 3 }
    if (close.isEmpty()) return null
    val first = close.first().optString("trackName")
    // Two different songs of the film this long: can't tell which, so leave it to the user.
    if (close.any { !LyricsQuery.soundsAlike(it.optString("trackName"), first) }) return null
    return close.sortedBy { if (it.isNull("syncedLyrics") || it.optString("syncedLyrics").isBlank()) 1 else 0 }
      .firstNotNullOfOrNull { pick(it) }
  }

  /** One song from a search by name: what the list shows, and its lyrics. */
  class Found(
    val title: String, val artist: String, val album: String, val durationSec: Int,
    val synced: String?, val plain: String?
  )

  /**
   * Searches LRCLIB for a name the user typed (the song's own tags may be spelled differently).
   * When the name finds nothing, the song's [film] (album) is searched too: old film songs are
   * often listed under another spelling ("Nuvvu Whistlesthe" is "Nuvvu vijilesthey" on LRCLIB).
   * Songs as long as this one come first, then sound-alike titles, then synced lyrics. Null when offline.
   */
  fun searchByName(title: String, artist: String, durationMs: Long, film: String = ""): List<Found>? {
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
      LyricsQuery.coreTitle(title).takeIf { it.isNotBlank() && it != title.trim() }?.let { add("q=${enc(it)}") }
      // Last: the film. Its songs come back, and the one as long as this song is listed first.
      val f = film.trim()
      if (f.isNotBlank() && !f.equals(artist.trim(), ignoreCase = true)) {
        LyricsQuery.keyWord(title)?.let { add("track_name=${enc(it)}&album_name=${enc(f)}") }
        add("q=${enc(f)}")
      }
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
          .thenBy { if (LyricsQuery.soundsAlike(it.title, title)) 0 else 1 }
          .thenBy { if (it.synced != null) 0 else 1 }
      )
      .take(30)
  }

  /** Song names in another script (Devanagari, Telugu…) in Latin letters, as most online lyrics are listed. */
  private fun latin(title: String): String? = Transliteration.toLatin(title)?.lowercase()

  /**
   * True when a result is in another language than the song's: film songs are dubbed into Telugu,
   * Hindi, Tamil… with the same length, and names are often wrong, so the lyrics' script decides.
   */
  private fun otherLanguage(o: JSONObject, lang: String?): Boolean {
    if (lang == null) return false
    val text = (if (o.isNull("syncedLyrics")) null else o.optString("syncedLyrics")) ?: (if (o.isNull("plainLyrics")) null else o.optString("plainLyrics")) ?: return false
    val script = YouTubeLyrics.scriptOf(text.take(1500)) ?: return false
    if (script == "latin") return false
    return script != lang
  }

  /** Best result from a search: the song's language, same length (±6 s), synced first; [sameName] also requires a sound-alike title. */
  private fun pickFromSearch(body: String, sec: Long, sameName: String? = null, lang: String? = null): String? {
    val results = runCatching { JSONArray(body) }.getOrNull() ?: return null
    val candidates = (0 until results.length()).map { results.getJSONObject(it) }
      .filter { !it.optBoolean("instrumental", false) }
      .filter { !otherLanguage(it, lang) }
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
