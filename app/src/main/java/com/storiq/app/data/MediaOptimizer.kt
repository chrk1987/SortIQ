package com.storiq.app.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OptimizeResult(
  val original: FileItem,
  val newBytes: Long,
  val outputUri: Uri?
) {
  val savedBytes: Long get() = (original.fileSizeBytes - newBytes).coerceAtLeast(0)
}

/**
 * On-device photo and video compression.
 * Output goes to Pictures/StorIQ or Movies/StorIQ; the original is untouched unless the user
 * chooses to delete it afterwards (through the normal system delete confirmation).
 * A result is only kept when it is meaningfully smaller than the original.
 */
class MediaOptimizer(private val context: Context) {
  private val resolver = context.contentResolver

  // ---------------------------------------------------------------- estimates

  fun estimateSaving(item: FileItem, photo: CompressionLevel, video: CompressionLevel): Long = when {
    item.isVideo -> {
      if (item.durationMs <= 0) 0L
      else {
        val target = (video.videoBitrate + AUDIO_BITRATE).toLong() * item.durationMs / 8000
        (item.fileSizeBytes - target).coerceAtLeast(0)
      }
    }
    item.mimeType == "image/png" -> (item.fileSizeBytes * 0.85).toLong()
    else -> {
      val edge = maxOf(item.width, item.height)
      val scale = if (edge > photo.maxImageEdge && edge > 0) photo.maxImageEdge.toDouble() / edge else 1.0
      val fromResize = 1.0 - scale * scale
      val factor = (photo.estPhotoSaving + fromResize * (1 - photo.estPhotoSaving)).coerceIn(0.0, 0.95)
      (item.fileSizeBytes * factor).toLong()
    }
  }

  // ---------------------------------------------------------------- photos

