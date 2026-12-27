package com.storiq.app.data.audio

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import com.storiq.app.data.FileItem
import java.util.Calendar

/**
 * "Your year in music" from StorIQ's own play counts: top songs, singers and films, hours played,
 * and the time of day you listen most. Counts start from the day StorIQ began counting plays.
 */
object YearInMusic {
  data class Ranked(val name: String, val plays: Int)

  data class Review(
    val year: Int,
    val plays: Int,
    val songs: Int,
    val minutes: Long,
    val topSongs: List<Pair<FileItem, Int>>,
    val topSingers: List<Ranked>,
    val topFilms: List<Ranked>,
    /** 0 morning, 1 afternoon, 2 evening, 3 night. */
    val dayPart: Int,
    val since: Long
  )

  private val PARTS = listOf("mornings", "afternoons", "evenings", "nights")
  fun partWord(p: Int) = PARTS.getOrElse(p) { "evenings" }

  /** Builds the review for this year; null when nothing has been played yet. */
  fun build(audio: List<FileItem>, stats: Map<String, MusicLibrary.PlayStat>): Review? {
    val year = Calendar.getInstance().get(Calendar.YEAR)
    val startOfYear = Calendar.getInstance().apply { set(year, Calendar.JANUARY, 1, 0, 0, 0) }.timeInMillis
    val byId = audio.associateBy { it.id }
    val played = stats.filter { (id, s) -> s.count > 0 && s.lastMillis >= startOfYear && byId.containsKey(id) }
    if (played.isEmpty()) return null
    val songs = played.map { (id, s) -> byId.getValue(id) to s.count }.sortedByDescending { it.second }
    fun rank(key: (FileItem) -> String) = songs
      .flatMap { (f, n) -> key(f).split(',', '&').map { it.trim() }.filter { it.isNotBlank() }.map { it to n } }
      .groupBy({ it.first.lowercase() }, { it })
      .map { (_, l) -> Ranked(l.groupingBy { it.first }.eachCount().maxBy { it.value }.key, l.sumOf { it.second }) }
      .sortedByDescending { it.plays }
    val parts = IntArray(4)
    played.values.forEach { s -> for (i in 0 until 4) parts[i] += s.parts.getOrElse(i) { 0 } }
    return Review(
      year = year,
      plays = played.values.sumOf { it.count },
      songs = played.size,
      minutes = songs.sumOf { (f, n) -> f.durationMs * n } / 60_000,
      topSongs = songs.take(5),
      topSingers = rank { it.songArtist }.take(5),
      topFilms = rank { LyricsQuery.cleanAlbum(it.songAlbum) }.take(5),
      dayPart = parts.indices.maxBy { parts[it] },
      since = played.values.minOf { it.lastMillis }
    )
  }

  /** A shareable picture of the review, saved in Pictures/StorIQ. Blocking. */
  fun card(context: Context, r: Review): Uri? = runCatching {
    val w = 1080; val h = 1600
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.rgb(64, 28, 110), Color.rgb(14, 12, 28), Shader.TileMode.CLAMP) })
    fun paint(size: Float, bold: Boolean = false, alpha: Int = 255) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.argb(alpha, 255, 255, 255); textSize = size; typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }
    fun line(text: String, p: TextPaint, y: Float, x: Float = 90f) =
      c.drawText(TextUtils.ellipsize(text, p, w - x - 90f, TextUtils.TruncateAt.END).toString(), x, y, p)
    var y = 170f
    line("My ${r.year} in music", paint(76f, true), y); y += 70
    line("${r.minutes / 60} hours ${r.minutes % 60} min · ${r.plays} plays · ${r.songs} songs", paint(38f, alpha = 210), y); y += 110
    line("Top songs", paint(44f, true, 230), y); y += 64
    r.topSongs.forEachIndexed { i, (f, n) -> line("${i + 1}.  ${f.songTitle}  ·  $n", paint(40f), y); y += 56 }
    y += 50
    if (r.topSingers.isNotEmpty()) {
      line("Top singers", paint(44f, true, 230), y); y += 64
      r.topSingers.take(3).forEachIndexed { i, s -> line("${i + 1}.  ${s.name}", paint(40f), y); y += 56 }
      y += 50
    }
    if (r.topFilms.isNotEmpty()) {
      line("Top films & albums", paint(44f, true, 230), y); y += 64
      r.topFilms.take(3).forEachIndexed { i, s -> line("${i + 1}.  ${s.name}", paint(40f), y); y += 56 }
      y += 50
    }
    line("Mostly in the ${partWord(r.dayPart)}", paint(40f, alpha = 220), y)
    line("♪ StorIQ", paint(28f, alpha = 120), h - 70f)
    val values = ContentValues().apply {
      put(MediaStore.Images.Media.DISPLAY_NAME, "My ${r.year} in music - ${System.currentTimeMillis() / 1000}.png")
      put(MediaStore.Images.Media.MIME_TYPE, "image/png")
      if (Build.VERSION.SDK_INT >= 29) { put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/StorIQ"); put(MediaStore.Images.Media.IS_PENDING, 1) }
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
    resolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    if (Build.VERSION.SDK_INT >= 29) resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    uri
  }.getOrNull()
}
