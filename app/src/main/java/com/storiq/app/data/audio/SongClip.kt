package com.storiq.app.data.audio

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
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import com.storiq.app.data.FileItem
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
 * A short video of a song to share (status, reels): about 30 seconds of the song with its cover
 * and the lyrics changing line by line. Made on the phone with Media3 Transformer and saved in
 * Movies/StorIQ.
 */
@OptIn(UnstableApi::class)
object SongClip {
  private const val TAG = "StorIQClip"
  private const val W = 720
  private const val H = 1280
  const val LENGTH_MS = 30_000L

  /** One lyric line, at its time in the song (ms). */
  class Line(val atMs: Long, val text: String, /** Its meaning (translated), shown under it. */ val meaning: String? = null)

  /** Shortest and longest clip offered. */
  const val MIN_MS = 10_000L
  const val MAX_MS = 60_000L

  /**
   * Lyrics without times: the chosen lines spread evenly over the clip, so they still change
   * while it plays.
   */
  fun spread(texts: List<Pair<String, String?>>, startMs: Long, lengthMs: Long): List<Line> {
    if (texts.isEmpty()) return emptyList()
    val each = lengthMs / texts.size
    return texts.mapIndexed { i, (t, m) -> Line(startMs + i * each, t, m) }
  }

  private val _progress = MutableStateFlow<Float?>(null)
  /** 0..1 while a clip is being made, null otherwise. */
  val progress: StateFlow<Float?> = _progress.asStateFlow()

  /** Makes the clip from [startMs] (blocking until done). Null if it failed. */
  suspend fun make(
    context: Context, song: FileItem, coverBytes: ByteArray?, startMs: Long, lengthMs: Long, lines: List<Line>,
    style: LyricStyle = LyricStyle()
  ): Uri? {
    val src = song.uri ?: return null
    // A video song can show its own video behind the words.
    val ownVideo = style.background == LyricStyle.Background.VIDEO && song.isVideo
    val cover = withContext(Dispatchers.IO) {
      if (ownVideo) null else (coverBytes ?: embedded(context, song))?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
    }
    val photo = if (style.background == LyricStyle.Background.PHOTO) withContext(Dispatchers.IO) { LyricStyle.loadPhoto(context, style.photo, 1280) } else null
    val frame = Frame(song, cover, style, photo, ownVideo)
    photo?.recycle()
    val bg = File(context.cacheDir, "clip_bg.png")
    withContext(Dispatchers.IO) { bg.outputStream().use { frame.base.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    val tmp = File(context.cacheDir, "clip_${System.nanoTime()}.mp4")
    _progress.value = 0f
    val result = runCatching {
      withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
          val overlay = object : BitmapOverlay() {
            override fun getBitmap(presentationTimeUs: Long): Bitmap = frame.at(lines, startMs + presentationTimeUs / 1000)
          }
          val words = OverlayEffect(ImmutableList.of<androidx.media3.effect.TextureOverlay>(overlay))
          val fade = RingtoneMaker.Fade(lengthMs * 1000, 800_000, 1_500_000)
          // The song's video, cut to the same stretch and filled to the clip's frame, with its own sound.
          val film = if (ownVideo) EditedMediaItem.Builder(
            MediaItem.Builder().setUri(src)
              .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(startMs + lengthMs).build())
              .build()
          ).setEffects(Effects(
            listOf<AudioProcessor>(fade),
            listOf(androidx.media3.effect.Presentation.createForWidthAndHeight(W, H, androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP), words)
          )).build() else null
          val picture = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(Uri.fromFile(bg)).setImageDurationMs(lengthMs).build()
          )
            .setFrameRate(30)
            .setEffects(Effects(emptyList(), listOf(words)))
            .build()
          val sound = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(src)
              .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(startMs + lengthMs).build())
              .build()
          )
            .setRemoveVideo(true)
            .setEffects(Effects(listOf<AudioProcessor>(RingtoneMaker.Fade(lengthMs * 1000, 800_000, 1_500_000)), emptyList()))
            .build()
          val composition = if (film != null) Composition.Builder(EditedMediaItemSequence(film)).build()
          else Composition.Builder(
            EditedMediaItemSequence(picture),
            EditedMediaItemSequence(sound)
          ).build()
          val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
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
          transformer.start(composition, tmp.absolutePath)
          // Progress while it works.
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
    bg.delete()
    _progress.value = null
    if (result.isFailure || tmp.length() == 0L) {
      Log.w(TAG, "Clip failed", result.exceptionOrNull())
      tmp.delete()
      (result.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
      return null
    }
    return withContext(Dispatchers.IO) {
      runCatching { save(context, tmp, song.songTitle) }.onFailure { Log.w(TAG, "Saving the clip failed", it) }.getOrNull().also { tmp.delete() }
    }
  }

