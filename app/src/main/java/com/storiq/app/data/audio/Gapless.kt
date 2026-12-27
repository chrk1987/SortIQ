package com.storiq.app.data.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Gapless albums: live concerts and film jukeboxes are often one long piece cut into tracks, so a
 * fade between them breaks the music. A song that ends while the music is still going (no silence
 * in its last moments) and is followed by a song from the same album plays straight on.
 */
object Gapless {
  private val ends = ConcurrentHashMap<String, Boolean>()
  private const val LOUD_END_DB = -38.0

  /** True when the song is known to end with music still playing. */
  fun endsMidMusic(id: String?): Boolean = id != null && ends[id] == true

  /** Works out (once, in the background) whether this song ends mid-music. */
  fun check(context: Context, id: String?, uri: Uri?) {
    if (id == null || uri == null || ends.containsKey(id)) return
    val app = context.applicationContext
    Thread({ ends[id] = runCatching { tailDb(app, uri) > LOUD_END_DB }.getOrDefault(false) }, "StorIQ-gapless")
      .apply { priority = Thread.MIN_PRIORITY; start() }
  }

  /** Level (dBFS) of the song's last 0.4 s. */
  private fun tailDb(context: Context, uri: Uri): Double {
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    try {
      ex.setDataSource(context, uri, null)
      val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
      ex.selectTrack(track)
      val format = ex.getTrackFormat(track)
      val durUs = format.getLong(MediaFormat.KEY_DURATION)
      var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      codec = c
      c.configure(format, null, null, 0)
      c.start()
      ex.seekTo((durUs - 2_500_000).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
      val fromUs = durUs - 400_000
      val info = MediaCodec.BufferInfo()
      var inputDone = false
      var float = false
      var sum = 0.0; var n = 0L
      while (true) {
        if (!inputDone) {
          val ii = c.dequeueInputBuffer(10_000)
          if (ii >= 0) {
            val size = ex.readSampleData(c.getInputBuffer(ii)!!, 0)
            if (size < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
            else { c.queueInputBuffer(ii, 0, size, ex.sampleTime, 0); ex.advance() }
          }
        }
        val oi = c.dequeueOutputBuffer(info, 10_000)
        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
          val f = c.outputFormat
          rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
          float = Build.VERSION.SDK_INT >= 24 && f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
        } else if (oi >= 0) {
          val buf = c.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
          val frameBytes = channels * (if (float) 4 else 2)
          val count = info.size / frameBytes
          for (k in 0 until count) {
            val t = info.presentationTimeUs + k * 1_000_000L / rate
            var s = 0f
            repeat(channels) { s += if (float) buf.getFloat() else buf.getShort() / 32768f }
            if (t >= fromUs) { val m = s / channels; sum += m * m; n++ }
          }
          c.releaseOutputBuffer(oi, false)
          if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
      }
      if (n == 0L) return -100.0
      return 20 * log10(sqrt(sum / n) + 1e-9)
    } finally {
      runCatching { codec?.stop() }; runCatching { codec?.release() }; ex.release()
    }
  }
}
