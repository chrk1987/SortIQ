package com.storiq.app.data.audio

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.io.File
import java.nio.charset.Charset

/** Song lyrics; [synced] lines carry times (from LRC) so the player can highlight along. */
class Lyrics(val lines: List<Line>, val synced: Boolean, val source: String) {
  /** [words]: per-word times from enhanced LRC ("<01:02.30>word"), when the lyrics have them. */
  class Line(val timeMs: Long, val text: String, val words: List<Word>? = null)
  /** A word starting at [start] (character index in the line's text) at [timeMs]. */
  class Word(val start: Int, val timeMs: Long)

  /**
   * How many characters of line [i] have been sung at [positionMs]: by the word times when the
   * lyrics have them, else spread evenly until the next line (at most 6 s, leaving a short gap).
   */
  fun sungChars(i: Int, positionMs: Long): Int {
    val line = lines.getOrNull(i) ?: return 0
    val len = line.text.length
    if (positionMs < line.timeMs) return 0
    line.words?.let { ws ->
      val w = ws.lastOrNull { it.timeMs <= positionMs } ?: return 0
      val next = ws.getOrNull(ws.indexOf(w) + 1)
      val end = next?.start ?: len
      val wEnd = next?.timeMs ?: (w.timeMs + 600)
      val f = ((positionMs - w.timeMs).toFloat() / (wEnd - w.timeMs).coerceAtLeast(1)).coerceIn(0f, 1f)
      return w.start + ((end - w.start) * f).toInt()
    }
    val nextAt = lines.getOrNull(i + 1)?.timeMs ?: (line.timeMs + 4_000)
    val span = ((nextAt - line.timeMs) * 0.85f).coerceIn(500f, 6_000f)
    return (len * ((positionMs - line.timeMs) / span).coerceIn(0f, 1f)).toInt()
  }

  /** Index of the line being sung at [positionMs] (synced only), or -1 before the first line. */
  fun indexAt(positionMs: Long): Int {
    if (!synced) return -1
    var idx = -1
    for (i in lines.indices) if (lines[i].timeMs <= positionMs) idx = i else break
    return idx
  }
}

/**
 * Finds lyrics for a song: a ".lrc" file with the same name next to it (synced, needs All files
 * access to read), or lyrics embedded in the file (ID3 USLT, MP4 ©lyr, FLAC/Ogg LYRICS tags).
 */
@UnstableApi
object LyricsReader {
  private val timeTag = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
  private val offsetTag = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
  private val infoTag = Regex("""^\[[a-z#]+:.*]$""", RegexOption.IGNORE_CASE)

  /** Lyrics text embedded in a track's metadata, if any. */
  fun fromMetadata(metadata: Metadata?): String? {
    metadata ?: return null
    for (i in 0 until metadata.length()) {
      when (val e = metadata.get(i)) {
        is BinaryFrame -> if (e.id == "USLT") parseUslt(e.data)?.let { return it }
        is TextInformationFrame -> if (e.id == "USLT" || e.id == "LYRICS") e.values.joinToString("\n").takeIf { it.isNotBlank() }?.let { return it }
        is VorbisComment -> if (e.key.equals("LYRICS", true) || e.key.equals("UNSYNCEDLYRICS", true)) e.value.takeIf { it.isNotBlank() }?.let { return it }
      }
    }
    return null
  }

  /** ID3 USLT: encoding, 3-byte language, null-terminated description, then the lyrics. */
  private fun parseUslt(data: ByteArray): String? {
    if (data.size < 5) return null
    val (charset, nullLen) = when (data[0].toInt()) {
      1 -> Charsets.UTF_16 to 2
      2 -> Charsets.UTF_16BE to 2
      3 -> Charsets.UTF_8 to 1
      else -> Charset.forName("ISO-8859-1") to 1
    }
    var i = 4
    while (i + nullLen <= data.size) {
      if ((0 until nullLen).all { data[i + it].toInt() == 0 }) break
      i += nullLen
    }
    val start = i + nullLen
    if (start >= data.size) return null
    return String(data, start, data.size - start, charset).trim('\u0000', ' ', '\n', '\r').takeIf { it.isNotBlank() }
  }

