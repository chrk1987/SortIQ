package com.storiq.app.data.audio

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Sing along: you sing over the song's music (the singer taken out by [Karaoke]) and the phone
 * records you. Afterwards the music is rebuilt from the song file the same way and mixed with your
 * voice (levels, timing and an echo you choose), then saved as your own version of the song.
 *
 * Only the microphone is recorded, so use headphones: through the speaker the mic would hear the
 * music too. Everything stays on the phone.
 */
object SingAlong {
  private const val TAG = "StorIQSing"

  // ------------------------------------------------------------ recording

  /** Your voice level while recording, 0..1, for the meter. */
  private val _level = MutableStateFlow(0f)
  val level: StateFlow<Float> = _level.asStateFlow()

  /** A finished take: where it sits in the song, and the raw voice. */
  class Take(
    val songUri: Uri,
    val title: String,
    /** Song position (ms) heard at voice frame [anchorFrame]. */
    val songAtAnchorMs: Long,
    val anchorFrame: Long,
    val voiceRate: Int,
    val voiceFile: File,
    val voiceFrames: Long,
    /** False when the song couldn't be split (mono): the original singer stays in the music. */
    val removeVoice: Boolean,
    /** Key change you sang in (semitones); the music is rebuilt in the same key. */
    val keySemitones: Int = 0
  ) {
    val startMs get() = (songAtAnchorMs - anchorFrame * 1000 / voiceRate).coerceAtLeast(0)
    val endMs get() = songAtAnchorMs + (voiceFrames - anchorFrame) * 1000 / voiceRate
    val lengthMs get() = voiceFrames * 1000 / voiceRate
  }

  private var record: AudioRecord? = null
  private var monitor: AudioTrack? = null
  private var thread: Thread? = null
  @Volatile private var running = false
  @Volatile var framesRecorded = 0L
    private set
  @Volatile private var monitorOn = false
  private var rate = 48_000
  private var file: File? = null

  val recording get() = running

  /** Hear your own voice in the headphones while singing (some phones add a small delay). */
  fun setMonitor(on: Boolean) {
    monitorOn = on
    if (!on) runCatching { monitor?.pause(); monitor?.flush() } else runCatching { monitor?.play() }
  }