  suspend fun compressPhoto(item: FileItem, level: CompressionLevel, format: OutputImageFormat): OptimizeResult? =
    withContext(Dispatchers.IO) {
      val src = item.uri ?: return@withContext null
      runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(src)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return@runCatching null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= level.maxImageEdge) sample *= 2
        val decoded = resolver.openInputStream(src)?.use {
          BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return@runCatching null

        val exif = resolver.openInputStream(src)?.use { runCatching { ExifInterface(it) }.getOrNull() }
        val bitmap = scaleAndRotate(decoded, level.maxImageEdge, exif?.rotationDegrees() ?: 0)

        val tmp = File(context.cacheDir, "opt_${System.nanoTime()}.${format.ext}")
        if (format == OutputImageFormat.HEIC) writeHeic(bitmap, tmp, level.imageQuality)
        else tmp.outputStream().use { out ->
          val compressFormat = when (format) {
            OutputImageFormat.WEBP ->
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
              else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            else -> Bitmap.CompressFormat.JPEG
          }
          bitmap.compress(compressFormat, level.imageQuality, out)
        }
        bitmap.recycle()
        if (format == OutputImageFormat.JPEG && exif != null) copyExif(exif, tmp)

        if (tmp.length() >= item.fileSizeBytes * MIN_RATIO) {
          tmp.delete()
          return@runCatching OptimizeResult(item, item.fileSizeBytes, null) // not worth it
        }
        val name = item.title.substringBeforeLast('.') + "_storiq." + format.ext
        val out = saveToMediaStore(tmp, name, format.mime, isVideo = false, dateTaken = item.dateMillis)
        val size = tmp.length()
        tmp.delete()
        OptimizeResult(item, size, out)
      }.onFailure { Log.w(TAG, "Photo compression failed: ${item.title}", it) }.getOrNull()
    }

  /** HEIC through the phone's HEVC encoder (Android 9+). The date is kept in the media library; EXIF isn't copied. */
  private fun writeHeic(bitmap: Bitmap, target: File, quality: Int) {
    check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) { "HEIC needs Android 9" }
    val w = androidx.heifwriter.HeifWriter.Builder(target.absolutePath, bitmap.width, bitmap.height, androidx.heifwriter.HeifWriter.INPUT_MODE_BITMAP)
      .setQuality(quality.coerceIn(0, 100))
      .build()
    try {
      w.start()
      w.addBitmap(bitmap)
      w.stop(30_000)
    } finally {
      w.close()
    }
  }

  private fun scaleAndRotate(src: Bitmap, maxEdge: Int, rotation: Int): Bitmap {
    val edge = maxOf(src.width, src.height)
    val scale = if (edge > maxEdge) maxEdge.toFloat() / edge else 1f
    if (scale == 1f && rotation == 0) return src
    val m = Matrix().apply {
      postScale(scale, scale)
      if (rotation != 0) postRotate(rotation.toFloat())
    }
    val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    if (out !== src) src.recycle()
    return out
  }

  private fun ExifInterface.rotationDegrees(): Int =
    when (getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
      ExifInterface.ORIENTATION_ROTATE_90 -> 90
      ExifInterface.ORIENTATION_ROTATE_180 -> 180
      ExifInterface.ORIENTATION_ROTATE_270 -> 270
      else -> 0
    }

  /** Keep capture date, camera and location; orientation is already baked into the pixels. */
  private fun copyExif(src: ExifInterface, target: File) = runCatching {
    val dst = ExifInterface(target.absolutePath)
    listOf(
      ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
      ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
      ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
      ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
      ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF
    ).forEach { tag -> src.getAttribute(tag)?.let { dst.setAttribute(tag, it) } }
    dst.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
    dst.saveAttributes()
  }

  // ---------------------------------------------------------------- videos

  @androidx.annotation.OptIn(UnstableApi::class)
  suspend fun compressVideo(
    item: FileItem,
    level: CompressionLevel,
    onProgress: (Float) -> Unit
  ): OptimizeResult? {
    val src = item.uri ?: return null
    val tmp = File(context.cacheDir, "opt_${System.nanoTime()}.mp4")
    val main = Handler(Looper.getMainLooper())

    val exported = runCatching {
      withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
          // Scale so the short side matches the preset (portrait and landscape alike).
          val shortSide = minOf(item.width, item.height)
          val effects = if (shortSide == 0 || shortSide > level.videoHeight) {
            val presentation = if (item.width > 0 && item.height > item.width) {
              Presentation.createForWidthAndHeight(level.videoHeight, level.videoHeight * item.height / item.width, Presentation.LAYOUT_SCALE_TO_FIT)
            } else {
              Presentation.createForHeight(level.videoHeight)
            }
            Effects(emptyList(), listOf(presentation))
          } else Effects.EMPTY
          val edited = EditedMediaItem.Builder(MediaItem.fromUri(src)).setEffects(effects).build()
          val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(level.videoBitrate).build())
            .setEnableFallback(true)
            .build()
          lateinit var transformer: Transformer
          val holder = ProgressHolder()
          val poll = object : Runnable {
            override fun run() {
              if (transformer.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) onProgress(holder.progress / 100f)
              if (cont.isActive) main.postDelayed(this, 300)
            }
          }
          transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
              override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                main.removeCallbacks(poll)
                if (cont.isActive) cont.resume(Unit)
              }

              override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                main.removeCallbacks(poll)
                if (cont.isActive) cont.resumeWithException(exportException)
              }
            })
            .build()
          transformer.start(edited, tmp.absolutePath)
          main.post(poll)
          cont.invokeOnCancellation {
            main.removeCallbacks(poll)
            main.post { transformer.cancel() }
            tmp.delete()
          }
        }
      }
    }
    if (exported.isFailure) {
      Log.w(TAG, "Video compression failed: ${item.title}", exported.exceptionOrNull())
      tmp.delete()
      if (exported.exceptionOrNull() is kotlinx.coroutines.CancellationException) throw exported.exceptionOrNull()!!
      return null
    }

    return withContext(Dispatchers.IO) {
      if (tmp.length() == 0L || tmp.length() >= item.fileSizeBytes * MIN_RATIO) {
        tmp.delete()
        return@withContext OptimizeResult(item, item.fileSizeBytes, null)
      }
      val name = item.title.substringBeforeLast('.') + "_storiq.mp4"
      val out = saveToMediaStore(tmp, name, "video/mp4", isVideo = true, dateTaken = item.dateMillis)
      val size = tmp.length()
      tmp.delete()
      OptimizeResult(item, size, out)
    }
  }

  /**
   * A copy of [item] with only [startMs]..[endMs] kept, saved to Movies/StorIQ (the original stays).
   * Cut at the nearest key frames where possible, so most of the video isn't re-encoded.
   */
  @androidx.annotation.OptIn(UnstableApi::class)
  suspend fun trimVideo(item: FileItem, startMs: Long, endMs: Long): OptimizeResult? {
    val src = item.uri ?: return null
    if (endMs - startMs < 1_000) return null
    val tmp = File(context.cacheDir, "trim_${System.nanoTime()}.mp4")
    val main = Handler(Looper.getMainLooper())
    val exported = runCatching {
      withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
          val media = MediaItem.Builder().setUri(src)
            .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build())
            .build()
          val transformer = Transformer.Builder(context)
            .experimentalSetTrimOptimizationEnabled(true)
            .addListener(object : Transformer.Listener {
              override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(Unit) }
              override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                if (cont.isActive) cont.resumeWithException(exportException)
              }
            })
            .build()
          transformer.start(EditedMediaItem.Builder(media).build(), tmp.absolutePath)
          cont.invokeOnCancellation { main.post { transformer.cancel() }; tmp.delete() }
        }
      }
    }
    if (exported.isFailure) {
      Log.w(TAG, "Trim failed: ${item.title}", exported.exceptionOrNull())
      tmp.delete()
      if (exported.exceptionOrNull() is kotlinx.coroutines.CancellationException) throw exported.exceptionOrNull()!!
      return null
    }
    return withContext(Dispatchers.IO) {
      if (tmp.length() == 0L) { tmp.delete(); return@withContext null }
      val out = saveToMediaStore(tmp, item.title.substringBeforeLast('.') + "_trimmed.mp4", "video/mp4", isVideo = true, dateTaken = item.dateMillis)
      val size = tmp.length()
      tmp.delete()
      OptimizeResult(item, size, out)
    }
  }

  // ---------------------------------------------------------------- output

  @Suppress("DEPRECATION")
  private fun saveToMediaStore(tmp: File, displayName: String, mime: String, isVideo: Boolean, dateTaken: Long): Uri? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val collection = if (isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
      else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, (if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/StorIQ")
        if (dateTaken > 0) put(MediaStore.MediaColumns.DATE_TAKEN, dateTaken)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }
      val uri = resolver.insert(collection, values) ?: return null
      resolver.openOutputStream(uri)?.use { out -> tmp.inputStream().use { it.copyTo(out) } }
      resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
      return uri
    }
    val dir = File(Environment.getExternalStoragePublicDirectory(if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES), "StorIQ")
    dir.mkdirs()
    val dest = File(dir, displayName)
    tmp.copyTo(dest, overwrite = true)
    if (dateTaken > 0) dest.setLastModified(dateTaken)
    MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mime), null)
    return Uri.fromFile(dest)
  }

  companion object {
    /** HEIC needs Android 9 and an HEVC encoder (almost every phone since 2018 has one). */
    fun heicSupported(): Boolean = heic
    private val heic: Boolean by lazy { heicCheck() }
    private fun heicCheck(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && runCatching {
      android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
        c.isEncoder && c.supportedTypes.any { it.equals("video/hevc", true) || it.equals("image/vnd.android.heic", true) }
      }
    }.getOrDefault(false)

    private const val TAG = "MediaOptimizer"
    private const val AUDIO_BITRATE = 128_000
    /** Keep the result only if it is at least 10% smaller. */
    private const val MIN_RATIO = 0.9
  }
}
