package com.storiq.app.data.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Keep playing similar songs: when the queue is about to run out, StorIQ adds songs from your own
 * library that feel like the ones just played (tempo, brightness and energy, worked out on the
 * phone from a few seconds of each song), preferring the same singer, film and language.
 */
object SmartQueue {
  private const val TAG = "StorIQSmartQueue"
  private const val PREFS = "storiq_song_features"

  /** What a song feels like: beats per minute, brightness (0..1) and energy (dBFS). */
  data class Feel(val bpm: Float, val bright: Float, val energy: Float)

  private var prefs: SharedPreferences? = null
  private var appContext: Context? = null
  private val feels = java.util.concurrent.ConcurrentHashMap<String, Feel>()
  private val _on = MutableStateFlow(false)
  val on: StateFlow<Boolean> = _on.asStateFlow()
  @Volatile private var measuring: Thread? = null
  /** The song after which songs were last added (so it adds once per run-out). */
  private var extendedAfter: String? = null

  fun init(context: Context) {
    if (prefs != null) return
    appContext = context.applicationContext
    val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    prefs = p
    _on.value = p.getBoolean("on", false)
    p.all.forEach { (k, v) ->
      if (k == "on" || v !is String) return@forEach
      val parts = v.split(',').mapNotNull { it.toFloatOrNull() }
      if (parts.size == 3) feels[k] = Feel(parts[0], parts[1], parts[2])
    }
    if (_on.value) startMeasuring(context)
  }

  fun setOn(context: Context, value: Boolean) {
    init(context)
    _on.value = value
    prefs?.edit()?.putBoolean("on", value)?.apply()
    if (value) startMeasuring(context)
  }

  fun measured() = feels.size

  /** Other features (mood mixes, automatic sound) also need the library measured. */
  @Volatile private var wanted = false

  /** Starts measuring the library in the background even when the smart queue is off. */
  fun want(context: Context) {
    init(context)
    wanted = true
    startMeasuring(context)
  }

  fun feelOf(id: String?): Feel? = id?.let { feels[it] }

  /** As [want], once the player has started (used where no context is at hand). */
  fun wantIfReady() { appContext?.let { want(it) } }

  /** Every song measured so far. */
  fun allFeels(): Map<String, Feel> = HashMap(feels)

  /** The feel of one song, measuring it now if needed (blocking: a second or two). */
  fun feelNow(context: Context, id: String, uri: android.net.Uri, durationMs: Long): Feel? {
    init(context)
    feels[id]?.let { return it }
    if (durationMs in 1 until 45_000) return null
    val f = measure(context.applicationContext, FileItem(
      id = id, title = "", category = com.storiq.app.data.FileCategory.AUDIO, fileSize = "", fileSizeBytes = 0, date = "",
      uri = uri, durationMs = if (durationMs > 0) durationMs else 180_000
    )) ?: return null
    feels[id] = f
    prefs?.edit()?.putString(id, "${f.bpm},${f.bright},${f.energy}")?.apply()
    return f
  }

  /** Measures the library slowly in the background (a second or two per song, once). */
  private fun startMeasuring(context: Context) {
    if (measuring?.isAlive == true) return
    val app = context.applicationContext
    measuring = Thread({
      val songs = runCatching { BrowseTree(app).songs() }.getOrDefault(emptyList<FileItem>())
      for (s in songs) {
        if (!_on.value && !wanted) break
        if (feels.containsKey(s.id) || s.uri == null || s.durationMs < 45_000) continue
        val f = measure(app, s) ?: continue
        feels[s.id] = f
        prefs?.edit()?.putString(s.id, "${f.bpm},${f.bright},${f.energy}")?.apply()
        Thread.sleep(300)
      }
    }, "StorIQ-feel").apply { priority = Thread.MIN_PRIORITY; isDaemon = true; start() }
  }

  /** Called by the player as a song plays (main thread): true once, near the end of the queue's last song. */
  fun shouldExtend(currentId: String?, isLast: Boolean, leftMs: Long): Boolean {
    if (!_on.value || !isLast || currentId == null || leftMs > 25_000 || extendedAfter == currentId) return false
    extendedAfter = currentId
    return true
  }

  /** Songs like the last few in [queue] (blocking: reads the library; run off the main thread). */
  fun pick(queue: List<FileItem>): List<FileItem>? {
    val all = appContext?.let { runCatching { BrowseTree(it).songs() }.getOrNull() } ?: return null
    val seeds = queue.takeLast(3)
    val queued = queue.map { it.id }.toHashSet()
    val recent = MusicLibrary.recentIds(limit = 60).toHashSet()
    val candidates = all.filter { it.id !in queued && it.id !in recent && it.durationMs >= 60_000 }
      .ifEmpty { all.filter { it.id !in queued } }
    if (candidates.isEmpty() || seeds.isEmpty()) return null
    val ranked = candidates.map { c -> c to seeds.withIndex().sumOf { (i, s) -> distance(s, c) * (1.0 + i * 0.5) } }
      .sortedBy { it.second }
    // A little variety: ten from the closest thirty.
    return ranked.take(30).shuffled().take(10).sortedBy { it.second }.map { it.first }
  }

