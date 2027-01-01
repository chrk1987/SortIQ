package com.storiq.app.data.audio

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

/**
 * Lyrics for the whole library, fetched in the background on Wi-Fi (never mobile data) while the
 * battery isn't low, a batch a day, and kept for offline. Songs not found are tried again after a month.
 */
object LibraryLyrics {
  private const val TAG = "StorIQLibLyrics"
  private const val WORK = "storiq_library_lyrics"
  private const val PREFS = "storiq_library_lyrics"
  private const val BATCH = 200
  private const val RETRY_MS = 30L * 24 * 3600_000

  private val _on = MutableStateFlow(false)
  val on: StateFlow<Boolean> = _on.asStateFlow()

  /** Songs with lyrics kept, songs in all (after the last run); null before the first. */
  data class Status(val have: Int, val total: Int)
  private val _status = MutableStateFlow<Status?>(null)
  val status: StateFlow<Status?> = _status.asStateFlow()

  private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun init(context: Context) {
    val p = prefs(context)
    _on.value = p.getBoolean("on", false)
    if (p.contains("have")) _status.value = Status(p.getInt("have", 0), p.getInt("total", 0))
  }

  fun setOn(context: Context, v: Boolean) {
    _on.value = v
    prefs(context).edit().putBoolean("on", v).apply()
    val wm = WorkManager.getInstance(context)
    if (!v) { wm.cancelUniqueWork(WORK); wm.cancelUniqueWork("$WORK-now"); return }
    val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build()
    wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
      PeriodicWorkRequestBuilder<Worker>(1, TimeUnit.DAYS).setConstraints(constraints).build())
    // And a first batch as soon as there's Wi-Fi.
    wm.enqueueUniqueWork("$WORK-now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Worker>().setConstraints(constraints).build())
  }

  class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
      val ctx = applicationContext
      val p = prefs(ctx)
      if (!p.getBoolean("on", false)) return Result.success()
      val songs = runCatching { BrowseTree(ctx).songs() }.getOrDefault(emptyList())
      val now = System.currentTimeMillis()
      var have = 0
      var tried = 0
      val edit = p.edit()
      for (song in songs) {
        if (LyricsStore.loadForSong(ctx, song) != null || song.uri?.let { LyricsReader.sidecar(ctx, it) } != null) { have++; continue }
        val key = "t_" + song.id.hashCode()
        if (now - p.getLong(key, 0L) < RETRY_MS || tried >= BATCH || isStopped) continue
        tried++
        LyricsStore.beginFetch()
        val text = runCatching { LyricsStore.fetchOnline(song.songTitle, song.songArtist, song.songAlbum, song.durationMs, YouTubeLyrics.songLanguage(ctx, song)) }.getOrNull()
        if (text != null && LyricsReader.parse(text, "online (LRCLIB)") != null) { LyricsStore.saveForSong(ctx, song, text); have++ }
        else edit.putLong(key, now)
        Thread.sleep(400) // gentle on the free service
      }
      edit.putInt("have", have).putInt("total", songs.size).apply()
      _status.value = Status(have, songs.size)
      Log.i(TAG, "Library lyrics: $have of ${songs.size} songs have lyrics ($tried looked up)")
      return Result.success()
    }
  }
}
