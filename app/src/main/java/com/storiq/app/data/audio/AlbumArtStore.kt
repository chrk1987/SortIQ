package com.storiq.app.data.audio

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import android.util.Size
import com.storiq.app.data.FileItem
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Real album covers for songs that have none, or only a download site's banner ("Music Downloaded
 * From …"). Covers come from the iTunes Search API (no account; only the song and film name are
 * sent) and are kept in StorIQ's private storage, one per album. The song files are never changed.
 *
 * Per song it remembers: a cover file, "none" (looked, nothing found; tried again after a week)
 * or "own" (the user chose the song's own picture).
 */
object AlbumArtStore {
  private const val TAG = "StorIQArt"
  private const val RETRY_MS = 7L * 24 * 3600_000
  /** The same picture in songs from this many different albums is a site banner, not a cover. */
  private const val BANNER_ALBUMS = 3

  private var prefs: SharedPreferences? = null
  private var hashes: SharedPreferences? = null
  /** Every song on the phone, read once per run for the banner check. */
  @Volatile private var library: List<FileItem>? = null

  private fun init(context: Context) {
    if (prefs != null) return
    prefs = context.applicationContext.getSharedPreferences("storiq_album_art", Context.MODE_PRIVATE)
    hashes = context.applicationContext.getSharedPreferences("storiq_album_art_hash", Context.MODE_PRIVATE)
  }

  private fun dir(context: Context) = File(context.filesDir, "art").apply { mkdirs() }

  /** The cover found for this song, if any. */
  fun cached(context: Context, songId: String): File? {
    init(context)
    val v = prefs?.getString(songId, null) ?: return null
    if (!v.startsWith("file:")) return null
    return File(dir(context), v.removePrefix("file:")).takeIf { it.exists() }
  }

  /** True when the user chose to keep the song's own picture. */
  fun keepsOwn(context: Context, songId: String): Boolean { init(context); return prefs?.getString(songId, null) == "own" }

  /** Use the song's own picture from now on (and don't look online for it again). */
  fun useOwn(context: Context, songId: String) { init(context); prefs?.edit()?.putString(songId, "own")?.apply(); changed() }

  /** Whether to look online for this song now: no answer yet, or "none" long enough ago. */
  fun shouldLook(context: Context, songId: String): Boolean {
    init(context)
    val v = prefs?.getString(songId, null) ?: return true
    return v.startsWith("none:") && System.currentTimeMillis() - (v.removePrefix("none:").toLongOrNull() ?: 0L) > RETRY_MS
  }

  // ------------------------------------------------------------ banners

  /** Hashes of pictures that are site banners (worked out once per run, then kept up to date). */
  @Volatile private var banners: Set<String>? = null
  private val bannerLock = Any()

  /**
   * Pictures shared by songs of [BANNER_ALBUMS] or more different films are a download site's
   * banner, not a cover. The first call looks at every song's picture once (small thumbnails).
   */
  private fun bannerSet(context: Context): Set<String> {
    banners?.let { return it }
    synchronized(bannerLock) {
      banners?.let { return it }
      val all = library ?: BrowseTree(context.applicationContext).songs().also { library = it }
      val albumsByHash = HashMap<String, HashSet<String>>()
      for (f in all) {
        val h = hashOf(context, f) ?: continue
        albumsByHash.getOrPut(h) { HashSet() } += LyricsQuery.cleanAlbum(f.songAlbum).lowercase().ifBlank { f.id }
      }
      return albumsByHash.filterValues { it.size >= BANNER_ALBUMS }.keys.also { banners = it }
    }
  }

  private fun isMusic(f: FileItem) = f.groupTag == com.storiq.app.data.StorageScanner.AUDIO_MUSIC || f.groupTag.isBlank()

  /** Whether the song's own picture is missing or is a site banner. */
  fun needsCover(context: Context, song: FileItem): Boolean {
    init(context)
    val own = hashOf(context, song) ?: return true // no picture at all
    return own in bannerSet(context)
  }

  /** Music that shows no real cover yet and hasn't been looked up lately (for "Find covers"). */
  fun needingCovers(context: Context, songs: List<FileItem>): List<FileItem> {
    init(context)
    return songs.filter { isMusic(it) && it.uri != null }.filter { f ->
      !keepsOwn(context, f.id) && cached(context, f.id) == null && shouldLook(context, f.id) && needsCover(context, f)
    }
  }

  // ------------------------------------------------------------ pictures for lists and the player

  private val thumbs = object : android.util.LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
  }

  /** Bumped whenever a cover is found or changed, so pictures on screen reload. */
  private val _changes = kotlinx.coroutines.flow.MutableStateFlow(0)
  val changes: kotlinx.coroutines.flow.StateFlow<Int> = _changes
  private fun changed() { thumbs.evictAll(); _changes.value++ }

  /**
   * The picture to show for a song, about [px] wide: the cover found online, else the song's own
   * picture unless it's a site banner; null for none (show the note icon). Blocking: call off the
   * main thread.
   */
  fun picture(context: Context, song: FileItem, px: Int): Bitmap? {
    init(context)
    if (!isMusic(song)) return null
    val key = "${song.id}#$px"
    thumbs.get(key)?.let { return it }
    val bmp = runCatching {
      cached(context, song.id)?.let { f ->
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= px) sample *= 2
        return@runCatching BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
      }
      val uri = song.uri ?: return@runCatching null
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@runCatching null
      if (!keepsOwn(context, song.id)) {
        val own = hashOf(context, song) ?: return@runCatching null
        if (own in bannerSet(context)) return@runCatching null
      }
      context.contentResolver.loadThumbnail(uri, Size(px, px), null)
    }.getOrNull()
    if (bmp != null) thumbs.put(key, bmp)
    return bmp
  }

  // ------------------------------------------------------------ fix all

  class FixProgress(val done: Int, val total: Int, val found: Int, val running: Boolean)

  private val _fix = kotlinx.coroutines.flow.MutableStateFlow<FixProgress?>(null)
  val fix: kotlinx.coroutines.flow.StateFlow<FixProgress?> = _fix
  private val fixThread = java.util.concurrent.Executors.newSingleThreadExecutor()

  /**
   * Looks up covers for [songs] in the background, once per film: the cover found for one song
   * is used for every song of that film. Progress in [fix].
   */
  fun fixAll(context: Context, songs: List<FileItem>) {
    if (_fix.value?.running == true || songs.isEmpty()) return
    val ctx = context.applicationContext
    init(ctx)
    _fix.value = FixProgress(0, songs.size, 0, true)
    fixThread.execute {
      var done = 0
      var found = 0
      val groups = songs.groupBy { LyricsQuery.cleanAlbum(it.songAlbum).lowercase().ifBlank { it.id } }
      for ((_, group) in groups) {
        // Try up to two songs of the film; then share what was found.
        var file: File? = null
        for (song in group.take(2)) {
          file = runCatching { find(ctx, song) }.getOrNull()
          if (file != null) break
        }
        prefs?.edit()?.apply {
          group.forEach { putString(it.id, if (file != null) "file:${file.name}" else "none:${System.currentTimeMillis()}") }
        }?.apply()
        done += group.size
        if (file != null) found += group.size
        _fix.value = FixProgress(done, songs.size, found, true)
        if (file != null) changed()
      }
      _fix.value = FixProgress(done, songs.size, found, false)
      changed()
    }
  }

  /** A 64-bit average hash of the song's embedded picture ("-" = none), cached by id and date. */
  private fun hashOf(context: Context, f: FileItem): String? {
    val key = "${f.id}@${f.dateMillis}"
    hashes?.getString(key, null)?.let { return it.takeIf { h -> h != "-" } }
    val h = runCatching {
      val uri = f.uri ?: return@runCatching null
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@runCatching null
      val bmp = context.contentResolver.loadThumbnail(uri, Size(64, 64), null)
      averageHash(bmp).also { bmp.recycle() }
    }.getOrNull()
    hashes?.edit()?.putString(key, h ?: "-")?.apply()
    return h
  }

  private fun averageHash(src: Bitmap): String {
    val small = Bitmap.createScaledBitmap(src, 8, 8, true)
    val px = IntArray(64).also { small.getPixels(it, 0, 8, 0, 0, 8, 8) }
    if (small !== src) small.recycle()
    val grey = px.map { ((it shr 16 and 0xFF) * 3 + (it shr 8 and 0xFF) * 6 + (it and 0xFF)) / 10 }
    val avg = grey.average()
    var bits = 0L
    grey.forEachIndexed { i, g -> if (g >= avg) bits = bits or (1L shl i) }
    return java.lang.Long.toHexString(bits)
  }

  // ------------------------------------------------------------ online

  /**
   * Looks the song's album cover up online and keeps it. Blocking network call: run off the main
   * thread. Returns the cover file, or null when nothing matched (remembered for a week).
   */
  fun find(context: Context, song: FileItem): File? {
    init(context)
    val title = song.songTitle
    val movie = LyricsQuery.cleanAlbum(song.songAlbum)
    val latinTitle = Transliteration.toLatin(title) ?: title
    val artist = LyricsQuery.artistVariants(song.songArtist).firstOrNull().orEmpty()
    val queries = listOfNotNull(
      if (movie.isNotBlank()) "$latinTitle $movie" else null,
      if (artist.isNotBlank()) "$latinTitle $artist" else null,
      latinTitle
    ).distinct()
    var url: String? = null
    for (q in queries) {
      val body = get("https://itunes.apple.com/search?entity=song&limit=15&country=IN&term=" + URLEncoder.encode(q, "UTF-8")) ?: break
      url = pick(body, latinTitle, movie)
      if (url != null) break
    }
    val file = url?.let { download(context, it.replace("100x100bb", "600x600bb")) }
    prefs?.edit()?.putString(song.id, if (file != null) "file:${file.name}" else "none:${System.currentTimeMillis()}")?.apply()
    if (file != null) changed()
    return file
  }

  /** The best cover: the same song from the same film, else the same song; albums before singles. */
  private fun pick(body: String, title: String, movie: String): String? {
    val results = runCatching { JSONObject(body).getJSONArray("results") }.getOrNull() ?: return null
    fun clean(s: String) = s.replace(Regex("""\((Original Motion Picture Soundtrack|From [^)]*|OST)\)""", RegexOption.IGNORE_CASE), "")
      .replace(Regex("""\s+-\s+(EP|Single)$""", RegexOption.IGNORE_CASE), "").trim()
    var best: String? = null
    var bestScore = 0
    for (i in 0 until results.length()) {
      val r = results.getJSONObject(i)
      val art = r.optString("artworkUrl100").takeIf { it.isNotBlank() } ?: continue
      val track = LyricsQuery.coreTitle(r.optString("trackName"))
      val album = clean(r.optString("collectionName"))
      val sameSong = LyricsQuery.soundsAlike(track, title)
      val sameFilm = movie.isNotBlank() && (LyricsQuery.soundsAlike(album, movie) || album.contains(movie, ignoreCase = true))
      val single = r.optString("collectionName").contains("Single", ignoreCase = true)
      val score = (if (sameSong) 4 else 0) + (if (sameFilm) 3 else 0) + (if (!single) 1 else 0)
      // A cover needs the song itself, or (for a film) the film.
      if ((sameSong || sameFilm) && score > bestScore) { best = art; bestScore = score }
    }
    return best
  }

  private fun download(context: Context, url: String): File? = runCatching {
    val name = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg"
    val out = File(dir(context), name)
    if (out.exists() && out.length() > 0) return@runCatching out
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 8_000
    c.readTimeout = 15_000
    try {
      if (c.responseCode != 200) return@runCatching null
      val bytes = c.inputStream.use { it.readBytes() }
      if (bytes.size < 1_000 || BitmapFactory.decodeByteArray(bytes, 0, bytes.size) == null) return@runCatching null
      out.writeBytes(bytes)
      out
    } finally { c.disconnect() }
  }.onFailure { Log.w(TAG, "Cover download failed", it) }.getOrNull()

  /** iTunes allows about 20 searches a minute: keep three seconds between them. */
  private var lastSearch = 0L
  private val searchLock = Any()

  internal fun get(url: String): String? = synchronized(searchLock) {
    val wait = lastSearch + 3_000 - System.currentTimeMillis()
    if (wait > 0) Thread.sleep(wait)
    lastSearch = System.currentTimeMillis()
    fetch(url)
  }

  private fun fetch(url: String): String? = runCatching {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 8_000
    c.readTimeout = 10_000
    c.setRequestProperty("Accept", "application/json")
    try {
      if (c.responseCode != 200) null else c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
  }.onFailure { Log.w(TAG, "Cover lookup failed", it) }.getOrNull()
}
