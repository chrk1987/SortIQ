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

/**
 * A picture of a lyric line to share: the song's cover blurred behind, the words large in the
 * middle, and the song, singer and film underneath. Saved in Pictures/StorIQ, then shared.
 */
object LyricCard {
  private const val W = 1080
  private const val H = 1350

  /** Builds the card (blocking: run off the main thread). Null if it couldn't be saved. */
  fun make(context: Context, song: FileItem, lines: List<String>, coverBytes: ByteArray?): Uri? = runCatching {
    val cover = (coverBytes ?: embedded(context, song))?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    // Background: the cover, enlarged and softened, darkened so white words read on any picture.
    if (cover != null) {
      val small = Bitmap.createScaledBitmap(cover, 24, 30, true)
      c.drawBitmap(small, null, Rect(0, 0, W, H), Paint(Paint.FILTER_BITMAP_FLAG))
      c.drawColor(Color.argb(150, 0, 0, 0))
    } else {
      c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, W.toFloat(), H.toFloat(), Color.rgb(40, 24, 70), Color.rgb(12, 12, 20), Shader.TileMode.CLAMP) })
    }
    // The cover itself, small, at the top.
    val top = 110
    if (cover != null) {
      val size = 300
      val dst = RectF((W - size) / 2f, top.toFloat(), (W + size) / 2f, (top + size).toFloat())
      val path = Path().apply { addRoundRect(dst, 28f, 28f, Path.Direction.CW) }
      c.save(); c.clipPath(path)
      c.drawBitmap(cover, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
      c.restore()
    }
    // The words.
    val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 64f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    val text = lines.filter { it.isNotBlank() }.joinToString("\n")
    var layout = staticLayout(text, words, W - 160)
    while (layout.height > 560 && words.textSize > 36f) { words.textSize -= 4f; layout = staticLayout(text, words, W - 160) }
    val wordsTop = (if (cover != null) top + 300 + 70 else 260) + (560 - layout.height).coerceAtLeast(0) / 2
    c.save(); c.translate(80f, wordsTop.toFloat()); layout.draw(c); c.restore()
    // Quote marks, the song, singer and film.
    val info = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 255, 255, 255); textSize = 40f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
    val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 255, 255, 255); textSize = 32f }
    val film = LyricsQuery.cleanAlbum(song.songAlbum)
    drawCentred(c, ellipsize(song.songTitle, info, W - 160f), info, H - 190f)
    drawCentred(c, ellipsize(listOf(song.songArtist.substringBefore(',').trim(), film).filter { it.isNotBlank() }.joinToString(" · "), sub, W - 160f), sub, H - 140f)
    val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 255, 255, 255); textSize = 24f }
    drawCentred(c, "♪ StorIQ", mark, H - 60f)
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

  private fun staticLayout(text: String, paint: TextPaint, width: Int): StaticLayout =
    StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
      .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.15f).build()

  private fun drawCentred(c: Canvas, text: String, p: Paint, y: Float) {
    c.drawText(text, (W - p.measureText(text)) / 2f, y, p)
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
