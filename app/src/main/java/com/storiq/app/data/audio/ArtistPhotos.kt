package com.storiq.app.data.audio

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Singers' photos for the Artists list, found on Deezer's public artist search (no account; only
 * the singer's name is sent) once the user turns them on, and kept in StorIQ's private storage.
 *
 * A group like "Karthik, Chitra" shows its first singer. A photo is used only for an exact name
 * match with a real picture and some listeners, so a label ("DRGM") or a stranger with the same
 * name isn't shown. Per singer it remembers a photo file, "none" (tried again after a month) or
 * "off" (the user said it's the wrong photo).
 */
object ArtistPhotos {
  private const val TAG = "StorIQArtists"
  private const val RETRY_MS = 30L * 24 * 3600_000
  /** Fewer listeners than this and the match is too likely to be someone else with the name. */
  private const val MIN_FANS = 100

  private var prefs: SharedPreferences? = null
  private fun init(context: Context): SharedPreferences =
    prefs ?: context.applicationContext.getSharedPreferences("storiq_artist_photos", Context.MODE_PRIVATE).also { prefs = it }

  private val _changes = MutableStateFlow(0)
  /** Bumps when a photo is found or removed, so lists redraw. */
  val changes: StateFlow<Int> = _changes.asStateFlow()

  /** The user turned singers' photos on (looks them up online). */
  fun enabled(context: Context) = init(context).getBoolean("on", false)
  fun setEnabled(context: Context, on: Boolean) { init(context).edit().putBoolean("on", on).apply(); _changes.value++ }

  // Short forms in song tags → the name the singer is listed under.
  private val aliases = mapOf(
    "spb" to "S. P. Balasubrahmanyam", "balu" to "S. P. Balasubrahmanyam", "spbalu" to "S. P. Balasubrahmanyam", "spbalasubramanyam" to "S. P. Balasubrahmanyam",
    "spbalasubrahmanyam" to "S. P. Balasubrahmanyam", "spbalasubramaniam" to "S. P. Balasubrahmanyam",
    "chitra" to "K. S. Chithra", "kschitra" to "K. S. Chithra", "kschithra" to "K. S. Chithra",
    "kk" to "KK", "arrahman" to "A. R. Rahman", "dsp" to "Devi Sri Prasad", "mmkeeravani" to "M. M. Keeravani",
    "keeravani" to "M. M. Keeravani", "sidsriram" to "Sid Sriram"
  )
  private val split = Regex("""\s*(?:,|&|/|;|\+|\s(?:feat\.?|ft\.?|featuring|and|with)\s)\s*""", RegexOption.IGNORE_CASE)

  /** Letters only, for comparing names ("S.P. Balasubrahmanyam" = "S. P. Balasubrahmanyam"). */
  fun key(name: String) = name.lowercase().filter { it in 'a'..'z' || it.isLetter() }

  /** The singer whose photo a group shows: its first name, in the form it's listed under. "" for none. */
  fun mainArtist(group: String): String {
    val first = group.split(split).map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    if (first.isEmpty() || first.equals("Unknown artist", true)) return ""
    return aliases[key(first)] ?: first
  }

  private fun dir(context: Context) = File(context.filesDir, "artists").apply { mkdirs() }

  /** The photo saved for this group's singer, if any. */
  fun cached(context: Context, group: String): File? {
    val name = mainArtist(group).ifEmpty { return null }
    val v = init(context).getString(key(name), null) ?: return null
    if (!v.startsWith("file:")) return null
    return File(dir(context), v.removePrefix("file:")).takeIf { it.exists() && it.length() > 0 }
  }

  /** Whether to look this singer up now: turned on, not looked up yet (or long enough ago), not removed. */
  fun shouldLook(context: Context, group: String): Boolean {
    if (!enabled(context)) return false
    val name = mainArtist(group).ifEmpty { return false }
    val v = init(context).getString(key(name), null) ?: return true
    return v.startsWith("none:") && System.currentTimeMillis() - (v.removePrefix("none:").toLongOrNull() ?: 0L) > RETRY_MS
  }

  /** "Wrong photo": don't show one for this singer again. */
  fun removePhoto(context: Context, group: String) {
    val name = mainArtist(group).ifEmpty { return }
    init(context).edit().putString(key(name), "off").apply()
    thumbs.evictAll()
    _changes.value++
  }

  private val thumbs = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
  }

  /** The group's photo as a small bitmap (cached), or null. */
  fun picture(context: Context, group: String, px: Int): Bitmap? {
    val f = cached(context, group) ?: return null
    thumbs.get(f.name + px)?.let { return it }
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, opts)
    var sample = 1
    while (opts.outWidth / (sample * 2) >= px && opts.outHeight / (sample * 2) >= px) sample *= 2
    val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    thumbs.put(f.name + px, bmp)
    return bmp
  }

  /** Looks the group's singer up online and saves the photo. Blocking: run off the main thread. */
  fun find(context: Context, group: String): File? {
    val name = mainArtist(group).ifEmpty { return null }
    val p = init(context)
    // "Karthik" and "Karthik, Chitra" share a singer: look each one up once.
    synchronized(inFlight) { if (!inFlight.add(key(name))) return null }
    try { return lookUp(context, p, name) } finally { synchronized(inFlight) { inFlight.remove(key(name)) } }
  }

  private val inFlight = HashSet<String>()

  private fun lookUp(context: Context, p: SharedPreferences, name: String): File? {
    p.getString(key(name), null)?.let { v -> if (v.startsWith("file:") || v == "off") return null }
    val body = get("https://api.deezer.com/search/artist?limit=10&q=" + URLEncoder.encode(name, "UTF-8")) ?: return null // offline: try later
    val url = pick(body, name)
    val file = url?.let { download(context, it) }
    p.edit().putString(key(name), if (file != null) "file:${file.name}" else "none:${System.currentTimeMillis()}").apply()
    if (file != null) { thumbs.evictAll(); _changes.value++ }
    return file
  }

  /** Same name (letters only), a real picture and enough listeners; the most listened first. */
  internal fun pick(body: String, name: String): String? {
    val data = runCatching { JSONObject(body).getJSONArray("data") }.getOrNull() ?: return null
    val want = key(name)
    return (0 until data.length()).map { data.getJSONObject(it) }
      .filter { key(it.optString("name")) == want && it.optInt("nb_fan") >= MIN_FANS }
      .filter { o -> o.optString("picture_big").let { it.isNotBlank() && !it.contains("/images/artist//") } }
      .maxByOrNull { it.optInt("nb_fan") }
      ?.optString("picture_big")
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
      // An empty or broken answer is not a photo.
      if (bytes.size < 1_000 || BitmapFactory.decodeByteArray(bytes, 0, bytes.size) == null) return@runCatching null
      out.writeBytes(bytes)
      out
    } finally { c.disconnect() }
  }.onFailure { Log.w(TAG, "Photo download failed", it) }.getOrNull()

  /** Deezer allows 50 requests in 5 seconds: keep a gentle gap between searches. */
  private var last = 0L
  private val lock = Any()

  private fun get(url: String): String? = synchronized(lock) {
    val wait = last + 400 - System.currentTimeMillis()
    if (wait > 0) Thread.sleep(wait)
    last = System.currentTimeMillis()
    runCatching {
      val c = URL(url).openConnection() as HttpURLConnection
      c.connectTimeout = 8_000
      c.readTimeout = 10_000
      c.setRequestProperty("Accept", "application/json")
      try {
        if (c.responseCode != 200) null else c.inputStream.bufferedReader().use { it.readText() }
      } finally { c.disconnect() }
    }.onFailure { Log.w(TAG, "Artist lookup failed", it) }.getOrNull()
  }
}