  fun share(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
      type = "video/mp4"
      putExtra(Intent.EXTRA_STREAM, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share song clip").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  /** Draws the frames: the background once, the words again only when the line changes. */
  private class Frame(song: FileItem, private val cover: Bitmap?, style: LyricStyle, photo: Bitmap?, private val overVideo: Boolean) {
    private val textScale = style.textScale
    val base: Bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    // A new bitmap for each line: the overlay uploads a picture again only when it's a different one.
    private var shown: Bitmap = base
    private var shownLine = Int.MIN_VALUE
    private val coverTop = 150
    private val coverSize = 360
    private val showCover = style.showCover
    /** Where the song's name goes: under the cover, or near the top when the cover is hidden. */
    private val infoTop = if (showCover) coverTop + coverSize + 64f else coverTop + 40f

    init {
      val c = Canvas(base)
      if (overVideo) {
        // Over the song's video: clear, with a dark band at the bottom for the words.
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, H * 0.45f, 0f, H.toFloat(), Color.TRANSPARENT, Color.argb(200, 0, 0, 0), Shader.TileMode.CLAMP) })
      } else if (cover != null || style.background != LyricStyle.Background.COVER) {
        LyricStyle.paintBackground(c, W, H, style, cover, photo)
      }
      if (overVideo) Unit
      else if (cover != null && showCover) {
        val dst = RectF((W - coverSize) / 2f, coverTop.toFloat(), (W + coverSize) / 2f, (coverTop + coverSize).toFloat())
        c.save(); c.clipPath(Path().apply { addRoundRect(dst, 28f, 28f, Path.Direction.CW) })
        c.drawBitmap(cover, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
      } else if (cover == null) {
        if (style.background == LyricStyle.Background.COVER) LyricStyle.paintBackground(c, W, H, style.copy(background = LyricStyle.Background.PURPLE), null, null)
        if (showCover) {
          val note = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 255, 255, 255); textSize = 200f }
          c.drawText("♪", (W - note.measureText("♪")) / 2f, coverTop + coverSize * 0.75f, note)
        }
      }
      val info = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 255, 255, 255); textSize = 34f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
      val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(185, 255, 255, 255); textSize = 26f }
      val film = LyricsQuery.cleanAlbum(song.songAlbum)
      // Over a video the song's name sits at the bottom, under the words; otherwise under the cover.
      val infoY = if (overVideo) H - 150f else infoTop
      centred(c, ellipsize(song.songTitle, info, W - 100f), info, infoY)
      centred(c, ellipsize(listOf(song.songArtist.substringBefore(',').trim(), film).filter { it.isNotBlank() }.joinToString(" · "), sub, W - 100f), sub, infoY + 40f)
      val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 255, 255, 255); textSize = 22f }
      centred(c, "♪ StorIQ", mark, H - 60f)
    }

    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    private val dim = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(140, 255, 255, 255) }

    /** The frame at song time [songMs]; the same bitmap while the line is the same. */
    fun at(lines: List<Line>, songMs: Long): Bitmap {
      val i = lines.indexOfLast { it.atMs <= songMs }
      if (i == shownLine) return shown
      shownLine = i
      shown = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
      val c = Canvas(shown)
      c.drawBitmap(base, 0f, 0f, null)
      val top = if (overVideo) H * 0.58f else infoTop + 96f
      val room = (if (overVideo) H - 200f else H - 130f) - top
      val now = lines.getOrNull(i)?.text?.takeIf { it.isNotBlank() } ?: if (i < 0) "" else "♪"
      // Under the line: its meaning when there is one, else the next line.
      val next = lines.getOrNull(i)?.meaning?.takeIf { it.isNotBlank() } ?: lines.getOrNull(i + 1)?.text.orEmpty()
      big.textSize = 52f * textScale
      var l1 = layout(now, big)
      while (l1.height > room * 0.62f && big.textSize > 30f) { big.textSize -= 4f; l1 = layout(now, big) }
      dim.textSize = (big.textSize * 0.62f).coerceAtLeast(24f)
      val l2 = layout(next, dim)
      val total = l1.height + 28 + l2.height.coerceAtMost((room * 0.35f).toInt())
      var y = top + ((room - total) / 2f).coerceAtLeast(0f)
      c.save(); c.translate(50f, y); l1.draw(c); c.restore()
      y += l1.height + 28
      c.save(); c.translate(50f, y); c.clipRect(0f, 0f, W - 100f, room * 0.35f); l2.draw(c); c.restore()
      return shown
    }

    private fun layout(text: String, p: TextPaint) =
      StaticLayout.Builder.obtain(text, 0, text.length, p, W - 100).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.12f).build()

    private fun centred(c: Canvas, text: String, p: Paint, y: Float) = c.drawText(text, (W - p.measureText(text)) / 2f, y, p)
    private fun ellipsize(text: String, p: TextPaint, width: Float) = TextUtils.ellipsize(text, p, width, TextUtils.TruncateAt.END).toString()
  }

  private fun embedded(context: Context, song: FileItem): ByteArray? = runCatching {
    val r = MediaMetadataRetriever()
    try { r.setDataSource(context, song.uri); r.embeddedPicture } finally { r.release() }
  }.getOrNull()

  private fun save(context: Context, tmp: File, title: String): Uri? {
    val name = "Clip - ${title.replace(Regex("[\\\\/:*?\"<>|]"), " ").take(60)} - ${System.currentTimeMillis() / 1000}.mp4"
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
