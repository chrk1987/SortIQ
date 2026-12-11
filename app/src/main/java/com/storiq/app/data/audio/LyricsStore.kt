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
    // 1. Exact match (needs artist and length).
    if (artist.isNotBlank() && sec > 0) {
      val q = "track_name=${enc(title)}&artist_name=${enc(artist)}" +
        (if (album.isNotBlank()) "&album_name=${enc(album)}" else "") + "&duration=$sec"
      get("$API/get?$q")?.let { body ->
        pick(JSONObject(body))?.let { return it }
      }
    }
    // 2. Search with the artist, then by title alone (file tags are often wrong); closest length, synced first.
    val queries = listOfNotNull(
      if (artist.isNotBlank()) "track_name=${enc(title)}&artist_name=${enc(artist)}" else null,
      "q=${enc(title)}"
    )
    return queries.firstNotNullOfOrNull { q -> search(q, sec) }
  }

  private fun search(query: String, sec: Long): String? {
    val results = get("$API/search?$query")?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return null
    val candidates = (0 until results.length()).map { results.getJSONObject(it) }
      .filter { !it.optBoolean("instrumental", false) }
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