  /** Smaller = more alike. */
  private fun distance(a: FileItem, b: FileItem): Double {
    var d = 0.0
    val fa = feels[a.id]; val fb = feels[b.id]
    if (fa != null && fb != null) {
      // Tempo: half or double time counts as close.
      val ratio = maxOf(fa.bpm, fb.bpm) / minOf(fa.bpm, fb.bpm).coerceAtLeast(1f)
      val tempo = minOf(abs(ratio - 1f), abs(ratio - 2f) + 0.08f)
      d += tempo * 5 + abs(fa.bright - fb.bright) * 12 + abs(fa.energy - fb.energy) / 4
    } else d += 2.5
    val artistA = a.songArtist.substringBefore(',').trim().lowercase()
    if (artistA.isNotBlank() && b.songArtist.lowercase().contains(artistA)) d -= 1.2
    val filmA = LyricsQuery.cleanAlbum(a.songAlbum).lowercase()
    if (filmA.isNotBlank() && filmA == LyricsQuery.cleanAlbum(b.songAlbum).lowercase()) d -= 0.8
    if (script(a.songTitle) != script(b.songTitle)) d += 1.5
    return d
  }

  private fun script(s: String): Int = s.firstOrNull { it.isLetter() }?.let { Character.UnicodeBlock.of(it).hashCode() } ?: 0

  /** Two 8-second parts of the song: tempo from the beat pattern, brightness, energy. */
  private fun measure(context: Context, f: FileItem): Feel? {
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    return runCatching {
      ex.setDataSource(context, f.uri!!, null)
      val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
      ex.selectTrack(track)
      val format = ex.getTrackFormat(track)
      var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      codec = c
      c.configure(format, null, null, 0)
      c.start()
      var float = false
      val bpms = ArrayList<Float>(); var zc = 0L; var samples = 0L; var power = 0.0
      val durUs = f.durationMs * 1000
      for (at in listOf(durUs / 3, durUs * 2 / 3)) {
        ex.seekTo(at, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        c.flush()
        val endUs = at + 8_000_000
        val mono = ArrayList<Float>(rate * 8)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var guard = 0
        while (guard++ < 6000) {
          if (!inputDone) {
            val ii = c.dequeueInputBuffer(5_000)
            if (ii >= 0) {
              val n = ex.readSampleData(c.getInputBuffer(ii)!!, 0)
              if (n < 0 || ex.sampleTime > endUs) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
              else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
            }
          }
          val oi = c.dequeueOutputBuffer(info, 5_000)
          if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val of = c.outputFormat
            rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            float = Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
          } else if (oi >= 0) {
            val buf = c.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
            if (info.size > 0 && info.presentationTimeUs >= at) {
              val frameBytes = channels * (if (float) 4 else 2)
              repeat(info.size / frameBytes) {
                var s = 0f
                repeat(channels) { s += if (float) buf.getFloat() else buf.getShort() / 32768f }
                mono += s / channels
              }
            }
            c.releaseOutputBuffer(oi, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
          }
        }
        if (mono.size < rate * 3) continue
        for (i in 1 until mono.size) {
          if ((mono[i] >= 0) != (mono[i - 1] >= 0)) zc++
          power += mono[i] * mono[i]
        }
        samples += mono.size
        tempo(mono, rate)?.let { bpms += it }
      }
      if (samples == 0L || bpms.isEmpty()) return null
      Feel(
        bpms.sorted()[bpms.size / 2],
        (zc.toFloat() / samples * rate / 4000f).coerceIn(0f, 1f), // crossings per second, scaled
        (10 * log10(power / samples + 1e-12)).toFloat()
      )
    }.onFailure { Log.d(TAG, "Couldn't measure ${f.title}: ${it.message}") }.getOrNull().also {
      runCatching { codec?.stop() }; runCatching { codec?.release() }; ex.release()
    }
  }

  /** Beats per minute from the onsets (rises in loudness), 70..180. */
  internal fun tempo(x: List<Float>, rate: Int): Float? {
    val hop = rate / 100 // 10 ms
    val frames = x.size / hop
    if (frames < 300) return null
    val env = FloatArray(frames)
    for (f in 0 until frames) {
      var s = 0f
      for (j in f * hop until (f + 1) * hop) s += x[j] * x[j]
      env[f] = sqrt(s / hop)
    }
    val onset = FloatArray(frames) { if (it == 0) 0f else (env[it] - env[it - 1]).coerceAtLeast(0f) }
    val mean = onset.average().toFloat()
    for (i in onset.indices) onset[i] -= mean
    var bestLag = 0; var best = Float.NEGATIVE_INFINITY
    val minLag = 100 * 60 / 180; val maxLag = 100 * 60 / 70
    for (lag in minLag..maxLag) {
      var s = 0f
      for (i in 0 until frames - lag) s += onset[i] * onset[i + lag]
      // A gentle preference for usual tempos (around 115).
      val bpm = 6000f / lag
      val w = 1f - 0.15f * abs(bpm - 115f) / 65f
      if (s * w > best) { best = s * w; bestLag = lag }
    }
    return if (bestLag == 0 || best <= 0f) null else 6000f / bestLag
  }
}
