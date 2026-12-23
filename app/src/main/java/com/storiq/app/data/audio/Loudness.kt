package com.storiq.app.data.audio

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteOrder
import kotlin.math.log10

/**
 * How loud each song is (average level in dBFS), measured while it plays or by "Measure all songs".
 * Used to find songs recorded much quieter than the rest, and to set Auto volume right from the
 * first second of a song it has measured before. Nothing leaves the phone.
 */
object Loudness {
  private const val TAG = "StorIQLoudness"
  private const val PREFS = "storiq_loudness"
  /** A song this much quieter than your usual level counts as quiet. */
  const val QUIET_BELOW_DB = 6f
  /** Fewer measured songs than this don't say what "usual" is yet. */
  const val MIN_MEASURED = 20

  private var prefs: SharedPreferences? = null
  private val _levels = MutableStateFlow<Map<String, Float>>(emptyMap())
  val levels: StateFlow<Map<String, Float>> = _levels.asStateFlow()

  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    prefs = p
    _levels.value = p.all.mapNotNull { (k, v) -> (v as? Float)?.let { k to it } }.toMap()
  }

  fun level(id: String?): Float = id?.let { _levels.value[it] } ?: Float.NaN

  fun record(id: String, db: Float) {
    if (db.isNaN() || db < -70f) return
    _levels.value = _levels.value + (id to db)
    prefs?.edit()?.putFloat(id, db)?.apply()
  }

  /** Your usual level: the middle of all measured songs. */
  fun typicalDb(levels: Map<String, Float> = _levels.value): Float {
    if (levels.size < MIN_MEASURED) return Float.NaN
    val sorted = levels.values.sorted()
    return sorted[sorted.size / 2]
  }

  /** Measured songs at least [QUIET_BELOW_DB] below the usual level, quietest first. */
  fun quietSongs(audio: List<FileItem>, levels: Map<String, Float> = _levels.value): List<FileItem> {
    val typical = typicalDb(levels)
    if (typical.isNaN()) return emptyList()
    return audio.filter { f -> levels[f.id]?.let { it <= typical - QUIET_BELOW_DB } == true }
      .sortedBy { levels[it.id] }
  }

  // ------------------------------------------------------------ measuring files

  data class Scan(val done: Int, val total: Int, val finished: Boolean = false)
  private val _scan = MutableStateFlow<Scan?>(null)
  val scan: StateFlow<Scan?> = _scan.asStateFlow()
  @Volatile private var stop = false

  fun stopScan() { stop = true }

  /** Measures songs not measured yet (blocking: run off the main thread). */
  fun measureAll(context: Context, audio: List<FileItem>) {
    init(context)
    stop = false
    val todo = audio.filter { it.uri != null && it.durationMs >= 30_000 && it.id !in _levels.value }
    _scan.value = Scan(0, todo.size)
    for ((i, f) in todo.withIndex()) {
      if (stop) break
      measureFile(context, f)?.let { record(f.id, it) }
      _scan.value = Scan(i + 1, todo.size)
    }
    _scan.value = _scan.value?.copy(finished = true)
  }

  /**
   * Decodes three 4-second parts of the song (a quarter, half and three-quarters in) and averages
   * their level, skipping near-silence the way Auto volume does. Null when the file can't be read.
   */
  private fun measureFile(context: Context, f: FileItem): Float? {
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    return runCatching {
      ex.setDataSource(context, f.uri!!, null)
      val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
      ex.selectTrack(track)
      val format = ex.getTrackFormat(track)
      val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      codec = c
      c.configure(format, null, null, 0)
      c.start()
      var power = 0.0
      var frames = 0L
      val durUs = f.durationMs * 1000
      for (at in listOf(durUs / 4, durUs / 2, durUs * 3 / 4)) {
        ex.seekTo(at, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        c.flush()
        val endUs = at + 4_000_000
        var inputDone = false
        val info = MediaCodec.BufferInfo()
        var guard = 0
        while (guard++ < 4000) {
          if (!inputDone) {
            val ii = c.dequeueInputBuffer(5_000)
            if (ii >= 0) {
              val buf = c.getInputBuffer(ii)!!
              val n = ex.readSampleData(buf, 0)
              if (n < 0 || ex.sampleTime > endUs) {
                c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
              } else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
            }
          }
          val oi = c.dequeueOutputBuffer(info, 5_000)
          if (oi >= 0) {
            val out = c.getOutputBuffer(oi)
            if (out != null && info.size > 0 && info.presentationTimeUs >= at) {
              val sb = out.order(ByteOrder.nativeOrder()).asShortBuffer()
              // 50 ms blocks, like the player's analyser; quiet gaps don't pull the level down.
              val block = 4410
              var sum = 0.0; var n = 0
              while (sb.hasRemaining()) {
                val s = sb.get() / 32768.0
                sum += s * s; n++
                if (n == block || !sb.hasRemaining()) {
                  val ms = sum / n
                  if (ms > 1e-5) { power += ms; frames++ } // -50 dBFS gate
                  sum = 0.0; n = 0
                }
              }
            }
            c.releaseOutputBuffer(oi, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
          }
        }
      }
      if (frames == 0L) null else (10 * log10(power / frames)).toFloat()
    }.onFailure { Log.w(TAG, "Couldn't measure ${f.title}", it) }.getOrNull().also {
      runCatching { codec?.stop() }
      runCatching { codec?.release() }
      ex.release()
    }
  }
}
