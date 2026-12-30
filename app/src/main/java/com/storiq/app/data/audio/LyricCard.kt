package com.storiq.app.data.audio

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import com.storiq.app.data.FileItem

/** How a lyrics picture or clip looks: its shape, what's behind the words, and the text size. */
data class LyricStyle(
  val shape: Shape = Shape.PORTRAIT,
  val background: Background = Background.COVER,
  /** Your own picture, for [Background.PHOTO]. */
  val photo: Uri? = null,
  /** 0.8 small, 1 normal, 1.25 large. */
  val textScale: Float = 1f,
  /** The small song cover at the top (off: only your background and the words). */
  val showCover: Boolean = true
) {
  enum class Shape(val label: String, val w: Int, val h: Int) {
    PORTRAIT("Post 4:5", 1080, 1350), SQUARE("Square", 1080, 1080), STORY("Story 9:16", 1080, 1920)
  }
  enum class Background(val label: String, val from: Int, val to: Int) {
    COVER("Song cover", 0, 0),
    PURPLE("Purple", Color.rgb(64, 30, 110), Color.rgb(12, 12, 24)),
    SUNSET("Sunset", Color.rgb(214, 84, 60), Color.rgb(70, 20, 80)),
    OCEAN("Ocean", Color.rgb(20, 110, 150), Color.rgb(8, 24, 48)),
    BLACK("Black", Color.rgb(18, 18, 18), Color.rgb(0, 0, 0)),
    PHOTO("My photo", 0, 0),
    /** The song's own video (video songs only, clips only). */
    VIDEO("Song's video", 0, 0)
  }

  companion object {
    /**
     * Paints what goes behind the words on a [w]×[h] canvas: the cover enlarged and softened, a
     * colour, or your photo filling the frame; darkened so white words read on any picture.
     */
    fun paintBackground(c: Canvas, w: Int, h: Int, style: LyricStyle, cover: Bitmap?, photo: Bitmap?) {
      val picture = when (style.background) { Background.PHOTO -> photo; Background.COVER -> cover; else -> null }
      when {
        picture != null && style.background == Background.PHOTO -> {
          // Fill the frame, cropping the sides or the top and bottom.
          val k = maxOf(w.toFloat() / picture.width, h.toFloat() / picture.height)
          val sw = w / k; val sh = h / k
          val l = ((picture.width - sw) / 2).toInt(); val t = ((picture.height - sh) / 2).toInt()
          c.drawBitmap(picture, Rect(l, t, l + sw.toInt(), t + sh.toInt()), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
          c.drawColor(Color.argb(120, 0, 0, 0))
        }
        picture != null -> {
          val small = Bitmap.createScaledBitmap(picture, 24, (24f * h / w).toInt().coerceAtLeast(8), true)
          c.drawBitmap(small, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
          c.drawColor(Color.argb(150, 0, 0, 0))
        }
        else -> {
          val bg = style.background.takeIf { it.from != 0 } ?: Background.PURPLE
          c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), bg.from, bg.to, Shader.TileMode.CLAMP) })
        }
      }
    }

    /** Your photo, at most [edge] px on its long side. Blocking. */
    fun loadPhoto(context: Context, uri: Uri?, edge: Int = 1920): Bitmap? = runCatching {
      uri ?: return null
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
      var sample = 1
      while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= edge) sample *= 2
      context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }.getOrNull()
  }
}

/**
 * A picture of lyric lines to share: the song's cover (or a colour, or your photo) behind, the
 * words large in the middle, and the song, singer and film underneath. Saved in Pictures/StorIQ, then shared.
 */
