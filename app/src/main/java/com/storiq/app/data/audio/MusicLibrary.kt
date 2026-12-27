package com.storiq.app.data.audio

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Favourites and playlists (by file id, kept on the phone), the duplicate-song finder and
 * "set as ringtone". Files that no longer exist are simply skipped when a list is shown.
 */
object MusicLibrary {
  private const val TAG = "StorIQLibrary"
  private var prefs: SharedPreferences? = null

  private val _favourites = MutableStateFlow<Set<String>>(emptySet())
  val favourites: StateFlow<Set<String>> = _favourites.asStateFlow()

  /** Playlist name → file ids in play order. Insertion-ordered. */
  private val _playlists = MutableStateFlow<Map<String, List<String>>>(emptyMap())
  val playlists: StateFlow<Map<String, List<String>>> = _playlists.asStateFlow()

  fun init(context: Context) {
    SongTags.init(context)
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences("storiq_music_library", Context.MODE_PRIVATE)
    prefs = p
    _favourites.value = p.getStringSet("favourites", emptySet())!!.toSet()
    _seenUpTo.value = p.getLong("new_seen", 0L)
    _playlists.value = runCatching {
      val o = JSONObject(p.getString("playlists", "{}")!!)
      buildMap {
        o.keys().forEach { name ->
          val a = o.getJSONArray(name)
          put(name, List(a.length()) { a.getString(it) })
        }
      }
    }.getOrDefault(emptyMap())
    _plays.value = runCatching {
      val o = JSONObject(p.getString("plays", "{}")!!)
      buildMap {
        o.keys().forEach { id ->
          val a = o.getJSONArray(id)
          put(id, PlayStat(a.getInt(0), a.getLong(1), IntArray(4) { i -> a.optInt(2 + i) }))
        }
      }
    }.getOrDefault(emptyMap())
  }

  // ------------------------------------------------------------ play history

  /** How often a song was played (past the first half minute) and when it was last played. */
  class PlayStat(val count: Int, val lastMillis: Long, /** Plays in the morning, afternoon, evening and night. */ val parts: IntArray = IntArray(4))

  /** 0 morning (5–12), 1 afternoon (12–17), 2 evening (17–21), 3 night. */
  fun dayPart(millis: Long = System.currentTimeMillis()): Int =
    when (java.util.Calendar.getInstance().apply { timeInMillis = millis }.get(java.util.Calendar.HOUR_OF_DAY)) {
      in 5..11 -> 0
      in 12..16 -> 1
      in 17..20 -> 2
      else -> 3
    }

  private val _plays = MutableStateFlow<Map<String, PlayStat>>(emptyMap())
  val plays: StateFlow<Map<String, PlayStat>> = _plays.asStateFlow()

  fun recordPlay(id: String) {
    val old = _plays.value[id]
    val now = System.currentTimeMillis()
    val parts = old?.parts?.copyOf() ?: IntArray(4)
    parts[dayPart(now)]++
    var map = _plays.value + (id to PlayStat((old?.count ?: 0) + 1, now, parts))
    // Keep the history small: the 500 most recently played songs.
    if (map.size > 500) map = map.entries.sortedByDescending { it.value.lastMillis }.take(500).associate { it.key to it.value }
    _plays.value = map
    val o = JSONObject()
    map.forEach { (k, s) -> o.put(k, JSONArray().put(s.count).put(s.lastMillis).apply { s.parts.forEach { put(it) } }) }
    prefs?.edit()?.putString("plays", o.toString())?.apply()
    // Plays per month, for song memories ("your most played song in March").
    val month = monthKey(now)
    val months = runCatching { JSONObject(prefs?.getString("months", "{}") ?: "{}") }.getOrDefault(JSONObject())
    val m = months.optJSONObject(month) ?: JSONObject().also { months.put(month, it) }
    m.put(id, m.optInt(id, 0) + 1)
    // Two years is plenty.
    months.keys().asSequence().toList().sorted().dropLast(24).forEach { months.remove(it) }
    prefs?.edit()?.putString("months", months.toString())?.apply()
  }

  private fun monthKey(millis: Long): String {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    return "%04d-%02d".format(java.util.Locale.US, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1)
  }

