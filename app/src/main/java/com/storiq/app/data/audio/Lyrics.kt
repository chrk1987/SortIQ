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
  class Line(val timeMs: Long, val text: String)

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

  /** LRC ("[01:23.45]line") becomes synced lines; anything else becomes plain lines. */
  fun parse(text: String?, source: String): Lyrics? {
    if (text.isNullOrBlank()) return null
    val offset = offsetTag.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val timed = mutableListOf<Lyrics.Line>()
    val plain = mutableListOf<String>()
    text.replace("\r\n", "\n").replace('\r', '\n').lines().forEach { raw ->
      val line = raw.trim()
      val tags = timeTag.findAll(line).toList()
      if (tags.isNotEmpty()) {
        val words = line.replace(timeTag, "").trim()
        tags.forEach { m ->
          val (mm, ss, frac) = m.destructured
          val fracMs = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; else -> frac.take(3).toLong() }
          timed += Lyrics.Line((mm.toLong() * 60_000 + ss.toLong() * 1000 + fracMs - offset).coerceAtLeast(0), words)
        }
      } else if (!infoTag.matches(line)) plain += line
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
