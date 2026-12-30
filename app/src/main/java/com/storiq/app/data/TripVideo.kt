package com.storiq.app.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.storiq.app.data.audio.RingtoneMaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A trip as a short video: up to 24 of its photos, 2.5 s each, with the trip's name on the first
 * and one of your songs behind it (faded in and out). Made on the phone, saved to Movies/StorIQ.
 */
@OptIn(UnstableApi::class)
object TripVideo {
  private const val TAG = "StorIQTripVideo"
  private const val W = 1280
  private const val H = 720
  const val SLIDE_MS = 2_500L
  const val MAX_SLIDES = 24

  private val _progress = MutableStateFlow<Float?>(null)
  val progress: StateFlow<Float?> = _progress.asStateFlow()

  /** Up to [max] photos spread evenly through the trip, in order. */
  internal fun <T> spread(all: List<T>, max: Int): List<T> =
    if (all.size <= max) all else if (max <= 1) all.take(max.coerceAtLeast(0)) else (0 until max).map { all[(it.toLong() * (all.size - 1) / (max - 1)).toInt()] }

  /** One slide: the photo fitted in the frame over a dim, stretched copy of itself; [title] on the first. */
  private fun slide(context: Context, photo: FileItem, title: String?): Bitmap? {
    val src = ImageAnalyzer.loadThumbnail(context.contentResolver, photo.uri ?: return null, 1280) ?: return null
    val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    c.drawColor(Color.BLACK)
    val fill = maxOf(W.toFloat() / src.width, H.toFloat() / src.height)
    val bw = src.width * fill; val bh = src.height * fill
    c.drawBitmap(src, null, RectF((W - bw) / 2, (H - bh) / 2, (W + bw) / 2, (H + bh) / 2), Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 90 })
    val fit = minOf(W.toFloat() / src.width, H.toFloat() / src.height)
    val fw = src.width * fit; val fh = src.height * fit
    c.drawBitmap(src, Rect(0, 0, src.width, src.height), RectF((W - fw) / 2, (H - fh) / 2, (W + fw) / 2, (H + fh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
    src.recycle()
    if (title != null) {
      c.drawRect(0f, H - 150f, W.toFloat(), H.toFloat(), Paint().apply { color = Color.argb(150, 0, 0, 0) })
      val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 54f; typeface = Typeface.DEFAULT_BOLD }
      val t = android.text.TextUtils.ellipsize(title, android.text.TextPaint(p), W - 120f, android.text.TextUtils.TruncateAt.END).toString()
      c.drawText(t, 60f, H - 58f, p)
    }
    return out
  }

  /** Makes the video. Null if it failed. [song] null: no music. */
  suspend fun make(context: Context, photos: List<FileItem>, title: String, song: FileItem?): Uri? {
    val picked = spread(photos.filter { it.uri != null }, MAX_SLIDES)
    if (picked.isEmpty()) return null
    _progress.value = 0f
    val dir = File(context.cacheDir, "trip_video").apply { deleteRecursively(); mkdirs() }
    val slides = withContext(Dispatchers.IO) {
      picked.mapIndexedNotNull { i, f ->
        slide(context, f, if (i == 0) title else null)?.let { b ->
          File(dir, "s$i.jpg").also { out -> out.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }; b.recycle() }
        }
      }
    }
    if (slides.isEmpty()) { _progress.value = null; return null }
    // No longer than the song.
    val songMs = song?.durationMs?.takeIf { it > 5_000 }
    val count = if (songMs != null) minOf(slides.size, (songMs / SLIDE_MS).toInt().coerceAtLeast(1)) else slides.size
    val lengthMs = count * SLIDE_MS
    val tmp = File(context.cacheDir, "trip_${System.nanoTime()}.mp4")
    val result = runCatching {
      withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
          val pictures = slides.take(count).map { f ->
            EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(f)).setImageDurationMs(SLIDE_MS).build()).setFrameRate(30).build()
          }
          val sound = song?.uri?.let { u ->
            EditedMediaItem.Builder(
              MediaItem.Builder().setUri(u)
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(0).setEndPositionMs(lengthMs).build()).build()
            ).setRemoveVideo(true)
              .setEffects(Effects(listOf<AudioProcessor>(RingtoneMaker.Fade(lengthMs * 1000, 1_000_000, 2_000_000)), emptyList()))
              .build()
          }
          val composition = if (sound != null) Composition.Builder(EditedMediaItemSequence(pictures), EditedMediaItemSequence(sound)).build()
          else Composition.Builder(EditedMediaItemSequence(pictures)).build()
          val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
              override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(Unit) }
              override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) { if (cont.isActive) cont.resumeWithException(exportException) }
            }).build()
          transformer.start(composition, tmp.absolutePath)
          val main = Handler(Looper.getMainLooper())
          val holder = androidx.media3.transformer.ProgressHolder()
          val tick = object : Runnable {
            override fun run() {
              if (!cont.isActive) return
              if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) _progress.value = holder.progress / 100f
              main.postDelayed(this, 250)
            }
          }
          main.post(tick)
          cont.invokeOnCancellation { main.post { transformer.cancel() }; tmp.delete() }
        }
      }
    }
    dir.deleteRecursively()
    _progress.value = null
    if (result.isFailure || tmp.length() == 0L) {
      Log.w(TAG, "Trip video failed", result.exceptionOrNull())
      tmp.delete()
      (result.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
      return null
    }
    return withContext(Dispatchers.IO) { runCatching { save(context, tmp, title) }.getOrNull().also { tmp.delete() } }
  }

  private fun save(context: Context, tmp: File, title: String): Uri? {
    val name = "Trip - ${title.replace(Regex("[\\\\/:*?\"<>|]"), " ").take(60)} - ${System.currentTimeMillis() / 1000}.mp4"
    val values = ContentValues().apply {
      put(MediaStore.Video.Media.DISPLAY_NAME, name)
      put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
      if (Build.VERSION.SDK_INT >= 29) {
        put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/StorIQ")
        put(MediaStore.Video.Media.IS_PENDING, 1)
      }
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    return runCatching {
      resolver.openOutputStream(uri)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }
      if (Build.VERSION.SDK_INT >= 29) resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
      uri
    }.getOrElse { resolver.delete(uri, null, null); null }
  }
}