  /**
   * A small memory for a song as it starts: your most played song of an earlier month, a play
   * milestone, or a song you haven't heard in a long while. Null when there's nothing to say.
   */
  fun memoryFor(id: String?): String? {
    if (id == null) return null
    val now = System.currentTimeMillis()
    val thisMonth = monthKey(now)
    val months = runCatching { JSONObject(prefs?.getString("months", "{}") ?: "{}") }.getOrNull()
    if (months != null) {
      for (key in months.keys().asSequence().toList().sortedDescending()) {
        if (key == thisMonth) continue
        val m = months.optJSONObject(key) ?: continue
        var top: String? = null; var topCount = 0
        m.keys().forEach { k -> val n = m.optInt(k); if (n > topCount) { topCount = n; top = k } }
        if (top == id && topCount >= 3) {
          val (y, mo) = key.split('-').map { it.toInt() }
          val name = java.text.DateFormatSymbols.getInstance().months[mo - 1]
          return "Your most played song in $name $y"
        }
      }
    }
    val stat = _plays.value[id] ?: return null
    val next = stat.count + 1
    if (next in setOf(10, 25, 50, 100, 200, 500)) return "Your ${next}th time playing this song"
    val days = (now - stat.lastMillis) / 86_400_000L
    return when {
      days >= 365 -> "Last played over a year ago"
      days >= 60 -> "Last played ${days / 30} months ago"
      else -> null
    }
  }

  /** Ids of recently played songs, newest first. */
  fun recentIds(stats: Map<String, PlayStat> = _plays.value, limit: Int = 100): List<String> =
    stats.entries.sortedByDescending { it.value.lastMillis }.take(limit).map { it.key }

  /** Ids of the most played songs (played at least twice), most first. */
  fun mostPlayedIds(stats: Map<String, PlayStat> = _plays.value, limit: Int = 100): List<String> =
    stats.entries.filter { it.value.count >= 2 }
      .sortedWith(compareByDescending<Map.Entry<String, PlayStat>> { it.value.count }.thenByDescending { it.value.lastMillis })
      .take(limit).map { it.key }

  // ------------------------------------------------------------ favourites

  fun isFavourite(id: String) = id in _favourites.value

  fun toggleFavourite(id: String) {
    val now = _favourites.value.toMutableSet().apply { if (!add(id)) remove(id) }
    _favourites.value = now
    prefs?.edit()?.putStringSet("favourites", now)?.apply()
  }

  // ------------------------------------------------------------ playlists

  private fun savePlaylists(map: Map<String, List<String>>) {
    _playlists.value = map
    val o = JSONObject()
    map.forEach { (name, ids) -> o.put(name, JSONArray(ids)) }
    prefs?.edit()?.putString("playlists", o.toString())?.apply()
  }

  fun createPlaylist(name: String, ids: List<String> = emptyList()): Boolean {
    val n = name.trim()
    if (n.isEmpty() || n in _playlists.value) return false
    savePlaylists(_playlists.value + (n to ids.distinct()))
    return true
  }

  fun addToPlaylist(name: String, ids: List<String>) {
    val cur = _playlists.value[name] ?: return
    savePlaylists(_playlists.value + (name to (cur + ids).distinct()))
  }

  fun removeFromPlaylist(name: String, id: String) {
    val cur = _playlists.value[name] ?: return
    savePlaylists(_playlists.value + (name to cur - id))
  }

  fun deletePlaylist(name: String) = savePlaylists(_playlists.value - name)

  fun renamePlaylist(from: String, to: String): Boolean {
    val n = to.trim()
    if (from !in _playlists.value) return false
    if (n.isEmpty() || (n != from && n in _playlists.value)) return false
    savePlaylists(_playlists.value.entries.associate { (k, v) -> (if (k == from) n else k) to v })
    return true
  }

  // ------------------------------------------------------------ new songs

  /** Songs added in the last [NEW_DAYS] days count as new. */
  const val NEW_DAYS = 30

  private val _seenUpTo = MutableStateFlow(0L)
  /** Newest song date the user has seen in the New tab (songs after it are "new since you looked"). */
  val seenUpTo: StateFlow<Long> = _seenUpTo.asStateFlow()

  fun newSongs(audio: List<FileItem>, now: Long = System.currentTimeMillis()): List<FileItem> = audio
    .filter { it.groupTag == com.storiq.app.data.StorageScanner.AUDIO_MUSIC && it.dateMillis > now - NEW_DAYS * 86_400_000L }
    .sortedByDescending { it.dateMillis }

  /** New since the user last opened the New tab (0 on first use: nothing is flagged then). */
  fun unseenCount(audio: List<FileItem>): Int {
    val seen = _seenUpTo.value
    if (seen == 0L) return 0
    return newSongs(audio).count { it.dateMillis > seen }
  }

  fun markNewSeen(audio: List<FileItem>) {
    val newest = audio.maxOfOrNull { it.dateMillis } ?: return
    if (newest <= _seenUpTo.value) return
    _seenUpTo.value = newest
    prefs?.edit()?.putLong("new_seen", newest)?.apply()
  }

  // ------------------------------------------------------------ duplicates

  /** A set of files that are the same song; [keep] is the copy worth keeping (best quality). */
  data class DuplicateGroup(val keep: FileItem, val extras: List<FileItem>) {
    val all get() = listOf(keep) + extras
    val wastedBytes get() = extras.sumOf { it.fileSizeBytes }
  }