object LyricCard {
  /** Builds the card (blocking: run off the main thread). Null if it couldn't be saved. */
  fun make(
    context: Context, song: FileItem, lines: List<String>, coverBytes: ByteArray?,
    /** The meaning of each line (translated), drawn smaller under it; null entries are skipped. */
    meanings: List<String?> = emptyList(),
    style: LyricStyle = LyricStyle()
  ): Uri? = runCatching {
    val W = style.shape.w; val H = style.shape.h
    val cover = (coverBytes ?: embedded(context, song))?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    val photo = if (style.background == LyricStyle.Background.PHOTO) LyricStyle.loadPhoto(context, style.photo) else null
    val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    LyricStyle.paintBackground(c, W, H, style, cover, photo)
    photo?.recycle()
    // The cover itself, small, at the top (smaller on a square).
    val size = if (H > W) 300 else 200
    val top = (H * 0.07f).toInt()
    val thumb = cover != null && style.showCover
    if (thumb) {
      val dst = RectF((W - size) / 2f, top.toFloat(), (W + size) / 2f, (top + size).toFloat())
      val path = Path().apply { addRoundRect(dst, 28f, 28f, Path.Direction.CW) }
      c.save(); c.clipPath(path)
      c.drawBitmap(cover!!, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
      c.restore()
    }
    // The words, with their meaning under each line when asked.
    val text = android.text.SpannableStringBuilder().apply {
      lines.forEachIndexed { i, l ->
        if (l.isBlank()) return@forEachIndexed
        if (isNotEmpty()) append("\n")
        append(l)
        meanings.getOrNull(i)?.takeIf { it.isNotBlank() && it != l }?.let { m ->
          append("\n")
          val at = length
          append(m)
          setSpan(android.text.style.RelativeSizeSpan(0.62f), at, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
          setSpan(android.text.style.ForegroundColorSpan(Color.argb(200, 255, 255, 255)), at, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
          setSpan(android.text.style.StyleSpan(Typeface.NORMAL), at, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
      }
    }
    val wordsTop = (if (thumb) top + size + 60 else top + 40)
    val room = H - 240 - wordsTop
    val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 64f * style.textScale; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    var layout = staticLayout(text, words, W - 160)
    while (layout.height > room && words.textSize > 26f) { words.textSize -= 4f; layout = staticLayout(text, words, W - 160) }
    c.save(); c.translate(80f, (wordsTop + (room - layout.height).coerceAtLeast(0) / 2).toFloat()); layout.draw(c); c.restore()
    // The song, singer and film.
    val info = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 255, 255, 255); textSize = 40f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 255, 255, 255); textSize = 32f }
    val film = LyricsQuery.cleanAlbum(song.songAlbum)
    drawCentred(c, W, ellipsize(song.songTitle, info, W - 160f), info, H - 190f)
    drawCentred(c, W, ellipsize(listOf(song.songArtist.substringBefore(',').trim(), film).filter { it.isNotBlank() }.joinToString(" · "), sub, W - 160f), sub, H - 140f)
    val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 255, 255, 255); textSize = 24f }
    drawCentred(c, W, "♪ StorIQ", mark, H - 60f)
    save(context, bmp, song.songTitle)
  }.onFailure { Log.w("StorIQLyricCard", "Card failed", it) }.getOrNull()

  fun share(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
      type = "image/png"
      putExtra(Intent.EXTRA_STREAM, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share lyrics").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  private fun staticLayout(text: CharSequence, paint: TextPaint, width: Int): StaticLayout =
    StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
      .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.15f).build()

  private fun drawCentred(c: Canvas, w: Int, text: String, p: Paint, y: Float) {
    c.drawText(text, (w - p.measureText(text)) / 2f, y, p)
  }

  private fun ellipsize(text: String, p: TextPaint, width: Float): String =
    android.text.TextUtils.ellipsize(text, p, width, android.text.TextUtils.TruncateAt.END).toString()

  private fun embedded(context: Context, song: FileItem): ByteArray? = runCatching {
    val r = MediaMetadataRetriever()
    try { r.setDataSource(context, song.uri); r.embeddedPicture } finally { r.release() }
  }.getOrNull()

  private fun save(context: Context, bmp: Bitmap, title: String): Uri? {
    val name = "Lyrics - ${title.replace(Regex("[\\\\/:*?\"<>|]"), " ").take(60)} - ${System.currentTimeMillis() / 1000}.png"
    val values = ContentValues().apply {
      put(MediaStore.Images.Media.DISPLAY_NAME, name)
      put(MediaStore.Images.Media.MIME_TYPE, "image/png")
      if (Build.VERSION.SDK_INT >= 29) {
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/StorIQ")
        put(MediaStore.Images.Media.IS_PENDING, 1)
      }
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    resolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    if (Build.VERSION.SDK_INT >= 29) {
      resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    }
    return uri
  }
}
