package com.storiq.app.data.audio

import android.content.Context
import com.storiq.app.data.FileItem
import java.text.Normalizer

/**
 * Finds songs by a line you remember, in the lyrics already saved on the phone (no internet).
 * Lines in Telugu, Hindi and other scripts also match when typed in English letters.
 * The words are read once per session and kept in memory.
 */
object LyricSearch {
  class Hit(val song: FileItem, val line: String)

  private class Entry(val words: List<Pair<String, String>>) // (line as written, normalised line incl. English letters)

  private val index = java.util.concurrent.ConcurrentHashMap<String, Entry>()
  private val none = Entry(emptyList())

  /** Blocking: reads saved lyrics for songs not read yet. Returns up to [limit] songs with the line that matched. */
  fun search(context: Context, query: String, songs: List<FileItem>, limit: Int = 6): List<Hit> {
    val q = norm(query)
    if (q.length < 4) return emptyList()
    val hits = ArrayList<Hit>()
    for (s in songs) {
      val e = index.getOrPut(s.id) { read(context, s.id) }
      val line = e.words.firstOrNull { it.second.contains(q) }?.first ?: continue
      hits += Hit(s, line)
      if (hits.size >= limit) break
    }
    return hits
  }

  /** Forget a song's words (after its lyrics change). */
  fun forget(songId: String) { index.remove(songId) }

  private fun read(context: Context, id: String): Entry {
    val text = LyricsStore.load(context, id) ?: return none
    val lines = text.lineSequence().map { stripTimes(it) }.filter { it.isNotBlank() && !it.startsWith("[") }.distinct().toList()
    if (lines.isEmpty()) return none
    return Entry(lines.map { l -> l to (norm(l) + " | " + (Transliteration.toLatin(l)?.let(::norm) ?: "")) })
  }

  /** "[01:02.33]<01:02.50>word" → "word": line and word timings removed. */
  internal fun stripTimes(line: String): String =
    line.replace(Regex("""\[\d{1,2}:\d{2}(?:[.:]\d{1,3})?]"""), "").replace(Regex("""<\d{1,2}:\d{2}(?:[.:]\d{1,3})?>"""), "").trim()

  /** Lower case, accents and punctuation dropped, spaces squeezed: "Kya Baat Hai!" → "kya baat hai". */
  internal fun norm(s: String): String {
    val d = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
    val sb = StringBuilder(d.length)
    var space = false
    for (ch in d) {
      val t = Character.getType(ch)
      when {
        t == Character.NON_SPACING_MARK.toInt() && ch.code in 0x300..0x36F -> Unit // Latin accents only; Indic vowel signs stay
        ch.isLetterOrDigit() || t == Character.NON_SPACING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt() -> { sb.append(ch); space = false }
        !space && sb.isNotEmpty() -> { sb.append(' '); space = true }
      }
    }
    return sb.toString().trim()
  }
}
