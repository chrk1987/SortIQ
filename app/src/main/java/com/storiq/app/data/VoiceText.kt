package com.storiq.app.data

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume

/**
 * Voice notes as text, on the phone (Android 13+): the note is decoded and handed to the phone's
 * own speech recogniser instead of the microphone. Nothing is sent anywhere. The recogniser may
 * need to download a language once (Settings › Speech › on-device recognition).
 */
object VoiceText {
  private const val TAG = "StorIQVoiceText"
  private const val RATE = 16_000

  /** Languages offered, (label, tag). */
  val LANGUAGES = listOf("English" to "en-IN", "తెలుగు" to "te-IN", "हिन्दी" to "hi-IN", "தமிழ்" to "ta-IN", "ಕನ್ನಡ" to "kn-IN", "മലയാളം" to "ml-IN")

  fun supported(): Boolean = Build.VERSION.SDK_INT >= 33

  fun canRead(item: FileItem): Boolean = supported() && item.uri != null && (item.mimeType.startsWith("audio/") || item.title.endsWith(".opus", true))

  sealed interface Result {
    data class Text(val text: String) : Result
    data class Failed(val why: String, val needsLanguage: Boolean = false) : Result
  }

  /** The note as 16 kHz mono 16-bit samples in a file, or null if it can't be read. */
  internal fun decode(context: Context, uri: Uri, out: File): Long? {
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    return runCatching {
      ex.setDataSource(context, uri, null)
      val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
      ex.selectTrack(track)
      val format = ex.getTrackFormat(track)
      val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      codec = c
      c.configure(format, null, null, 0); c.start()
      var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      var pos = 0.0 // where the next 16 kHz sample falls, in source samples
      var srcIndex = 0L
      var prev = 0f
      var written = 0L
      val info = MediaCodec.BufferInfo()
      var inDone = false; var outDone = false
      out.outputStream().buffered(1 shl 16).use { os ->
        val two = ByteArray(2)
        while (!outDone) {
          if (!inDone) {
            val ii = c.dequeueInputBuffer(5_000)
            if (ii >= 0) {
              val n = ex.readSampleData(c.getInputBuffer(ii)!!, 0)
              if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
              else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
            }
          }
          val oi = c.dequeueOutputBuffer(info, 5_000)
          if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            rate = c.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = c.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
          } else if (oi >= 0) {
            val b = c.getOutputBuffer(oi)
            if (b != null && info.size > 0) {
              b.position(info.offset); b.limit(info.offset + info.size)
              val sb = b.order(ByteOrder.nativeOrder()).asShortBuffer()
              val step = rate.toDouble() / RATE
              while (sb.remaining() >= channels) {
                var sum = 0f
                repeat(channels) { sum += sb.get() }
                val cur = sum / channels
                // Linear steps between the last two source samples.
                while (pos <= srcIndex) {
                  val t = (pos - (srcIndex - 1)).toFloat().coerceIn(0f, 1f)
                  val v = (prev + (cur - prev) * t).toInt().coerceIn(-32768, 32767)
                  two[0] = (v and 0xFF).toByte(); two[1] = (v shr 8 and 0xFF).toByte()
                  os.write(two); written++
                  pos += step
                }
                prev = cur; srcIndex++
              }
            }
            c.releaseOutputBuffer(oi, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
          }
        }
      }
      written
    }.onFailure { Log.w(TAG, "Couldn't decode", it) }.getOrNull().also {
      runCatching { codec?.stop(); codec?.release() }
      ex.release()
    }
  }

  /** Reads the note in [language] (a tag like "te-IN"). */
  @RequiresApi(33)
  suspend fun transcribe(context: Context, item: FileItem, language: String): Result {
    val uri = item.uri ?: return Result.Failed("Can't open this file")
    if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return Result.Failed("This phone has no on-device speech recognition.")
    val pcm = File(context.cacheDir, "voice_${System.nanoTime()}.pcm")
    val samples = withContext(Dispatchers.IO) { decode(context, uri, pcm) } ?: return Result.Failed("Couldn't read this voice note")
    if (samples < RATE / 2) { pcm.delete(); return Result.Failed("This note is too short") }
    val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe()
    // Feed the samples into the pipe while the recogniser listens.
    val feeder = Thread {
      runCatching {
        ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { os -> pcm.inputStream().use { it.copyTo(os, 1 shl 15) } }
      }
      pcm.delete()
    }.apply { isDaemon = true }
    return withContext(Dispatchers.Main) {
      suspendCancellableCoroutine { cont ->
        val parts = ArrayList<String>()
        val rec = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        fun finish(r: Result) {
          if (!cont.isActive) return
          runCatching { rec.destroy() }
          runCatching { readEnd.close() }
          cont.resume(r)
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
          .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
          .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
          .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readEnd)
          .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
          .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
          .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
          .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
          .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        rec.setRecognitionListener(object : RecognitionListener {
          override fun onReadyForSpeech(params: Bundle?) {}
          override fun onBeginningOfSpeech() {}
          override fun onRmsChanged(rmsdB: Float) {}
          override fun onBufferReceived(buffer: ByteArray?) {}
          override fun onEndOfSpeech() {}
          override fun onPartialResults(partialResults: Bundle?) {}
          override fun onEvent(eventType: Int, params: Bundle?) {}
          override fun onSegmentResults(segmentResults: Bundle) {
            segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { parts += it }
          }
          override fun onEndOfSegmentedSession() { finish(Result.Text(parts.joinToString(" ").trim())) }
          override fun onResults(results: Bundle?) {
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { parts += it }
            finish(Result.Text(parts.joinToString(" ").trim()))
          }
          override fun onError(error: Int) {
            when {
              parts.isNotEmpty() -> finish(Result.Text(parts.joinToString(" ").trim()))
              error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> finish(Result.Text(""))
              error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> {
                runCatching { rec.triggerModelDownload(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)) }
                finish(Result.Failed("This language isn't on the phone yet. Android is downloading it; try again in a few minutes.", needsLanguage = true))
              }
              else -> finish(Result.Failed("The phone's speech recogniser stopped (error $error)."))
            }
          }
        })
        rec.startListening(intent)
        feeder.start()
        // Never wait forever: the note's length plus a minute.
        val timeout = samples * 1000 / RATE + 60_000
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
          finish(if (parts.isNotEmpty()) Result.Text(parts.joinToString(" ").trim()) else Result.Failed("No answer from the speech recogniser."))
        }, timeout)
        cont.invokeOnCancellation { android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { rec.destroy() } } }
      }
    }
  }
}