  /** Starts the microphone. Needs RECORD_AUDIO. False if the mic couldn't be opened. */
  @SuppressLint("MissingPermission")
  fun start(context: Context, sampleRate: Int, hearMyself: Boolean): Boolean {
    if (running) return true
    val rates = listOf(sampleRate, 48_000, 44_100).distinct()
    var rec: AudioRecord? = null
    for (r in rates) {
      val min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
      if (min <= 0) continue
      val a = runCatching { AudioRecord(MediaRecorder.AudioSource.MIC, r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, r / 5)) }.getOrNull()
      if (a?.state == AudioRecord.STATE_INITIALIZED) { rec = a; rate = r; break }
      a?.release()
    }
    val a = rec ?: return false
    val f = File(context.cacheDir, "sing_voice.pcm").apply { delete() }
    file = f
    record = a
    monitorOn = hearMyself
    monitor = runCatching {
      AudioTrack.Builder()
        .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT))
        .apply { if (Build.VERSION.SDK_INT >= 26) setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY) }
        .build()
    }.getOrNull()
    if (monitorOn) monitor?.play()
    framesRecorded = 0
    running = true
    a.startRecording()
    thread = Thread({
      val buf = ShortArray(rate / 50) // 20 ms
      val bytes = ByteBuffer.allocate(buf.size * 2).order(ByteOrder.LITTLE_ENDIAN)
      BufferedOutputStream(FileOutputStream(f), 1 shl 16).use { out ->
        while (running) {
          val n = a.read(buf, 0, buf.size)
          if (n <= 0) continue
          bytes.clear()
          var sum = 0.0
          for (i in 0 until n) { bytes.putShort(buf[i]); sum += buf[i] * buf[i].toDouble() }
          out.write(bytes.array(), 0, n * 2)
          framesRecorded += n
          if (monitorOn) monitor?.write(buf, 0, n, AudioTrack.WRITE_NON_BLOCKING)
          val db = 10 * log10(sum / n / (32768.0 * 32768.0) + 1e-12)
          _level.value = ((db + 60) / 60).toFloat().coerceIn(0f, 1f)
        }
      }
    }, "StorIQ-sing").apply { start() }
    return true
  }

  /** Stops the mic and hands back the take ([anchor]: song position and voice frame read together). */
  fun stop(songUri: Uri, title: String, anchorSongMs: Long, anchorFrame: Long, removeVoice: Boolean, keySemitones: Int = 0): Take? {
    if (!running) return null
    running = false
    thread?.join(1_000)
    thread = null
    runCatching { record?.stop() }
    record?.release(); record = null
    runCatching { monitor?.stop() }
    monitor?.release(); monitor = null
    _level.value = 0f
    val f = file ?: return null
    if (framesRecorded < rate) return null // under a second
    return Take(songUri, title, anchorSongMs, anchorFrame, rate, f, framesRecorded, removeVoice, keySemitones)
  }

  /** Throws the take away (or a recording in progress). */
  fun cancel() {
    if (running) {
      running = false
      thread?.join(1_000); thread = null
      runCatching { record?.stop() }; record?.release(); record = null
      runCatching { monitor?.stop() }; monitor?.release(); monitor = null
    }
    file?.delete()
    _level.value = 0f
  }

  /** The song's own sample rate (the voice is recorded at it, so nothing needs converting). */
  fun songRate(context: Context, uri: Uri): Int = runCatching {
    val ex = MediaExtractor()
    try {
      ex.setDataSource(context, uri, null)
      (0 until ex.trackCount).map { ex.getTrackFormat(it) }
        .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
        ?.getInteger(MediaFormat.KEY_SAMPLE_RATE) ?: 48_000
    } finally { ex.release() }
  }.getOrDefault(48_000)

  // ------------------------------------------------------------ the music, rebuilt

  /** The song's music from the take's start to end, singer removed, as 16-bit stereo PCM. */
  class Music(val file: File, val rate: Int, val frames: Long, val guide: SingScore.Guide? = null)

  /** Decodes the song part again with the voice taken out. Blocking. [progress] 0..1. */
  fun renderMusic(context: Context, take: Take, clean: Boolean = true, progress: (Float) -> Unit): Music? {
    val out = File(context.cacheDir, "sing_music.pcm").apply { delete() }
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    return runCatching {
      ex.setDataSource(context, take.songUri, null)
      val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
      ex.selectTrack(track)
      val format = ex.getTrackFormat(track)
      var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      codec = c
      c.configure(format, null, null, 0)
      c.start()
      val startUs = take.startMs * 1000
      val endUs = take.endMs * 1000
      ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
      var remover = VoiceRemover(rate)
      // The original voice (song centre) for the singing score, before the singer is removed.
      var guide = SingScore.GuideBuilder(rate)
      // Cleaner removal, frequency by frequency ([SingerRemover]); else the simple one.
      var cleaner = if (clean && take.removeVoice) SingerRemover(rate) else null
      val frame = FloatArray(2)
      val amount = if (take.removeVoice) 1f else 0f
      var frames = 0L
      val info = MediaCodec.BufferInfo()
      var inputDone = false
      var pcmFloat = false
      BufferedOutputStream(FileOutputStream(out), 1 shl 16).use { os ->
        val bb = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        val write: (Float, Float) -> Unit = { a, b ->
          if (bb.remaining() < 4) { os.write(bb.array(), 0, bb.position()); bb.clear() }
          bb.putShort((a.coerceIn(-1f, 1f) * 32767).toInt().toShort())
          bb.putShort((b.coerceIn(-1f, 1f) * 32767).toInt().toShort())
          frames++
        }
        loop@ while (true) {
          if (!inputDone) {
            val ii = c.dequeueInputBuffer(10_000)
            if (ii >= 0) {
              val n = ex.readSampleData(c.getInputBuffer(ii)!!, 0)
              if (n < 0 || ex.sampleTime > endUs + 200_000) {
                c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
              } else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
            }
          }
          val oi = c.dequeueOutputBuffer(info, 10_000)
          when {
            oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
              val f = c.outputFormat
              rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
              channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
              pcmFloat = Build.VERSION.SDK_INT >= 24 && f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
              remover = VoiceRemover(rate)
              guide = SingScore.GuideBuilder(rate)
              if (cleaner != null) cleaner = SingerRemover(rate)
            }
            oi >= 0 -> {
              val buf = c.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
              val frameBytes = channels * (if (pcmFloat) 4 else 2)
              val count = info.size / frameBytes
              // Frames before the start (the decoder begins at a key frame) are skipped.
              val firstUs = info.presentationTimeUs
              for (k in 0 until count) {
                val tUs = firstUs + k * 1_000_000L / rate
                fun sample(): Float = if (pcmFloat) buf.getFloat() else buf.getShort() / 32768f
                val l = sample()
                val r = if (channels >= 2) sample() else l
                repeat((channels - 2).coerceAtLeast(0)) { sample() }
                if (tUs < startUs || tUs > endUs) continue
                guide.add(l, r)
                val cl = cleaner
                if (cl != null) cl.push(l, r, write)
                else { remover.process(l, r, amount, frame); write(frame[0], frame[1]) }
              }
              c.releaseOutputBuffer(oi, false)
              progress(((firstUs - startUs).toFloat() / (endUs - startUs).coerceAtLeast(1)).coerceIn(0f, 1f))
              if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || firstUs > endUs) break@loop
            }
          }
        }
        cleaner?.finish(write)
        os.write(bb.array(), 0, bb.position())
      }
      if (take.keySemitones != 0) {
        // Same key you heard while singing.
        val shifted = File(context.cacheDir, "sing_music_key.pcm")
        val n = pitchShift(out, shifted, rate, SoundLab.pitchOf(take.keySemitones))
        shifted.renameTo(out)
        Music(out, rate, n, guide.build())
      } else Music(out, rate, frames, guide.build())
    }.onFailure { Log.w(TAG, "Couldn't rebuild the music", it) }.getOrNull().also {
      runCatching { codec?.stop() }; runCatching { codec?.release() }; ex.release()
    }
  }

  /** Changes the key of 16-bit stereo PCM without changing its speed (Media3's Sonic). Returns frames written. */
  @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
  internal fun pitchShift(input: File, output: File, rate: Int, pitch: Float): Long {
    val sonic = androidx.media3.common.audio.SonicAudioProcessor()
    sonic.setPitch(pitch)
    sonic.setSpeed(1f)
    sonic.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(rate, 2, androidx.media3.common.C.ENCODING_PCM_16BIT))
    sonic.flush()
    var written = 0L
    BufferedOutputStream(FileOutputStream(output), 1 shl 16).use { os ->
      fun drain() {
        while (true) {
          val o = sonic.output
          if (!o.hasRemaining()) break
          val arr = ByteArray(o.remaining()); o.get(arr)
          os.write(arr); written += arr.size / 4
        }
      }
      FileInputStream(input).use { ins ->
        val chunk = ByteArray(16_384)
        while (true) {
          val n = ins.read(chunk)
          if (n <= 0) break
          val bb = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
          bb.put(chunk, 0, n); bb.flip()
          while (bb.hasRemaining()) { sonic.queueInput(bb); drain() }
        }
      }
      sonic.queueEndOfStream()
      while (!sonic.isEnded) { drain(); if (!sonic.output.hasRemaining() && !sonic.isEnded) break }
      drain()
    }
    sonic.reset()
    return written
  }

  // ------------------------------------------------------------ mixing

  data class MixSettings(
    val voice: Float = 1f,
    val music: Float = 0.8f,
    /** Moves your voice later (ms > 0) or earlier (< 0) against the music. */
    val shiftMs: Int = 0,
    val echo: Boolean = true,
    /** Light pitch correction ([VoiceTuner]). */
    val tune: Boolean = false
  )

  private var tunedFor: String? = null
  private var tunedVoice: ShortArray? = null

  /** The take's voice, pitch-corrected; worked out once per take. */
  private fun tuned(take: Take, raw: ShortArray): ShortArray {
    val key = "${take.voiceFile.absolutePath}:${take.voiceFrames}:${take.voiceFile.lastModified()}"
    tunedVoice?.let { if (tunedFor == key) return it }
    val track = SingScore.voiceTrack(take) ?: return raw
    return VoiceTuner.tune(raw, take.voiceRate, track).also { tunedVoice = it; tunedFor = key }
  }

  /** Mixes the take into a WAV file the preview can play. Blocking. */
  fun mix(context: Context, take: Take, music: Music, s: MixSettings): File {
    val voice = readVoice(take.voiceFile, take.voiceFrames).let { if (s.tune) tuned(take, it) else it }
    val out = File(context.cacheDir, "sing_mix.wav")
    val reverb = if (s.echo) Reverb(music.rate) else null
    // Voice frame for music frame i: same moment in the song (both run from the take's start),
    // converted between the two rates and shifted by the timing slider.
    val ratio = take.voiceRate.toDouble() / music.rate
    val startVoiceFrame = (take.startMs - take.songAtAnchorMs) * take.voiceRate / 1000.0 + take.anchorFrame
    val shift = s.shiftMs * take.voiceRate / 1000.0
    // Gentle level: voices are recorded quieter than music; bring the take up to a usual level.
    val boost = voiceBoost(voice)
    RandomAccessFile(out, "rw").use { raf ->
      raf.setLength(0)
      raf.write(wavHeader(music.frames, music.rate))
      DataInputStream(BufferedInputStream(FileInputStream(music.file), 1 shl 16)).use { input ->
        val bb = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        val rb = ByteArray(4)
        for (i in 0 until music.frames) {
          input.readFully(rb)
          val ml = (((rb[1].toInt() shl 8) or (rb[0].toInt() and 0xff)).toShort()) / 32768f
          val mr = (((rb[3].toInt() shl 8) or (rb[2].toInt() and 0xff)).toShort()) / 32768f
          val vf = startVoiceFrame + i * ratio - shift
          val v0 = vf.toInt()
          val v = if (v0 < 0 || v0 + 1 >= voice.size) 0f else {
            val t = (vf - v0).toFloat()
            (voice[v0] * (1 - t) + voice[v0 + 1] * t) / 32768f
          } * boost * s.voice
          val wet = reverb?.process(v) ?: 0f
          val vo = v + wet * 0.35f
          val l = softClip(ml * s.music + vo)
          val r = softClip(mr * s.music + vo)
          if (bb.remaining() < 4) { raf.write(bb.array(), 0, bb.position()); bb.clear() }
          bb.putShort((l * 32767).toInt().toShort())
          bb.putShort((r * 32767).toInt().toShort())
        }
        raf.write(bb.array(), 0, bb.position())
      }
    }
    return out
  }

  private fun readVoice(f: File, frames: Long): ShortArray {
    val n = frames.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    val bytes = f.readBytes()
    val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    return ShortArray(minOf(n, sb.remaining())).also { sb.get(it) }
  }

  /** Brings a quiet take up towards a usual singing level (at most ×4), without clipping its peaks. */
  private fun voiceBoost(v: ShortArray): Float {
    if (v.isEmpty()) return 1f
    var sum = 0.0; var count = 0; var peak = 1
    var i = 0
    while (i < v.size) {
      val x = abs(v[i].toInt()); if (x > peak) peak = x
      if (x > 300) { sum += x.toDouble() * x; count++ }
      i += 4
    }
    if (count == 0) return 1f
    val rms = sqrt(sum / count)
    return minOf((0.18 * 32768 / rms).toFloat(), 4f, 32000f / peak * 1.5f).coerceAtLeast(1f)
  }

  private fun softClip(x: Float): Float = if (x > 0.9f) 0.9f + (x - 0.9f) / (1 + (x - 0.9f) * 10) else if (x < -0.9f) -0.9f + (x + 0.9f) / (1 - (x + 0.9f) * 10) else x

  /** A small room echo for the voice (four comb filters and two all-pass, Schroeder style). */
  private class Reverb(rate: Int) {
    private val combs = listOf(1116, 1188, 1277, 1356).map { FloatArray(it * rate / 44_100) }
    private val combPos = IntArray(4)
    private val combStore = FloatArray(4)
    private val alls = listOf(556, 441).map { FloatArray(it * rate / 44_100) }
    private val allPos = IntArray(2)

    fun process(x: Float): Float {
      var out = 0f
      for (k in 0 until 4) {
        val buf = combs[k]; val p = combPos[k]
        val y = buf[p]
        combStore[k] = y * 0.8f + combStore[k] * 0.2f // damping
        buf[p] = x + combStore[k] * 0.78f
        combPos[k] = (p + 1) % buf.size
        out += y
      }
      out *= 0.25f
      for (k in 0 until 2) {
        val buf = alls[k]; val p = allPos[k]
        val b = buf[p]
        buf[p] = out + b * 0.5f
        out = b - out * 0.5f
        allPos[k] = (p + 1) % buf.size
      }
      return out
    }
  }

  private fun wavHeader(frames: Long, rate: Int): ByteArray {
    val data = frames * 4
    return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
      put("RIFF".toByteArray()); putInt((36 + data).toInt()); put("WAVE".toByteArray())
      put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(2); putInt(rate); putInt(rate * 4); putShort(4); putShort(16)
      put("data".toByteArray()); putInt(data.toInt())
    }.array()
  }

  // ------------------------------------------------------------ saving

  /** Encodes the mix to AAC (.m4a) in Music/StorIQ Recordings. Blocking. Null on failure. */
  fun save(context: Context, wav: File, rate: Int, name: String): Uri? {
    val tmp = File(context.cacheDir, "sing_out.m4a").apply { delete() }
    val ok = runCatching { encode(wav, rate, tmp) }.onFailure { Log.w(TAG, "Encode failed", it) }.isSuccess
    if (!ok) return null
    val values = ContentValues().apply {
      put(MediaStore.Audio.Media.DISPLAY_NAME, "${name.replace(Regex("[\\\\/:*?\"<>|]"), " ").take(80)}.m4a")
      put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
      put(MediaStore.Audio.Media.TITLE, name)
      put(MediaStore.Audio.Media.IS_MUSIC, 1)
      if (Build.VERSION.SDK_INT >= 29) {
        put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/StorIQ Recordings")
        put(MediaStore.Audio.Media.IS_PENDING, 1)
      }
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    return runCatching {
      resolver.openOutputStream(uri)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
      if (Build.VERSION.SDK_INT >= 29) resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
      tmp.delete()
      uri
    }.getOrElse { resolver.delete(uri, null, null); null }
  }

  private fun encode(wav: File, rate: Int, out: File) {
    val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
      setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
      setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
      setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 16)
    }
    val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    enc.start()
    val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var track = -1
    val info = MediaCodec.BufferInfo()
    try {
      FileInputStream(wav).use { input ->
        input.skip(44)
        var inputDone = false
        var framesIn = 0L
        val chunk = ByteArray(8192)
        while (true) {
          if (!inputDone) {
            val ii = enc.dequeueInputBuffer(10_000)
            if (ii >= 0) {
              val buf = enc.getInputBuffer(ii)!!
              buf.clear()
              val n = input.read(chunk, 0, minOf(chunk.size, buf.remaining()))
              val pts = framesIn * 1_000_000L / rate
              if (n <= 0) { enc.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
              else { buf.put(chunk, 0, n); enc.queueInputBuffer(ii, 0, n, pts, 0); framesIn += n / 4 }
            }
          }
          val oi = enc.dequeueOutputBuffer(info, 10_000)
          if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = muxer.addTrack(enc.outputFormat); muxer.start() }
          else if (oi >= 0) {
            val buf = enc.getOutputBuffer(oi)!!
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
            if (info.size > 0 && track >= 0) muxer.writeSampleData(track, buf, info)
            enc.releaseOutputBuffer(oi, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
          }
        }
      }
    } finally {
      runCatching { enc.stop() }; enc.release()
      runCatching { muxer.stop() }; muxer.release()
    }
  }

  /** Removes the temporary files of the last take. */
  fun cleanUp(context: Context) {
    tunedVoice = null; tunedFor = null
    listOf("sing_voice.pcm", "sing_music.pcm", "sing_mix.wav", "sing_out.m4a").forEach { File(context.cacheDir, it).delete() }
  }
}
