package com.storiq.app.data.audio

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Sing along on video: the front camera films you while you sing (picture only, the voice comes
 * from the take), then the film is joined with your mixed song and the lyrics along the bottom.
 * Saved in Movies/StorIQ.
 */
@OptIn(UnstableApi::class)
object SingVideo {
  private const val TAG = "StorIQSingVideo"

  /** The front camera, bound to [owner] with a preview. Null if there's no front camera. */
  class Camera(val provider: ProcessCameraProvider, val capture: VideoCapture<Recorder>)

  fun hasFrontCamera(context: Context) = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_FRONT)

  suspend fun open(context: Context, owner: LifecycleOwner, surface: Preview.SurfaceProvider): Camera? = runCatching {
    val provider = withContext(Dispatchers.IO) { ProcessCameraProvider.getInstance(context).get() }
    val preview = Preview.Builder().build().also { it.surfaceProvider = surface }
    val recorder = Recorder.Builder()
      .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
      .build()
    val capture = VideoCapture.withOutput(recorder)
    provider.unbindAll()
    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, capture)
    Camera(provider, capture)
  }.onFailure { Log.w(TAG, "Camera failed", it) }.getOrNull()

  fun close(camera: Camera?) { runCatching { camera?.provider?.unbindAll() } }

  /** A film in progress; [startedAtSongMs] is set when the first frame is written. */
  class Film(val file: File, val recording: Recording) {
    @Volatile var startedAtSongMs = -1L
    @Volatile var finished = false
    @Volatile var failed = false
  }

  /** Starts filming (no sound). [songNow] gives the song position heard now. */
  @SuppressLint("MissingPermission")
  fun start(context: Context, camera: Camera, songNow: () -> Long): Film? = runCatching {
    val file = File(context.cacheDir, "sing_video.mp4").apply { delete() }
    var film: Film? = null
    val recording = camera.capture.output
      .prepareRecording(context, FileOutputOptions.Builder(file).build())
      .start(ContextCompat.getMainExecutor(context)) { e ->
        val f = film ?: return@start
        when (e) {
          is VideoRecordEvent.Start -> f.startedAtSongMs = songNow()
          is VideoRecordEvent.Finalize -> { f.failed = e.hasError() && e.error != VideoRecordEvent.Finalize.ERROR_NONE; f.finished = true }
        }
      }
    Film(file, recording).also { film = it }
  }.onFailure { Log.w(TAG, "Couldn't start filming", it) }.getOrNull()

  /** Stops filming and waits (up to 5 s) for the file to be finished. */
  suspend fun stop(film: Film): Boolean {
    runCatching { film.recording.stop() }
    var waited = 0
    while (!film.finished && waited < 5_000) { kotlinx.coroutines.delay(50); waited += 50 }
    return film.finished && film.file.length() > 0 && film.startedAtSongMs >= 0
  }

  /**
   * Joins [film] with the mixed song [mixWav] (which starts at the take's start) and the lyrics.
   * Blocking until done. [onProgress] 0..1. Null if it failed.
   */
  suspend fun make(
    context: Context,
    take: SingAlong.Take,
    mixWav: File,
    film: Film,
    title: String,
    lines: List<SongClip.Line>,
    onProgress: (Float) -> Unit
  ): Uri? {
    val (w, h, lengthMs) = withContext(Dispatchers.IO) { size(film.file) } ?: return null
    // Where the film starts in the mix, and how long both run together.
    val skipMs = (film.startedAtSongMs - take.startMs).coerceAtLeast(0)
    val filmSkipMs = (take.startMs - film.startedAtSongMs).coerceAtLeast(0)
    val length = minOf(lengthMs - filmSkipMs, take.endMs - take.startMs - skipMs)
    if (length < 1_000) return null
    val overlay = Words(w, h, title)
    val tmp = File(context.cacheDir, "sing_video_out.mp4").apply { delete() }
    val result = runCatching {
      withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
          val picture = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(Uri.fromFile(film.file))
              .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(filmSkipMs).setEndPositionMs(filmSkipMs + length).build())
              .build()
          )
            .setRemoveAudio(true)
            .setEffects(Effects(emptyList(), listOf(OverlayEffect(ImmutableList.of<TextureOverlay>(object : BitmapOverlay() {
              override fun getBitmap(presentationTimeUs: Long): Bitmap = overlay.at(lines, film.startedAtSongMs + filmSkipMs + presentationTimeUs / 1000)
            })))))
            .build()
          val sound = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(Uri.fromFile(mixWav))
              .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(skipMs).setEndPositionMs(skipMs + length).build())
              .build()
          ).build()
          val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
              override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(Unit) }
              override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                if (cont.isActive) cont.resumeWithException(exportException)
              }
            })
            .build()
          transformer.start(Composition.Builder(EditedMediaItemSequence(picture), EditedMediaItemSequence(sound)).build(), tmp.absolutePath)
          val main = Handler(Looper.getMainLooper())
          val holder = ProgressHolder()
          val tick = object : Runnable {
            override fun run() {
              if (!cont.isActive) return
              if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
              main.postDelayed(this, 250)
            }
          }
          main.post(tick)
          cont.invokeOnCancellation { main.post { transformer.cancel() } }
        }
      }
    }
    if (result.isFailure || tmp.length() == 0L) {
      Log.w(TAG, "Video failed", result.exceptionOrNull())
      tmp.delete()
      (result.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
      return null
    }
    return withContext(Dispatchers.IO) {
      runCatching { save(context, tmp, title) }.onFailure { Log.w(TAG, "Saving failed", it) }.getOrNull().also { tmp.delete() }
    }
  }

  fun share(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
      type = "video/mp4"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share my video").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  fun cleanUp(context: Context) {
    listOf("sing_video.mp4", "sing_video_out.mp4").forEach { File(context.cacheDir, it).delete() }
  }

  /** Shown width, height (rotation applied) and length of a video. */
  private fun size(f: File): Triple<Int, Int, Long>? = runCatching {
    val r = MediaMetadataRetriever()
    try {
      r.setDataSource(f.absolutePath)
      val vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
      val vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
      val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
      val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
      if (rot == 90 || rot == 270) Triple(vh, vw, ms) else Triple(vw, vh, ms)
    } finally { r.release() }
  }.getOrNull()

  /** The lyrics along the bottom of the film (and the song's name at the top), redrawn per line. */
  private class Words(private val w: Int, private val h: Int, private val title: String) {
    private var shownLine = Int.MIN_VALUE
    private var shown: Bitmap? = null
    private val scale = w / 720f
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); setShadowLayer(6f, 0f, 2f, Color.BLACK) }
    private val dim = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255); setShadowLayer(6f, 0f, 2f, Color.BLACK) }
    private val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 255, 255, 255); textSize = 26f * scale; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); setShadowLayer(6f, 0f, 2f, Color.BLACK) }

    fun at(lines: List<SongClip.Line>, songMs: Long): Bitmap {
      val i = lines.indexOfLast { it.atMs <= songMs }
      shown?.let { if (i == shownLine) return it }
      shownLine = i
      val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      val c = Canvas(bmp)
      val pad = 36f * scale
      c.drawText(TextUtils.ellipsize("♪ $title", head, w - pad * 2, TextUtils.TruncateAt.END).toString(), pad, pad + head.textSize, head)
      // A soft dark band so the words read over any background.
      val band = h * 0.34f
      c.drawRect(0f, h - band, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, h - band, 0f, h.toFloat(), Color.TRANSPARENT, Color.argb(170, 0, 0, 0), Shader.TileMode.CLAMP) })
      val now = lines.getOrNull(i)?.text?.takeIf { it.isNotBlank() } ?: if (i < 0) "" else "♪"
      val next = lines.getOrNull(i + 1)?.text.orEmpty()
      big.textSize = 44f * scale
      var l1 = layout(now, big)
      while (l1.lineCount > 2 && big.textSize > 26f * scale) { big.textSize -= 3f * scale; l1 = layout(now, big) }
      dim.textSize = big.textSize * 0.66f
      val l2 = layout(next, dim)
      val bottom = h - 70f * scale
      val l2h = if (l2.lineCount > 1) l2.getLineBottom(0) else l2.height
      val y2 = bottom - l2h
      val y1 = y2 - 14f * scale - l1.height
      c.save(); c.translate(pad, y1); l1.draw(c); c.restore()
      c.save(); c.translate(pad, y2); c.clipRect(0f, 0f, w - pad * 2, l2h.toFloat()); l2.draw(c); c.restore()
      shown = bmp
      return bmp
    }

    private fun layout(text: String, p: TextPaint) =
      StaticLayout.Builder.obtain(text, 0, text.length, p, (w - 72 * scale).toInt()).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.1f).build()
  }

  private fun save(context: Context, tmp: File, title: String): Uri? {
    val name = "${title.replace(Regex("[\\\\/:*?\"<>|]"), " ").take(60)} (my video) - ${System.currentTimeMillis() / 1000}.mp4"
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
