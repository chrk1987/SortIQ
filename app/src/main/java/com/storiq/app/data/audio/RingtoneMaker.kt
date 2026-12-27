package com.storiq.app.data.audio

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.storiq.app.data.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Cuts a part of a song into its own sound file (AAC in .m4a, optional fade in / out), saves it in
 * the phone's Ringtones / Notifications / Alarms folder, and makes it the chosen default sound.
 * The song itself is never changed.
 */
object RingtoneMaker {
  private const val TAG = "RingtoneMaker"
  const val FADE_MS = 1_500L

  /** The new sound's address when it was saved and set; null if cutting, saving or setting failed. */
  @OptIn(UnstableApi::class)
  suspend fun make(
    context: Context,
    file: FileItem,
    startMs: Long,
    endMs: Long,
    fadeIn: Boolean,
    fadeOut: Boolean,
    tone: MusicLibrary.ToneType
  ): Uri? {
    val src = file.uri ?: return null
    val tmp = File(context.cacheDir, "tone_${System.nanoTime()}.m4a")
    val cut = runCatching {
      withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
          val item = MediaItem.Builder()
            .setUri(src)
            .setClippingConfiguration(
              MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build()
            )
            .build()
          val fade = Fade((endMs - startMs) * 1_000, if (fadeIn) FADE_MS * 1_000 else 0, if (fadeOut) FADE_MS * 1_000 else 0)
          val edited = EditedMediaItem.Builder(item)
            .setRemoveVideo(true)
            .setEffects(Effects(listOf<AudioProcessor>(fade), emptyList()))
            .build()
          val transformer = Transformer.Builder(context)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
              override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                if (cont.isActive) cont.resume(Unit)
              }

              override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                if (cont.isActive) cont.resumeWithException(exportException)
              }
            })
            .build()
          transformer.start(edited, tmp.absolutePath)
          cont.invokeOnCancellation {
            Handler(Looper.getMainLooper()).post { transformer.cancel() }
            tmp.delete()
          }
        }
      }
    }
    if (cut.isFailure || tmp.length() == 0L) {
      Log.w(TAG, "Cutting ${file.title} failed", cut.exceptionOrNull())
      tmp.delete()
      (cut.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
      return null
    }
    return withContext(Dispatchers.IO) {
      val name = file.songTitle.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifBlank { "Song" } + " (" + tone.label.substringBefore(' ').lowercase() + ").m4a"
      val saved = runCatching { save(context, tmp, name, tone) }
        .onFailure { Log.w(TAG, "Saving $name failed", it) }
        .getOrNull()
      tmp.delete()
      saved?.takeIf {
        runCatching { RingtoneManager.setActualDefaultRingtoneUri(context, tone.type, it); true }
          .onFailure { e -> Log.w(TAG, "Setting ${tone.label} failed", e) }
          .getOrDefault(false)
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun save(context: Context, tmp: File, name: String, tone: MusicLibrary.ToneType): Uri? {
    val resolver = context.contentResolver
    val folder = when (tone) {
      MusicLibrary.ToneType.RINGTONE -> Environment.DIRECTORY_RINGTONES
      MusicLibrary.ToneType.NOTIFICATION -> Environment.DIRECTORY_NOTIFICATIONS
      MusicLibrary.ToneType.ALARM -> Environment.DIRECTORY_ALARMS
    }
    val values = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, name)
      put(MediaStore.MediaColumns.TITLE, name.substringBeforeLast('.'))
      put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4")
      put(MediaStore.Audio.Media.IS_RINGTONE, tone == MusicLibrary.ToneType.RINGTONE)
      put(MediaStore.Audio.Media.IS_NOTIFICATION, tone == MusicLibrary.ToneType.NOTIFICATION)
      put(MediaStore.Audio.Media.IS_ALARM, tone == MusicLibrary.ToneType.ALARM)
      put(MediaStore.Audio.Media.IS_MUSIC, false)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      values.put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
      values.put(MediaStore.MediaColumns.IS_PENDING, 1)
      val uri = resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) ?: return null
      resolver.openOutputStream(uri)?.use { out -> tmp.inputStream().use { it.copyTo(out) } }
      resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
      return uri
    }
    val dir = Environment.getExternalStoragePublicDirectory(folder).apply { mkdirs() }
    val dest = File(dir, name)
    tmp.copyTo(dest, overwrite = true)
    values.put(MediaStore.MediaColumns.DATA, dest.absolutePath)
    MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("audio/mp4"), null)
    return resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
  }

  /** Raises the sound from silence over [inUs] and lowers it to silence over the last [outUs]. */
  @OptIn(UnstableApi::class)
  internal class Fade(private val lengthUs: Long, private val inUs: Long, private val outUs: Long) : BaseAudioProcessor() {
    private var frames = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
      if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
      return if (inUs == 0L && outUs == 0L) AudioProcessor.AudioFormat.NOT_SET else inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
      val format = inputAudioFormat
      val channels = format.channelCount
      val rate = format.sampleRate
      val out = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.nativeOrder())
      val input = inputBuffer.order(ByteOrder.nativeOrder())
      while (input.remaining() >= 2 * channels) {
        val atUs = frames * 1_000_000L / rate
        var gain = 1f
        if (inUs > 0 && atUs < inUs) gain = atUs / inUs.toFloat()
        if (outUs > 0 && lengthUs - atUs < outUs) gain = minOf(gain, ((lengthUs - atUs).coerceAtLeast(0)) / outUs.toFloat())
        repeat(channels) { out.putShort((input.short * gain).toInt().toShort()) }
        frames++
      }
      out.flip()
    }

    override fun onFlush() { frames = 0 }
    override fun onReset() { frames = 0 }
  }
}