  private val copyMarks = Regex("""(\s*[-_ ]\s*copy(\s*\d+)?|\s*\(\d+\)|\s*\[\d+\]|[\s_-]+\d{1,2})$""")
  private val noise = Regex("""[^\p{L}\p{N}]+""")

  /** "Song (1).mp3", "Song - Copy.mp3", "song_2.MP3" → "song". */
  fun normalTitle(title: String): String {
    var t = SongNames.clean(title).lowercase().trim()
    repeat(3) { t = t.replace(copyMarks, "").trim() }
    return t.replace(noise, " ").trim()
  }

  /**
   * Same song saved more than once: identical size and length (a straight copy), or the same title
   * (ignoring "(1)", "- Copy", "_2"…) and artist with lengths within 2 seconds (e.g. two downloads
   * at different quality), or a title spelled another way from the same film and as long.
   * Very short sounds are ignored.
   */
  fun findDuplicates(audio: List<FileItem>): List<DuplicateGroup> {
    val songs = audio.filter { it.durationMs >= 10_000 }.sortedBy { it.durationMs }
    val parent = IntArray(songs.size) { it }
    fun find(i: Int): Int { var x = i; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
    val titles = songs.map { normalTitle(it.title) }
    for (i in songs.indices) {
      var j = i + 1
      while (j < songs.size && songs[j].durationMs - songs[i].durationMs <= 2_000) {
        val a = songs[i]; val b = songs[j]
        val sameCopy = a.fileSizeBytes == b.fileSizeBytes && abs(a.durationMs - b.durationMs) <= 1_000
        val sameArtist = a.songArtist.isBlank() || b.songArtist.isBlank() || a.songArtist.equals(b.songArtist, ignoreCase = true)
        val sameSong = titles[i].length >= 3 && titles[i] == titles[j] && sameArtist
        // Spelled differently ("Priyuraali" / "Priyuralli"), same film and length.
        val sameFilm = a.songAlbum.isNotBlank() && LyricsQuery.cleanAlbum(a.songAlbum).equals(LyricsQuery.cleanAlbum(b.songAlbum), ignoreCase = true)
        val spelling = !sameSong && sameFilm && abs(a.durationMs - b.durationMs) <= 2_000 &&
          titles[i].length >= 3 && titles[j].length >= 3 && LyricsQuery.soundsAlike(a.songTitle, b.songTitle)
        if (sameCopy || sameSong || spelling) parent[find(i)] = find(j)
        j++
      }
    }
    return songs.indices.groupBy { find(it) }.values
      .filter { it.size > 1 }
      .map { idx ->
        // Keep the biggest file (usually the best quality), then the oldest.
        val sorted = idx.map { songs[it] }.sortedWith(compareByDescending<FileItem> { it.fileSizeBytes }.thenBy { it.dateMillis })
        DuplicateGroup(sorted.first(), sorted.drop(1))
      }
      .sortedByDescending { it.wastedBytes }
  }

  // ------------------------------------------------------------ quality

  /** Average bitrate in kbit/s worked out from size and length (0 if unknown). */
  fun kbps(f: FileItem): Int = if (f.durationMs > 0) (f.fileSizeBytes * 8 / f.durationMs).toInt() else 0

  /**
   * Songs (not recordings / calls, which are meant to be small) of a minute or more saved
   * below 112 kbps: they sound dull or "watery", so a better copy is worth getting.
   */
  fun findLowQuality(audio: List<FileItem>): List<FileItem> = audio
    .filter { it.groupTag == com.storiq.app.data.StorageScanner.AUDIO_MUSIC && it.durationMs >= 60_000 }
    .filter { kbps(it) in 1 until LOW_KBPS }
    .sortedBy { kbps(it) }

  const val LOW_KBPS = 112

  // ------------------------------------------------------------ ringtone

  enum class ToneType(val label: String, val type: Int) {
    RINGTONE("Ringtone", RingtoneManager.TYPE_RINGTONE),
    NOTIFICATION("Notification sound", RingtoneManager.TYPE_NOTIFICATION),
    ALARM("Alarm sound", RingtoneManager.TYPE_ALARM)
  }

  fun canSetTones(context: Context) = Settings.System.canWrite(context)

  /** Opens the "Modify system settings" page for StorIQ (needed once to change ringtones). */
  fun requestToneAccess(context: Context) {
    context.startActivity(
      Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
  }

  /** True when set; false if not allowed yet or the phone refused. */
  fun setAsTone(context: Context, file: FileItem, tone: ToneType): Boolean {
    val uri = file.uri ?: return false
    if (!canSetTones(context)) return false
    return runCatching { RingtoneManager.setActualDefaultRingtoneUri(context, tone.type, uri); true }
      .onFailure { Log.w(TAG, "Setting ${tone.label} failed", it) }
      .getOrDefault(false)
  }
}
