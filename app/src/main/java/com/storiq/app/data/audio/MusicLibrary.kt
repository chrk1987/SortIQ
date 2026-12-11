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
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences("storiq_music_library", Context.MODE_PRIVATE)
    prefs = p
    _favourites.value = p.getStringSet("favourites", emptySet())!!.toSet()
    _playlists.value = runCatching {
      val o = JSONObject(p.getString("playlists", "{}")!!)
      buildMap {
        o.keys().forEach { name ->
          val a = o.getJSONArray(name)
          put(name, List(a.length()) { a.getString(it) })
        }
      }
    }.getOrDefault(emptyMap())
  }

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
   * at different quality). Very short sounds are ignored.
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
        if (sameCopy || sameSong) parent[find(i)] = find(j)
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