  /** Reads "Song.lrc" beside the audio file, when the phone allows StorIQ to see it. */
  @Suppress("DEPRECATION")
  fun sidecar(context: Context, uri: Uri): String? = runCatching {
    val path = context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
      ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: return null
    val audio = File(path)
    val base = audio.nameWithoutExtension
    val dir = audio.parentFile ?: return null
    listOf(File(dir, "$base.lrc"), File(dir, "$base.LRC"), File(File(dir, "Lyrics"), "$base.lrc"))
      .firstOrNull { it.canRead() && it.length() in 1..512_000 }
      ?.readText()
  }.getOrNull()

  private val wordTag = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")

  /** Strips enhanced-LRC word times ("<00:12.30>word") from a line, keeping where each word starts. */
  private fun wordsOf(text: String, offset: Long): Pair<String, List<Lyrics.Word>?> {
    if (!wordTag.containsMatchIn(text)) return text to null
    val sb = StringBuilder()
    val words = mutableListOf<Lyrics.Word>()
    var last = 0
    for (m in wordTag.findAll(text)) {
      sb.append(text, last, m.range.first)
      val (mm, ss, frac) = m.destructured
      val fracMs = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
      val start = sb.length + (sb.length.let { 0 })
      words += Lyrics.Word(start, (mm.toLong() * 60_000 + ss.toLong() * 1000 + fracMs - offset).coerceAtLeast(0))
      last = m.range.last + 1
    }
    sb.append(text, last, text.length)
    val raw = sb.toString()
    val trimmed = raw.trim()
    val lead = raw.indexOf(trimmed).coerceAtLeast(0)
    return trimmed to words.map { Lyrics.Word((it.start - lead).coerceIn(0, trimmed.length), it.timeMs) }.takeIf { it.size >= 2 }
  }

  /** LRC ("[01:23.45]line") becomes synced lines; anything else becomes plain lines. */
  fun parse(text: String?, source: String): Lyrics? {
    if (text.isNullOrBlank()) return null
    val offset = offsetTag.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val timed = mutableListOf<Lyrics.Line>()
    val plain = mutableListOf<String>()
    // The lines added for the last timed line: copied lyrics sometimes put the time on its own
    // line with the words below it, or wrap a long line onto the next one. Both belong to it.
    var group = IntRange.EMPTY
    text.replace("\r\n", "\n").replace('\r', '\n').lines().forEach { raw ->
      val line = raw.trim()
      val tags = timeTag.findAll(line).toList()
      if (tags.isNotEmpty()) {
        val (words, wordTimes) = wordsOf(line.replace(timeTag, "").trim(), offset)
        val first = timed.size
        tags.forEach { m ->
          val (mm, ss, frac) = m.destructured
          val fracMs = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
          timed += Lyrics.Line((mm.toLong() * 60_000 + ss.toLong() * 1000 + fracMs - offset).coerceAtLeast(0), words, wordTimes)
        }
        group = first until timed.size
      } else if (infoTag.matches(line)) {
        Unit
      } else if (line.isBlank()) {
        group = IntRange.EMPTY
        plain += line
      } else if (!group.isEmpty()) {
        // Words for the timed line above: fill it in, or carry on its wrapped text on one line.
        for (i in group) {
          val l = timed[i]
          timed[i] = Lyrics.Line(l.timeMs, if (l.text.isBlank()) line else l.text + " " + line, if (l.text.isBlank()) null else l.words)
        }
        plain += line
      } else plain += line
    }
    return when {
      timed.size >= 3 -> Lyrics(timed.sortedBy { it.timeMs }, synced = true, source = source)
      plain.any { it.isNotBlank() } -> Lyrics(
        plain.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }.map { Lyrics.Line(0, it) },
        synced = false, source = source
      )
      else -> null
    }
  }
}
